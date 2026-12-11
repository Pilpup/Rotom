package com.attendance.ble

import android.app.Application
import com.college.core.network.DeviceCacheStore
import com.college.core.network.NetworkClient
import com.college.core.network.ServerConfigManager
import com.college.core.network.SessionManager
import com.college.core.ui.components.warmAvatarLoader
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
        // Decrypt persisted session first in parallel so MainActivity does not block
        // behind ServerConfigManager/NetworkClient setup before leaving SessionState.Loading.
        warmupScope.launch {
            SessionManager.default.init(appContext)
        }
        // Pre-warm noise bitmap and AGSL RuntimeShaders immediately on a worker core.
        warmupScope.launch(Dispatchers.Default) {
            warmUpGlassAssets()
            warmAvatarLoader(appContext)
        }
        warmupScope.launch {
            ServerConfigManager.default.init(appContext)
            DeviceCacheStore.default.init(appContext)
            NetworkClient.init(appContext)
        }
    }
}
