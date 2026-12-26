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
import com.example.floodwatch.util.UiError
import com.example.floodwatch.util.toUiError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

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

    private data class Reports(
        val items: List<FloodReport> = emptyList(),
        val loading: Boolean = false,
        val error: UiError? = null
    )

    private val reports = MutableStateFlow(Reports())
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

    // Keep verified-report loading independent so it never holds up a flood alert.
    fun refresh(forceRefresh: Boolean = false) {
        if (forceRefresh) requests.tryEmit(Unit)
        if (reports.value.loading) return
        viewModelScope.launch {
            reports.value = reports.value.copy(loading = true, error = null)
            try {
                reports.value = Reports(items = FloodRepository.verifiedReports(forceRefresh))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                reports.value = reports.value.copy(loading = false, error = error.toUiError())
            }
        }
    }
}
