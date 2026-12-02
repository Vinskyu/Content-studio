package com.contentstudio.app.runtime

import android.content.Context
import android.os.Build
import android.system.Os
import android.util.Log
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.util.zip.ZipInputStream

/**
 * Mengekstrak arsip Termux bootstrap dari assets APK ke direktori data privat aplikasi,
 * membangun symlink dari SYMLINKS.txt, dan menyesuaikan konfigurasi apt/dpkg.
 * Diadaptasi dari implementasi MIT AnyClaw BootstrapInstaller.kt.
 *
 * CATATAN: TIDAK ADA pemanggilan apt/dpkg untuk ffmpeg. ffmpeg dipasang dari
 * biner statis ARM64 bawaan APK (assets/ffmpeg*), sehingga booting tidak pernah
 * gagal karena dpkg.cfg.d tidak bisa dibuka.
 */
object BootstrapInstaller {

    private const val TAG = "BootstrapInstaller"

    data class Paths(
        val filesDir: String,
        val prefixDir: String,
        val homeDir: String,
        val tmpDir: String,
    )

    fun getPaths(context: Context): Paths {
        val filesDir = context.filesDir.absolutePath
        return Paths(
            filesDir = filesDir,
            prefixDir = "$filesDir/usr",
            homeDir = "$filesDir/home",
            tmpDir = "$filesDir/usr/tmp",
        )
    }

    fun isBootstrapInstalled(context: Context): Boolean {
        val paths = getPaths(context)
        return File(paths.prefixDir).isDirectory && File(paths.prefixDir, "bin/sh").exists()
    }

    // ── ffmpeg statis bawaan APK (tanpa apt/dpkg) ─────────────────────────
    private val BUNDLED_FFMPEG_ASSETS = listOf("ffmpeg-aarch64", "ffmpeg", "bin/ffmpeg")

    /** Nama aset ffmpeg statis yang benar-benar ada di APK, atau null. */
    fun bundledFfmpegAsset(context: Context): String? {
        return try {
            val names = context.assets.list("")?.toSet() ?: emptySet()
            BUNDLED_FFMPEG_ASSETS.firstOrNull { names.contains(it) }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Salin biner ffmpeg statis ARM64 dari assets ke $PREFIX/bin/ffmpeg + chmod +x.
     * Tidak pernah memblokir start studio-bridge: hasil false hanya dilaporkan
     * apa adanya di /api/runtime/verify.
     */
    fun installBundledFfmpeg(context: Context): Boolean {
        val paths = getPaths(context)
        val target = File(paths.prefixDir, "bin/ffmpeg")
        if (target.exists() && target.length() > 0L) {
            try { Os.chmod(target.absolutePath, 0b111_101_101) } catch (_: Exception) {}
            return true
        }
        val asset = bundledFfmpegAsset(context) ?: return false
        return try {
            target.parentFile?.mkdirs()
            context.assets.open(asset).use { input ->
                FileOutputStream(target).use { output -> input.copyTo(output) }
            }
            Os.chmod(target.absolutePath, 0b111_101_101)
            Log.i(TAG, "ffmpeg statis dipasang dari assets/$asset")
            true
        } catch (e: Exception) {
            Log.w(TAG, "Gagal memasang ffmpeg statis: ${e.message}")
            false
        }
    }

    // ── Gate Instalasi Baru vs Update Aman Data ────────────────────────────
    private const val PREFS = "studio_install_state"
    private const val KEY_BOOTSTRAP_DONE = "bootstrap_done"
    const val MODE_FRESH = "fresh"
    const val MODE_UPDATE = "update"

    /** Data user yang WAJIB selamat saat update APK. */
    fun userDataPaths(context: Context): List<File> {
        val home = File(getPaths(context).homeDir, "ContentStudio")
        return listOf(
            File(home, "workspaces"),
            File(home, "library"),
            File(home, "config/providers.json")
        )
    }

    fun hasUserData(context: Context): Boolean {
        return userDataPaths(context).any { it.exists() }
    }

    /**
     * "fresh" = instalasi bersih pertama (setup runtime awal).
     * "update" = APK diperbarui / data user sudah ada → data dilindungi.
     */
    fun installMode(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val completed = prefs.getBoolean(KEY_BOOTSTRAP_DONE, false)
        return if (completed || hasUserData(context) || isBootstrapInstalled(context)) {
            MODE_UPDATE
        } else {
            MODE_FRESH
        }
    }

    fun markInstallComplete(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_BOOTSTRAP_DONE, true)
            .apply()
    }

    fun install(
        context: Context,
        onProgress: (String) -> Unit = {},
    ) {
        val paths = getPaths(context)
        val prefixFile = File(paths.prefixDir)

        // UPDATE AMAN DATA: bila bootstrap sudah ada, jangan sentuh apa pun.
        // workspaces/, library/, dan config/providers.json tidak pernah dihapus
        // atau ditimpa oleh proses pemasangan.
        if (prefixFile.isDirectory && File(prefixFile, "bin/sh").exists()) {
            Log.i(TAG, "Bootstrap sudah terpasang di ${paths.prefixDir}")
            File(paths.homeDir).mkdirs()
            File(paths.tmpDir).mkdirs()
            markInstallComplete(context)
            return
        }

        onProgress("Mengekstrak arsip Linux bootstrap...")

        val stagingPath = "${paths.filesDir}/usr-staging"
        val stagingFile = File(stagingPath)

        if (stagingFile.exists()) {
            deleteRecursive(stagingFile)
        }

        val archName = determineArchName()
        val assetName = "bootstrap-$archName.zip"
        val termuxPrefix = "/data/data/com.termux/files/usr"

        Log.i(TAG, "Mengekstrak $assetName ke $stagingPath")

        val buffer = ByteArray(8192)
        val symlinks = mutableListOf<Pair<String, String>>()

        context.assets.open(assetName).use { assetStream ->
            ZipInputStream(assetStream).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (entry.name == "SYMLINKS.txt") {
                        val reader = BufferedReader(InputStreamReader(zip))
                        var line = reader.readLine()
                        while (line != null) {
                            val parts = line.split("\u2190")
                            if (parts.size == 2) {
                                var target = parts[0]
                                if (target.startsWith(termuxPrefix)) {
                                    target = target.replace(termuxPrefix, paths.prefixDir)
                                }
                                val linkPath = "$stagingPath/${parts[1]}"
                                symlinks.add(target to linkPath)
                                val parentFile = File(linkPath).parentFile
                                if (parentFile != null) {
                                    ensureParentDir(parentFile)
                                }
                            }
                            line = reader.readLine()
                        }
                    } else {
                        val targetFile = File(stagingPath, entry.name)
                        val isDir = entry.isDirectory

                        ensureParentDir(if (isDir) targetFile else targetFile.parentFile!!)
                        if (isDir) {
                            targetFile.mkdirs()
                        } else {
                            FileOutputStream(targetFile).use { out ->
                                var len = zip.read(buffer)
                                while (len != -1) {
                                    out.write(buffer, 0, len)
                                    len = zip.read(buffer)
                                }
                            }
                            if (shouldBeExecutable(entry.name)) {
                                Os.chmod(targetFile.absolutePath, 0b111_000_000)
                            }
                        }
                    }
                    entry = zip.nextEntry
                }
            }
        }

        if (symlinks.isEmpty()) {
            throw RuntimeException("SYMLINKS.txt tidak ditemukan di dalam arsip bootstrap")
        }

        onProgress("Membangun symlink sistem...")
        for ((target, linkPath) in symlinks) {
            try {
                val linkFile = File(linkPath)
                if (linkFile.exists() || linkFile.isDirectory) {
                    deleteRecursive(linkFile)
                }
                Os.symlink(target, linkPath)
            } catch (e: Exception) {
                Log.w(TAG, "Gagal membuat symlink $linkPath -> $target: ${e.message}")
            }
        }

        if (prefixFile.exists()) {
            deleteRecursive(prefixFile)
        }
        if (!stagingFile.renameTo(prefixFile)) {
            throw RuntimeException("Gagal memindahkan $stagingPath ke ${paths.prefixDir}")
        }

        File(paths.homeDir).mkdirs()
        File(paths.tmpDir).mkdirs()

        onProgress("Mengonfigurasi apt dan dpkg...")
        fixTermuxPaths(paths)

        Log.i(TAG, "Bootstrap berhasil dipasang di ${paths.prefixDir}")
        markInstallComplete(context)
    }

    private fun fixTermuxPaths(paths: Paths) {
        val prefix = paths.prefixDir
        val termuxPrefix = "/data/data/com.termux/files/usr"

        val aptConf = File(prefix, "etc/apt/apt.conf")
        ensureParentDir(aptConf.parentFile!!)
        aptConf.writeText(
            """
            Dir "/";
            Dir::State "$prefix/var/lib/apt/";
            Dir::State::status "$prefix/var/lib/dpkg/status";
            Dir::Cache "$prefix/var/cache/apt/";
            Dir::Log "$prefix/var/log/apt/";
            Dir::Etc "$prefix/etc/apt/";
            Dir::Etc::SourceList "$prefix/etc/apt/sources.list";
            Dir::Etc::SourceParts "";
            Dir::Bin::dpkg "$prefix/bin/dpkg";
            Dir::Bin::Methods "$prefix/lib/apt/methods/";
            Dir::Bin::apt-key "$prefix/bin/apt-key";
            Dpkg::Options:: "--force-configure-any";
            Dpkg::Options:: "--force-bad-path";
            Dpkg::Options:: "--instdir=$prefix";
            Acquire::AllowInsecureRepositories "true";
            """.trimIndent() + "\n"
        )

        File(prefix, "var/log/apt").mkdirs()

        val sourcesList = File(prefix, "etc/apt/sources.list")
        if (sourcesList.exists()) {
            val content = sourcesList.readText()
            sourcesList.writeText(
                content
                    .replace("https://", "http://")
                    .replace("com.termux", "com.contentstudio.app")
            )
        }

        val dpkgStatus = File(prefix, "var/lib/dpkg/status")
        if (dpkgStatus.exists()) {
            val content = dpkgStatus.readText()
            dpkgStatus.writeText(content.replace(termuxPrefix, prefix))
        }

        File(prefix, "var/lib/dpkg/info").mkdirs()
        File(prefix, "var/lib/dpkg/updates").mkdirs()
        File(prefix, "var/lib/dpkg/triggers").mkdirs()
        File(prefix, "var/cache/apt/archives/partial").mkdirs()
        File(prefix, "var/lib/apt/lists/partial").mkdirs()

        val dpkgInfoDir = File(prefix, "var/lib/dpkg/info")
        if (dpkgInfoDir.isDirectory) {
            dpkgInfoDir.listFiles()?.forEach { file ->
                if (file.name.endsWith(".list")) {
                    try {
                        val text = file.readText()
                        if (text.contains(termuxPrefix)) {
                            file.writeText(text.replace(termuxPrefix, prefix))
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Gagal memperbaiki ${file.name}: ${e.message}")
                    }
                }
            }
        }
    }

    private fun shouldBeExecutable(entryName: String): Boolean {
        return entryName.startsWith("bin/") ||
            entryName.startsWith("libexec/") ||
            entryName.startsWith("lib/apt/methods/") ||
            entryName.startsWith("lib/bash/") ||
            entryName.endsWith(".so") ||
            entryName.contains("/bin/")
    }

    private fun ensureParentDir(dir: File) {
        if (!dir.isDirectory && !dir.mkdirs()) {
            if (!dir.isDirectory) {
                throw RuntimeException("Tidak dapat membuat direktori: ${dir.absolutePath}")
            }
        }
    }

    private fun determineArchName(): String {
        for (abi in Build.SUPPORTED_ABIS) {
            when (abi) {
                "arm64-v8a" -> return "aarch64"
                "armeabi-v7a" -> return "arm"
                "x86_64" -> return "x86_64"
                "x86" -> return "i686"
            }
        }
        throw RuntimeException(
            "Arsitektur CPU tidak didukung: ${Build.SUPPORTED_ABIS.joinToString()}"
        )
    }

    private fun deleteRecursive(fileOrDir: File) {
        if (fileOrDir.isDirectory) {
            fileOrDir.listFiles()?.forEach { child ->
                deleteRecursive(child)
            }
        }
        fileOrDir.delete()
    }
}
