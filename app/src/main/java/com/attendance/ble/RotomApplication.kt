package com.attendance.ble

import android.app.Application
import com.college.core.network.DeviceCacheStore
import com.college.core.network.NetworkClient
import com.college.core.network.ServerConfigManager
import com.college.core.network.SessionManager
import com.college.core.ui.components.warmUpGlassAssets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Application entry point that overlaps disk/Keystore/shader warm-up on a background thread
 * with Activity inflation so MainActivity.onCreate() stays unblocked.
 */
class RotomApplication : Application() {
    private val warmupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        val appContext = applicationContext
        warmupScope.launch {
            ServerConfigManager.default.init(appContext)
            DeviceCacheStore.default.init(appContext)
            NetworkClient.init(appContext)
            SessionManager.default.initAsync(appContext)
            warmUpGlassAssets()
        }
    }
}
