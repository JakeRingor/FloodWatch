package com.example.floodwatch

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.floodwatch.data.SharedPreferencesSessionManager
import io.github.jan.supabase.auth.exception.NoSessionFoundException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SessionUpgradeTest {
    @Test fun wrongPreferenceTypesFailClosedWithoutClearingOtherSettings() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val file = "fixture_session_types"
        val prefs = app.getSharedPreferences(file, Context.MODE_PRIVATE)
        val isolated = object : ContextWrapper(app) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = prefs
        }
        try {
            val manager = SharedPreferencesSessionManager(isolated)
            prefs.edit().clear().putInt("session", 42).putBoolean("other", true).apply()
            assertTrue(manager.isPersistentSessionsEnabled())
            runBlocking { assertNull(manager.loadSessionOrNull()) }
            assertFalse(prefs.contains("session"))

            prefs.edit().putString("persist_session", "invalid").putString("session", "fixture").apply()
            assertFalse(manager.isPersistentSessionsEnabled())
            assertFalse(prefs.getBoolean("persist_session", true))
            assertFalse(prefs.contains("session"))
            assertTrue(prefs.getBoolean("other", false))
        } finally {
            app.deleteSharedPreferences(file)
        }
    }

    @Test fun oldSessionRoundTripsAndRememberMeOffClearsOnlyTheFixture() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val file = "fixture_session_upgrade"
        val prefs = app.getSharedPreferences(file, Context.MODE_PRIVATE)
        val isolated = object : ContextWrapper(app) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = prefs
        }
        // Local synthetic Supabase 3.0.1 payload. Never inject a session into the client.
        val fixture = """
            {"access_token":"sample-access","refresh_token":"sample-refresh",
             "expires_in":3600,"token_type":"bearer","expiresAt":"2026-12-18T12:00:00Z"}
        """.trimIndent()
        try {
            prefs.edit().clear().putString("session", fixture).apply()
            runBlocking {
                val manager = SharedPreferencesSessionManager(isolated)
                val session = manager.loadSession()
                assertEquals("sample-access", session.accessToken)
                val stored = requireNotNull(prefs.getString("session", null))
                assertTrue(stored.startsWith("enc:v1:"))
                assertFalse(stored.contains("sample-refresh"))
                manager.saveSession(session)
                val reopened = SharedPreferencesSessionManager(isolated)
                assertEquals(session, reopened.loadSession())
                reopened.setPersistentSessionsEnabled(false)
                reopened.saveSession(session)
                assertEquals(session, reopened.loadSession())
                assertFalse(prefs.contains("session"))
                assertNull(SharedPreferencesSessionManager(isolated).loadSessionOrNull())
                reopened.deleteSession()
                assertNull(reopened.loadSessionOrNull())
                assertTrue(runCatching { reopened.loadSession() }.exceptionOrNull() is NoSessionFoundException)
                assertFalse(prefs.contains("session"))
                reopened.setPersistentSessionsEnabled(true)
                prefs.edit().putString("session", "malformed").apply()
                assertNull(reopened.loadSessionOrNull())
                assertFalse(prefs.contains("session"))
            }
        } finally {
            app.deleteSharedPreferences(file)
        }
    }
}
