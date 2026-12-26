package com.example.floodwatch.notification

import com.example.floodwatch.data.SupabaseClient
import com.example.floodwatch.R
import com.example.floodwatch.ui.HomeActivity
import com.example.floodwatch.ui.ResidentTools

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.coroutines.resume

@Serializable
private data class DevicePushToken(
    val token: String,
    @SerialName("user_id") val userId: String,
    val platform: String = "android",
    val enabled: Boolean
)

object PushNotificationManager {
    private val delivery = ReportStatusDelivery()
    private val tokenWrites = Mutex()
    @Volatile private var registeredUser: String? = null
    @Volatile private var signingOut = false

    const val NEW_REPORT_CHANNEL_ID = "new_flood_reports"
    const val ADMIN_ALERT_CHANNEL_ID = "admin_flood_alerts"
    const val REPORT_STATUS_CHANNEL_ID = "report_status_updates"

    internal const val PROFILE_PREFS = "profile_preferences"
    internal const val PREF_FLOOD_ALERTS = "notify_flood_alerts"
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun createNotificationChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                ADMIN_ALERT_CHANNEL_ID,
                "Official flood alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Urgent flood alerts posted by FloodWatch administrators"
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(
                NEW_REPORT_CHANNEL_ID,
                "New flood reports",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Alerts when another user submits a flood report"
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(
                REPORT_STATUS_CHANNEL_ID,
                "Report status updates",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Alerts when the status of your flood report changes"
            }
        )
    }

    private fun currentResident(): String? =
        SupabaseClient.client.auth.currentUserOrNull()?.takeIf { it.emailConfirmedAt != null }?.id

    private fun enabled(context: Context, id: String): Boolean {
        val prefs = context.getSharedPreferences("${PROFILE_PREFS}_$id", Context.MODE_PRIVATE)
        // Mirror Profile's legacy migration without moving unrelated data here.
        if (prefs.all.isEmpty()) {
            return context.getSharedPreferences(PROFILE_PREFS, Context.MODE_PRIVATE)
                .getBoolean(PREF_FLOOD_ALERTS, true)
        }
        return prefs.getBoolean(PREF_FLOOD_ALERTS, true)
    }

    internal fun notificationsEnabled(context: Context): Boolean =
        !signingOut && currentResident()?.let { enabled(context, it) } == true

    fun syncCurrentDevice(context: Context) {
        val owner = currentResident() ?: return
        signingOut = false
        if (!enabled(context, owner)) registeredUser = null
        val app = context.applicationContext
        if (FirebaseApp.getApps(app).isEmpty()) return
        FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
            if (owner == currentResident()) registerRefreshedToken(app, token)
        }
    }

    fun registerRefreshedToken(context: Context, token: String) {
        applicationScope.launch {
            runCatching {
                SupabaseClient.client.auth.awaitInitialization()
                val userId = currentResident() ?: return@runCatching
                tokenWrites.withLock {
                    if (signingOut || userId != currentResident()) return@withLock
                    val enabled = enabled(context, userId)
                    SupabaseClient.client.from("device_push_tokens").upsert(
                        DevicePushToken(token = token, userId = userId, enabled = enabled)
                    )
                    registeredUser = userId.takeIf { enabled && !signingOut && it == currentResident() }
                }
            }.onFailure {
                if (it is CancellationException) throw it
                android.util.Log.w("FloodWatch", "Could not register push notifications")
            }
        }
    }

    suspend fun unregisterCurrentDevice(context: Context) {
        beginLogout(context)
        if (FirebaseApp.getApps(context).isEmpty()) return
        val token = currentToken() ?: return
        try {
            tokenWrites.withLock {
                SupabaseClient.client.from("device_push_tokens").delete {
                    filter { eq("token", token) }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Logout must still succeed if token cleanup is temporarily offline.
        }
    }

    @Synchronized private fun beginLogout(context: Context) {
        signingOut = true
        registeredUser = null
        // Remove private addresses, not public barangay warnings or saved history.
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.activeNotifications.filter { it.notification.channelId == REPORT_STATUS_CHANNEL_ID }
            .forEach { manager.cancel(it.tag, it.id) }
    }

    private suspend fun currentToken(): String? = suspendCancellableCoroutine { continuation ->
        FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
            if (continuation.isActive) {
                continuation.resume(if (task.isSuccessful) task.result else null)
            }
        }
    }

    @Synchronized fun showIncomingReportNotification(
        context: Context,
        title: String,
        body: String,
        reportId: String?,
        channelId: String = NEW_REPORT_CHANNEL_ID,
        status: String? = null,
        fromRealtime: Boolean = false
    ) {
        val owner = currentResident() ?: return
        if (signingOut || !enabled(context, owner)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return

        val key = reportId?.takeIf { it.isNotBlank() }?.let { "$channelId:$it" }
        val state = status?.uppercase()
        // Background FCM can go straight to the system tray, so save Realtime history too.
        ResidentTools.record(context, title, body, key, state)
        if (fromRealtime && !delivery.useLocal(state.orEmpty(), registeredUser == owner)) return
        if (key != null && !delivery.acceptPush("$owner:$key", state.orEmpty(),
                android.os.SystemClock.elapsedRealtime())) return

        createNotificationChannels(context)
        val intent = Intent(context, HomeActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(HomeActivity.EXTRA_OPEN_ALERTS, true)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            reportId?.hashCode() ?: body.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_verified_card)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()
        NotificationManagerCompat.from(context).notify(key, if (key == null) body.hashCode() else 0, notification)
    }
}
