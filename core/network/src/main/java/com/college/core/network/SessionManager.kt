// Session Manager

package com.college.core.network

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.college.core.model.Role
import com.college.core.model.SessionState
import com.college.core.model.User
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class SessionManager {

    @Volatile
    private var prefs: SharedPreferences? = null
    @Volatile
    private var initialized = false
    private val initLock = Any()
    private val initScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gson get() = SharedJson.gson

    private val _state = MutableStateFlow<SessionState>(SessionState.Loading)

    val state: StateFlow<SessionState> = _state.asStateFlow()

    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    val isLoggedIn: Boolean get() = _state.value is SessionState.Authenticated

    val activeToken: String?
        get() = (_state.value as? SessionState.Authenticated)?.token

    val currentUser: User?
        get() = (_state.value as? SessionState.Authenticated)?.user

    // Acting Role — local developer preview lens exposed as StateFlow; server authorization stays unchanged
    private val _actingRole = MutableStateFlow<Role?>(null)
    val actingRole: StateFlow<Role?> = _actingRole.asStateFlow()

    // Real User — unmasked backend account exposed as StateFlow to avoid per-read JSON parsing
    private val _realUser = MutableStateFlow<User?>(null)
    val realUser: StateFlow<User?> = _realUser.asStateFlow()

    // Acting Lens
    private fun applyActingLens(real: User): User {
        val acting = _actingRole.value
        if (acting == null || real.roles.contains(acting)) return real
        return real.copy(roles = setOf(acting))
    }

    // Role Switch
    fun setActingRole(role: Role?) {
        _actingRole.value = role
        prefs?.edit()?.putString(KEY_ACTING_ROLE, role?.name)?.apply()
        val authenticated = _state.value as? SessionState.Authenticated ?: return
        val real = _realUser.value ?: return
        _state.value = SessionState.Authenticated(
            user = applyActingLens(real),
            token = authenticated.token
        )
    }

    // Async Init
    fun initAsync(context: Context) {
        if (initialized) return
        val appContext = context.applicationContext
        initScope.launch {
            init(appContext)
        }
    }

    // Session Init
    fun init(context: Context) {
        if (initialized) return
        synchronized(initLock) {
            if (initialized) return
            val appContext = context.applicationContext
            prefs = createEncryptedPreferences(appContext)
            restoreSession()
            if (_state.value is SessionState.Loading) {
                _state.value = SessionState.LoggedOut
            }
            initialized = true
            _isReady.value = true
        }
    }

    // Encrypted Prefs — fails closed to RAM-only session on Keystore error and wipes legacy plaintext
    private fun createEncryptedPreferences(context: Context): SharedPreferences? {
        return try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                SECURE_PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            Log.w(TAG, "Keystore unavailable (${e.message}) — session is memory-only for this process; sign in again next launch")
            try {
                context.getSharedPreferences(FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().clear().apply()
            } catch (_: Exception) {
            }
            null
        }
    }

    // Session Restore
    private fun restoreSession() {
        val sp = prefs ?: return
        val token = sp.getString(KEY_TOKEN, null)
        val userJson = sp.getString(KEY_USER, null)
        if (!token.isNullOrBlank() && !userJson.isNullOrBlank()) {
            // Eager Expiry — checks JWT exp on restore before any API call fires 401
            if (isJwtExpired(token)) {
                sp.edit().clear().apply()
                return
            }
            try {
                val user = gson.fromJson(userJson, User::class.java)
                if (user != null && user.id.isNotBlank()) {
                    // Lens Restore — preserves acting role across process death until next login
                    _realUser.value = user
                    _actingRole.value = sp.getString(KEY_ACTING_ROLE, null)
                        ?.let { name -> Role.entries.firstOrNull { it.name == name } }
                    if (_state.value is SessionState.Loading) {
                        _state.value = SessionState.Authenticated(user = applyActingLens(user), token = token)
                    }
                }
            } catch (_: Exception) {
                sp.edit().clear().apply()
            }
        }
    }

    // JWT Expiry — checks exp claim; opaque tokens rely on 401 interceptor
    private fun isJwtExpired(token: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val parts = token.split(".")
        if (parts.size < 2) return false
        return try {
            val payload = String(
                android.util.Base64.decode(
                    parts[1],
                    android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
                )
            )
            val expSec = org.json.JSONObject(payload).optLong("exp", 0L)
            expSec in 1..(nowMs / 1000L)
        } catch (_: Exception) {
            false
        }
    }

    // Session Start — evicts cache on account switch and resets acting-role lens
    fun startSession(user: User, token: String) {
        val previousUid = currentUser?.id
        if (previousUid != null && previousUid != user.id) {
            NetworkClient.evictCacheAsync()
        }
        _realUser.value = user
        _actingRole.value = null
        _state.value = SessionState.Authenticated(user = user, token = token)
        prefs?.edit()
            ?.putString(KEY_TOKEN, token)
            ?.putString(KEY_USER, gson.toJson(user))
            ?.putString(KEY_ACTING_ROLE, null)
            ?.apply()
    }

    // Profile Refresh — updates stored user while keeping token and acting-role lens
    fun updateUser(user: User) {
        val token = activeToken ?: return
        _realUser.value = user
        _state.value = SessionState.Authenticated(user = applyActingLens(user), token = token)
        prefs?.edit()?.putString(KEY_USER, gson.toJson(user))?.apply()
    }

    // Session End
    fun endSession() {
        _realUser.value = null
        _actingRole.value = null
        _state.value = SessionState.LoggedOut
        prefs?.edit()?.clear()?.apply()
        NetworkClient.evictCacheAsync()
        DeviceCacheStore.default.clearAllAsync()
    }

    // Session Constants
    companion object {
        private const val SECURE_PREFS_NAME = "college_auth_secure_prefs"

        // Legacy Prefs — kept solely as wipe target for older plaintext credentials
        private const val FALLBACK_PREFS_NAME = "college_auth_fallback_prefs"
        private const val KEY_TOKEN = "auth_session_token"
        private const val KEY_USER = "auth_session_user_json"
        private const val KEY_ACTING_ROLE = "auth_session_acting_role"
        private const val TAG = "SessionManager"

        val default: SessionManager by lazy { SessionManager() }
    }
}
