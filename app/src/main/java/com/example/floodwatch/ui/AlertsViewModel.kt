package com.example.floodwatch.ui

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.floodwatch.R
import com.example.floodwatch.data.ActiveAlertFeed
import com.example.floodwatch.data.ActiveAlerts
import com.example.floodwatch.data.FloodAlert
import com.example.floodwatch.data.FloodReport
import com.example.floodwatch.data.FloodRepository
import com.example.floodwatch.data.alertChanges
import com.example.floodwatch.data.reportChanges
import com.example.floodwatch.data.verifiedReportFeed
import com.example.floodwatch.util.UiError
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn

data class AlertsUiState(
    val loading: Boolean = false,
    val alerts: List<FloodAlert> = emptyList(),
    val reports: List<FloodReport> = emptyList(),
    val alertsUnavailable: Boolean = false,
    val reportsUnavailable: Boolean = false,
    val error: UiError? = null
) {
    @get:StringRes
    val reportsNotice: Int?
        get() = when {
            reportsUnavailable && reports.isEmpty() -> R.string.verified_reports_unavailable
            reportsUnavailable -> R.string.verified_reports_stale
            !loading && reports.isEmpty() -> R.string.fragment_alerts_text_4
            else -> null
        }
}

class AlertsViewModel : ViewModel() {
    private val requests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    // Both tabs use the activity's ViewModel. No polling while neither tab is visible.
    internal val activeAlerts = ActiveAlertFeed(alertChanges(), FloodRepository::activeAlerts)
        .observe(requests)
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(stopTimeoutMillis = 0, replayExpirationMillis = 0),
            ActiveAlerts(loading = true)
        )

    private val reportRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    // Only AlertsFragment collects this cold feed. Each visit fetches fresh rows.
    private val reports = verifiedReportFeed(merge(reportChanges(), reportRequests)) {
        FloodRepository.verifiedReports()
    }

    val state = combine(activeAlerts, reports) { feed, verified ->
        AlertsUiState(
            loading = feed.loading || verified.loading,
            alerts = feed.alerts,
            reports = verified.items,
            alertsUnavailable = feed.error != null,
            reportsUnavailable = verified.error != null,
            error = feed.error ?: verified.error
        )
    }

    internal fun refreshAlerts() {
        requests.tryEmit(Unit)
    }

    fun retry() {
        refreshAlerts()
        reportRequests.tryEmit(Unit)
    }
}
