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

// App Bootstrap — pre-warms disk, keystore, and shaders off the main thread so Activity inflation stays unblocked
class RotomApplication : Application() {
    private val warmupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Startup Warmup
    override fun onCreate() {
        super.onCreate()
        val appContext = applicationContext
        // Session Decrypt — runs in parallel so MainActivity exits Loading without waiting on network config
        warmupScope.launch {
            SessionManager.default.init(appContext)
        }
        // Shader Warmup — pre-compiles noise bitmap and AGSL shaders on a worker core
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
