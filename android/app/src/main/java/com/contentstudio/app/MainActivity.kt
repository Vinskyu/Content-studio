package com.contentstudio.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.runtime.StudioForegroundService
import com.contentstudio.app.ui.screens.MainStudioScreen
import com.contentstudio.app.ui.theme.BgDark
import com.contentstudio.app.ui.theme.ContentStudioTheme

class MainActivity : ComponentActivity() {

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestNotificationPermissionIfNeeded()
        startRuntimeService()
        // Runtime & agen disiapkan di latar. Layar utama tampil seketika dari
        // data lokal dan tidak pernah menunggu proses ini selesai.
        LinuxRuntimeManager.prepareAgentHub(applicationContext)

        setContent {
            ContentStudioTheme {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(BgDark)
                ) {
                    MainStudioScreen()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (LinuxRuntimeManager.isReady.value) {
            Thread {
                LinuxRuntimeManager.ensureServerRunning(applicationContext)
            }.start()
        }
    }

    private fun startRuntimeService() {
        val intent = Intent(this, StudioForegroundService::class.java)
        val lifecycleIntent = Intent(this, com.contentstudio.app.runtime.RuntimeLifecycleService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
            startForegroundService(lifecycleIntent)
        } else {
            startService(intent)
            startService(lifecycleIntent)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
