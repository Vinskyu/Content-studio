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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.runtime.RuntimeLifecycleService
import com.contentstudio.app.runtime.StudioForegroundService
import com.contentstudio.app.ui.screens.MainStudioScreen
import com.contentstudio.app.ui.screens.SetupScreen
import com.contentstudio.app.ui.theme.ContentStudioTheme
import com.contentstudio.app.ui.theme.StudioDesignSystem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        requestNotificationPermissionIfNeeded()
        startRuntimeService()

        setContent {
            val isReady by LinuxRuntimeManager.isReady.collectAsState()
            var checkedPhysical by remember { mutableStateOf(false) }

            LaunchedEffect(Unit) {
                val valid = withContext(Dispatchers.IO) {
                    LinuxRuntimeManager.isPhysicallyReady(applicationContext)
                }
                checkedPhysical = true
                if (!valid) {
                    LinuxRuntimeManager.startSetup(applicationContext)
                } else {
                    LinuxRuntimeManager.preWarmAsync(applicationContext)
                }
            }

            ContentStudioTheme {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(StudioDesignSystem.BgCanvas)
                ) {
                    if (!checkedPhysical || !isReady) {
                        SetupScreen()
                    } else {
                        MainStudioScreen()
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        LinuxRuntimeManager.cancelIdleSleep()
        if (LinuxRuntimeManager.isReady.value) {
            Thread {
                LinuxRuntimeManager.ensureServerRunning(applicationContext)
            }.start()
        }
    }

    override fun onStop() {
        super.onStop()
        LinuxRuntimeManager.scheduleIdleSleep(applicationContext)
    }

    private fun startRuntimeService() {
        val intent = Intent(this, StudioForegroundService::class.java)
        val lifecycleIntent = Intent(this, RuntimeLifecycleService::class.java)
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
