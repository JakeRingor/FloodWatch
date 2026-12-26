package com.example.floodwatch

import androidx.test.platform.app.InstrumentationRegistry
import com.example.floodwatch.core.AppAppearance
import com.example.floodwatch.ui.ResidentTools
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class ResidentExtrasTest {
    private val device = InstrumentationRegistry.getInstrumentation()

    @Test fun savedSummaryAgeAndNotificationLimit() {
        val context = device.targetContext
        val store = context.getSharedPreferences("fixture_resident_tools", 0)
        val now = 1767200000000L
        store.edit().clear().putLong("synced", now).putInt("count", 6).apply()
        try {
            assertTrue(ResidentTools.readSnapshot(context, store, now + 1)!!.contains("6 verified"))
            assertNull(ResidentTools.readSnapshot(context, store, now + 86400000))
            assertNull(ResidentTools.readSnapshot(context, store, now - 1))
            repeat(33) { ResidentTools.appendEvent(store, "Local test", "Update $it", now) }
            ResidentTools.appendEvent(store, "Local test", "Update 32", now + 500)
            val events = JSONArray(store.getString("events", null))
            assertEquals(30, events.length())
            assertTrue(events.getJSONObject(0).getString("text").endsWith("Update 32"))
            assertTrue(events.getJSONObject(1).getString("text").endsWith("Update 31"))
        } finally {
            store.edit().clear().apply()
        }
    }

    @Test fun preferencesRoundTrip() {
        device.runOnMainSync {
            val ctx = device.targetContext
            val previous = AppAppearance.current(ctx)
            try {
                for (mode in AppAppearance.entries) {
                    mode.select(ctx)
                    AppAppearance.restore(ctx)
                    assertEquals(mode, AppAppearance.current(ctx))
                }
            } finally {
                previous.select(ctx)
            }
        }
    }

    @Test fun notificationHistoryUsesIdentityAcrossSourcesAndStatusTransitions() {
        val store = device.targetContext.getSharedPreferences("fixture_notification_events", 0)
        store.edit().clear().apply()
        try {
            fun append(key: String, status: String?, time: Long, body: String = "Same street") =
                ResidentTools.appendEvent(store, "Local", body, time, key, status)
            fun count() = JSONArray(store.getString("events", null)).length()
            append("report:a", "DISMISSED", 1)
            append("report:b", "DISMISSED", 2)
            append("report:a", "DISMISSED", 3, "Second transport")
            assertEquals(2, count())
            append("report:a", "PENDING", 4)
            append("report:a", "DISMISSED", 5)
            assertEquals(4, count())
            append("official:a", null, 6)
            append("official:b", null, 7)
            append("official:a", null, 8)
            assertEquals(6, count())
            append("report:a", "DISMISSED", 60_006)
            assertEquals(7, count())
        } finally {
            store.edit().clear().apply()
        }
    }
}
