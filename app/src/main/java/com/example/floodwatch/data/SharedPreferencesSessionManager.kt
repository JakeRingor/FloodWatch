package com.example.floodwatch.data

import android.content.Context
import androidx.core.content.edit
import io.github.jan.supabase.auth.SessionManager
import io.github.jan.supabase.auth.exception.NoSessionFoundException
import io.github.jan.supabase.auth.user.UserSession
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class SharedPreferencesSessionManager(context: Context) : SessionManager {

    // Auth reloads through SessionManager after an external picker backgrounds
    // the app. Remember Me controls persistence across process death, not resumes.
    @Volatile private var transientSession: UserSession? = null
    private val prefs = context.getSharedPreferences("supabase_session", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun saveSession(session: UserSession) {
        if (!isPersistentSessionsEnabled()) {
            transientSession = session
            prefs.edit { remove(KEY_SESSION) }
            return
        }
        transientSession = null
        val encryptedSession = SecureSessionCipher.encrypt(json.encodeToString(session))
        prefs.edit { putString(KEY_SESSION, encryptedSession) }
    }

    override suspend fun loadSession(): UserSession =
        loadSessionOrNull() ?: throw NoSessionFoundException()

    override suspend fun loadSessionOrNull(): UserSession? {
        if (!isPersistentSessionsEnabled()) return transientSession
        return try {
            val storedSession = prefs.getString(KEY_SESSION, null) ?: return null
            val sessionJson = if (SecureSessionCipher.isEncrypted(storedSession)) {
                SecureSessionCipher.decrypt(storedSession)
            } else {
                // One-time migration for sessions saved before Keystore encryption.
                storedSession
            }
            json.decodeFromString<UserSession>(sessionJson).also {
                if (!SecureSessionCipher.isEncrypted(storedSession)) {
                    prefs.edit { putString(KEY_SESSION, SecureSessionCipher.encrypt(sessionJson)) }
                }
            }
        } catch (_: Exception) {
            // A restored, corrupt, or invalidated session must not fail repeatedly.
            prefs.edit { remove(KEY_SESSION) }
            null
        }
    }

    override suspend fun deleteSession() {
        transientSession = null
        prefs.edit { remove(KEY_SESSION) }
    }

    fun setPersistentSessionsEnabled(enabled: Boolean) {
        transientSession = null
        prefs.edit { putBoolean(KEY_PERSIST_SESSION, enabled) }
        if (!enabled) prefs.edit { remove(KEY_SESSION) }
    }

    fun isPersistentSessionsEnabled(): Boolean = try {
        // Preserve the behavior of existing installations until the user
        // explicitly changes the checkbox on the login screen.
        prefs.getBoolean(KEY_PERSIST_SESSION, true)
    } catch (_: ClassCastException) {
        // A malformed preference is not consent to restore a saved login.
        setPersistentSessionsEnabled(false)
        false
    }

    private companion object {
        const val KEY_SESSION = "session"
        const val KEY_PERSIST_SESSION = "persist_session"
    }
}
