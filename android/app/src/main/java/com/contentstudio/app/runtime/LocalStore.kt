package com.contentstudio.app.runtime

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import javax.crypto.AEADBadTagException

/**
 * Penyimpanan lokal atomik (.tmp -> fsync -> rename) untuk cache baca UI offline
 * (< 300ms), draf ketikan otomatis, dan pemulihan aman Keystore pasca reinstall.
 */
object LocalStore {

    private const val PREFS_NAME = "contentstudio_local_prefs"

    fun prefs(context: Context): SharedPreferences {
        return try {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        } catch (e: Exception) {
            if (isKeystoreCorruption(e)) {
                runCatching {
                    val file = File(context.applicationContext.filesDir.parentFile, "shared_prefs/$PREFS_NAME.xml")
                    if (file.exists()) file.delete()
                }
            }
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }
    }

    fun isKeystoreCorruption(t: Throwable?): Boolean {
        var cur: Throwable? = t
        while (cur != null) {
            if (cur is AEADBadTagException) return true
            if (cur.javaClass.simpleName.contains("AEADBadTag", ignoreCase = true)) return true
            cur = cur.cause
        }
        return false
    }

    fun <T> withKeystoreRecovery(context: Context, onCorruptReset: () -> Unit = {}, block: () -> T): T {
        return try {
            block()
        } catch (e: Exception) {
            if (isKeystoreCorruption(e)) {
                runCatching { onCorruptReset() }
                runCatching {
                    val dir = File(context.applicationContext.filesDir.parentFile, "shared_prefs")
                    dir.listFiles()?.forEach { f ->
                        if (f.name.contains("key", ignoreCase = true) || f.name.contains("secure", ignoreCase = true)) {
                            f.delete()
                        }
                    }
                }
            }
            throw e
        }
    }

    fun atomicWriteText(target: File, content: String): Boolean {
        return try {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "${target.name}.${Process.myPidSafe()}.tmp")
            FileOutputStream(tmp).use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
                out.flush()
                runCatching { out.fd.sync() }
            }
            if (target.exists()) target.delete()
            tmp.renameTo(target)
        } catch (_: Exception) {
            false
        }
    }

    fun atomicWriteJson(target: File, json: JSONObject): Boolean =
        atomicWriteText(target, json.toString())

    fun atomicWriteJsonArray(target: File, arr: JSONArray): Boolean =
        atomicWriteText(target, arr.toString())

    fun readText(target: File): String =
        try {
            if (target.exists()) target.readText(Charsets.UTF_8) else ""
        } catch (_: Exception) {
            ""
        }

    private fun cacheDir(context: Context): File =
        File(context.applicationContext.filesDir, "studio_local_cache").apply { mkdirs() }

    fun saveHomeDraft(context: Context, text: String) {
        atomicWriteText(File(cacheDir(context), "draft_home.txt"), text)
    }

    fun loadHomeDraft(context: Context): String =
        readText(File(cacheDir(context), "draft_home.txt"))

    fun saveChatDraft(context: Context, sessionKey: String, text: String) {
        val safe = sessionKey.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "default" }
        atomicWriteText(File(cacheDir(context), "draft_chat_$safe.txt"), text)
    }

    fun loadChatDraft(context: Context, sessionKey: String): String {
        val safe = sessionKey.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "default" }
        return readText(File(cacheDir(context), "draft_chat_$safe.txt"))
    }

    fun saveProjectsCache(context: Context, json: String) {
        atomicWriteText(File(cacheDir(context), "projects_cache.json"), json)
    }

    fun loadProjectsCache(context: Context): String =
        readText(File(cacheDir(context), "projects_cache.json"))

    fun isKiloNoticeAcked(context: Context): Boolean =
        prefs(context).getBoolean("kilo_notice_acked", false)

    fun ackKiloNotice(context: Context) {
        prefs(context).edit().putBoolean("kilo_notice_acked", true).apply()
    }

    fun isNetworkAvailable(context: Context): Boolean {
        return try {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val net = cm.activeNetwork ?: return false
                val caps = cm.getNetworkCapabilities(net) ?: return false
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            } else {
                @Suppress("DEPRECATION")
                cm.activeNetworkInfo?.isConnected == true
            }
        } catch (_: Exception) {
            true
        }
    }

    private object Process {
        fun myPidSafe(): Int = try {
            android.os.Process.myPid()
        } catch (_: Throwable) {
            0
        }
    }
}
