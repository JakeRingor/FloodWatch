package com.example.floodwatch.ui

import androidx.core.content.edit
import android.content.Context
import android.content.SharedPreferences
import android.view.View
import com.example.floodwatch.R
import com.example.floodwatch.data.SupabaseClient
import com.example.floodwatch.util.FloodRiskSelector
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.jan.supabase.auth.auth
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** No shared guest store. Never save passwords, report photos, author IDs or coordinates here. */
internal object ResidentTools {
    private val clock = DateTimeFormatter.ofPattern("MMM d, yyyy · h:mm a", Locale.ENGLISH)
        .withZone(ZoneId.of("Asia/Manila"))
    private fun prefs(context: Context): SharedPreferences? {
        val id = SupabaseClient.client.auth.currentUserOrNull()?.id ?: return null
        return context.getSharedPreferences("resident_tools_$id", Context.MODE_PRIVATE)
    }

    fun setupIntro(stub: android.view.ViewStub) {
        val store = prefs(stub.context) ?: return
        if (store.getBoolean("introduced", false)) return
        val view = stub.inflate()
        view.findViewById<View>(R.id.dismissIntro).setOnClickListener {
            view.visibility = View.GONE
            store.edit { putBoolean("introduced", true) }
        }
    }

    fun saveSnapshot(context: Context, count: Int) {
        prefs(context)?.edit {
            putLong("synced", System.currentTimeMillis())
            putInt("count", count)
        }
    }

    fun snapshot(context: Context): String? {
        val store = prefs(context) ?: return null
        return readSnapshot(context, store, System.currentTimeMillis())
    }

    internal fun readSnapshot(context: Context, store: SharedPreferences, now: Long): String? {
        val time = store.getLong("synced", 0)
        if (time <= 0L || now - time !in 0L until FloodRiskSelector.WINDOW_MS) return null
        val count = store.getInt("count", 0)
        return context.resources.getQuantityString(
            R.plurals.res_cached, count, clock.format(Instant.ofEpochMilli(time)), count
        )
    }

    private fun rows(store: SharedPreferences) =
        runCatching { JSONArray(store.getString("events", "[]")) }.getOrDefault(JSONArray())

    @Synchronized fun record(
        context: Context, title: String, message: String,
        eventKey: String? = null, status: String? = null
    ) {
        val store = prefs(context) ?: return
        appendEvent(store, title, message, System.currentTimeMillis(), eventKey, status)
    }

    internal fun appendEvent(
        store: SharedPreferences, title: String, message: String, now: Long,
        eventKey: String? = null, status: String? = null
    ) {
        val old = rows(store)
        val text = title.take(96) + "\n" + message.take(320)
        // Realtime and push can arrive in either order, with other reports between them.
        // Compare only the most recent state of this ID, not identical text from other IDs.
        val previous = if (eventKey == null) old.optJSONObject(0) else
            (0 until old.length()).firstNotNullOfOrNull { i ->
                old.optJSONObject(i)?.takeIf { it.optString("key") == eventKey }
            }
        if (previous != null && now - previous.optLong("time") in 0L..60_000L) {
            if (eventKey == null && previous.optString("text") == text) return
            if (eventKey != null && previous.optString("status") == status.orEmpty()) return
        }
        val entry = JSONObject().put("time", now).put("text", text)
            .put("key", eventKey).put("status", status)
        val items = JSONArray().put(entry)
        for (i in 0 until minOf(29, old.length())) items.put(old.opt(i))
        store.edit { putString("events", items.toString()) }
    }

    fun history(context: Context) {
        val store = prefs(context) ?: return
        val items = rows(store)
        val dialog = MaterialAlertDialogBuilder(context).setTitle(R.string.res_history)
            .setPositiveButton(android.R.string.ok, null)
        if (items.length() == 0) dialog.setMessage(R.string.res_empty)
        else {
            dialog.setMessage(buildString {
                append(context.getString(R.string.res_history_note))
                for (i in 0 until items.length()) {
                    val item = items.optJSONObject(i) ?: continue
                    append("\n\n").append(clock.format(Instant.ofEpochMilli(item.optLong("time"))))
                    append("\n").append(item.optString("text"))
                }
            })
            dialog.setNeutralButton(R.string.res_clear) { _, _ ->
                MaterialAlertDialogBuilder(context).setTitle(R.string.res_clear)
                    .setMessage("Remove saved notifications from this device for this account?")
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.res_clear) { _, _ -> store.edit { remove("events") } }.show()
            }
        }
        dialog.show()
    }
}
