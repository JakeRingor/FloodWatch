package com.example.floodwatch.ui

import com.example.floodwatch.data.SupabaseClient
import com.example.floodwatch.data.launchResidentChannel
import com.example.floodwatch.data.AccountAccess
import com.example.floodwatch.notification.PushNotificationManager
import com.example.floodwatch.R

import android.Manifest
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.example.floodwatch.databinding.ActivityHomeBinding
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.postgresChangeFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

class HomeActivity : AppCompatActivity() {

    internal val thumbnails = ResidentThumbnails()

    override fun onStop() {
        thumbnails.clear()
        super.onStop()
    }

    private val residentReady = kotlinx.coroutines.CompletableDeferred<String>()
    internal suspend fun awaitResidentId(): String = residentReady.await()

    private lateinit var binding: ActivityHomeBinding
    private val lastRealtimeStatus = linkedMapOf<String, String>()
    private var pendingVerifiedReportsOnly = false

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        binding = ActivityHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)

        lifecycleScope.launch {
            // Activity recreation can happen before the saved session is loaded.
            SupabaseClient.client.auth.awaitInitialization()
            val session = SupabaseClient.client.auth.currentSessionOrNull()
            val resident = session?.user
            if (resident?.emailConfirmedAt == null) {
                startActivity(Intent(this@HomeActivity, LoginActivity::class.java))
                finish()
                return@launch
            }
            try {
                if (AccountAccess.isBarangayAdmin()) {
                    SupabaseClient.client.auth.signOut()
                    Toast.makeText(this@HomeActivity, "Barangay admin accounts must use the admin website.", Toast.LENGTH_LONG).show()
                    startActivity(Intent(this@HomeActivity, LoginActivity::class.java).putExtra("from_logout", true))
                    finish()
                    return@launch
                }
                residentReady.complete(resident.id)
                initializeHome(savedInstanceState)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Fail closed if role verification is unavailable. Do not render
                // resident screens using an unverified restored session.
                Toast.makeText(this@HomeActivity, "Unable to verify account access. Please connect and sign in again.", Toast.LENGTH_LONG).show()
                startActivity(Intent(this@HomeActivity, LoginActivity::class.java).putExtra("from_logout", true))
                finish()
            }
        }
    }

    private fun initializeHome(savedInstanceState: Bundle?) {
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, 0)
            insets
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.bottomNavigation) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(0, 0, 0, systemBars.bottom)
            insets
        }

        val alertsBadge = binding.bottomNavigation.getOrCreateBadge(R.id.navigation_alerts)
        alertsBadge.isVisible = false
        alertsBadge.backgroundColor = Color.RED

        binding.bottomNavigation.setOnItemSelectedListener { item ->
            if (binding.bottomNavigation.selectedItemId == item.itemId) {
                return@setOnItemSelectedListener false
            }

            val selectedFragment: Fragment = when (item.itemId) {
                R.id.navigation_home -> HomeFragment()
                R.id.navigation_report -> ReportFragment()
                R.id.navigation_alerts -> {
                    alertsBadge.isVisible = false
                    AlertsFragment()
                }
                R.id.navigation_my_reports -> {
                    MyReportsFragment.newInstance(pendingVerifiedReportsOnly).also {
                        pendingVerifiedReportsOnly = false
                    }
                }
                R.id.navigation_profile -> ProfileFragment()
                else -> HomeFragment()
            }

            supportFragmentManager.beginTransaction()
                .setCustomAnimations(android.R.anim.fade_in, android.R.anim.fade_out)
                .replace(R.id.fragment_container, selectedFragment)
                .commit()

            true
        }

        if (savedInstanceState == null) openInitialDestination(intent)

        PushNotificationManager.syncCurrentDevice(this)
        requestNotificationPermissionIfNeeded()
        listenForReportApprovals()
    }

    fun openMyReports(verifiedOnly: Boolean = false) {
        pendingVerifiedReportsOnly = verifiedOnly
        if (binding.bottomNavigation.selectedItemId == R.id.navigation_my_reports) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, MyReportsFragment.newInstance(verifiedOnly))
                .commit()
            pendingVerifiedReportsOnly = false
        } else {
            binding.bottomNavigation.selectedItemId = R.id.navigation_my_reports
        }
    }

    private fun openInitialDestination(sourceIntent: Intent) {
        if (sourceIntent.getBooleanExtra(EXTRA_OPEN_ALERTS, false)) {
            // The navigation listener installs the fragment exactly once.
            binding.bottomNavigation.selectedItemId = R.id.navigation_alerts
            binding.bottomNavigation.getBadge(R.id.navigation_alerts)?.isVisible = false
        } else {
            supportFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, HomeFragment())
                .commit()
            binding.bottomNavigation.selectedItemId = R.id.navigation_home
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (residentReady.isCompleted && intent.getBooleanExtra(EXTRA_OPEN_ALERTS, false)) {
            openInitialDestination(intent)
            androidx.lifecycle.ViewModelProvider(this)[AlertsViewModel::class.java].refreshAlerts()
        }
    }

    private fun listenForReportApprovals() {
        val userId = SupabaseClient.client.auth.currentUserOrNull()?.id
            ?: SupabaseClient.client.auth.currentSessionOrNull()?.user?.id
            ?: return
        lifecycleScope.launchResidentChannel("report-approval-$userId") { channel ->
            val updates = channel.postgresChangeFlow<PostgresAction.Update>(schema = "public") {
                table = "flood_reports"
            }
            channel.subscribe()
            updates.collect { action ->
                val report = action.record
                val ownerId = report["user_id"]?.jsonPrimitive?.contentOrNull
                val status = report["status"]?.jsonPrimitive?.contentOrNull
                val reportId = report["id"]?.jsonPrimitive?.contentOrNull ?: return@collect
                val normalizedStatus = status?.uppercase()
                if (ownerId == userId && userId == SupabaseClient.client.auth.currentUserOrNull()?.id &&
                    normalizedStatus in NOTIFIABLE_REPORT_STATUSES) {
                    val address = report["address"]?.jsonPrimitive?.contentOrNull
                        ?: "your submitted location"
                    notifyReportStatusChanged(reportId, address, normalizedStatus!!)
                }
            }
        }
    }

    private fun notifyReportStatusChanged(reportId: String, address: String, status: String) {
        if (!PushNotificationManager.notificationsEnabled(this)) return
        // Suppress consecutive updates, not a genuine DISMISSED → PENDING → DISMISSED.
        if (lastRealtimeStatus[reportId] == status) return
        lastRealtimeStatus.remove(reportId)
        lastRealtimeStatus[reportId] = status
        if (lastRealtimeStatus.size > 128) lastRealtimeStatus.remove(lastRealtimeStatus.keys.first())

        binding.bottomNavigation.getOrCreateBadge(R.id.navigation_alerts).apply {
            isVisible = true
            backgroundColor = Color.RED
        }

        val (title, message) = when (status) {
            "VERIFIED" -> "Flood report verified" to
                "Your report at $address was verified by the admin."
            "DISMISSED" -> "Flood report dismissed" to
                "Your report at $address was dismissed by the admin."
            "INVALID_IMAGE" -> "Report needs a valid image" to
                "Your report at $address was not approved because of its image."
            "INVALID_INFORMATION" -> "Report information not verified" to
                "Your report at $address was not approved because its information could not be verified."
            else -> "Flood report under review" to
                "Your report at $address was returned to pending review."
        }
        PushNotificationManager.showIncomingReportNotification(
            this, title, message, reportId, PushNotificationManager.REPORT_STATUS_CHANNEL_ID,
            status, fromRealtime = true
        )
    }

    private fun requestNotificationPermissionIfNeeded() {
        val alertsEnabled = PushNotificationManager.notificationsEnabled(this)
        if (alertsEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    companion object {
        const val EXTRA_OPEN_ALERTS = "open_alerts"
        private val NOTIFIABLE_REPORT_STATUSES = setOf(
            "PENDING",
            "VERIFIED",
            "DISMISSED",
            "INVALID_IMAGE",
            "INVALID_INFORMATION"
        )
    }
}
