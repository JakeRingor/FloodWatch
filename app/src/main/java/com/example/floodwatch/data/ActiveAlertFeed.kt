package com.example.floodwatch.data

import com.example.floodwatch.util.ReportTimestampFormatter
import com.example.floodwatch.util.UiError
import com.example.floodwatch.util.toUiError
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withTimeoutOrNull
import java.net.SocketTimeoutException

internal data class ActiveAlerts(
    val alerts: List<FloodAlert> = emptyList(),
    val loading: Boolean = false,
    val error: UiError? = null
) {
    // AlertSeverity is ordered from ADVISORY to CRITICAL. Break ties by posting time.
    val priorityAlert: FloodAlert?
        get() = if (loading || error != null) null else alerts.maxWithOrNull(
            compareBy<FloodAlert> { it.severity }
                .thenBy { it.createdAt?.let(ReportTimestampFormatter::parseInstant) }
        )
}

/** A change is an invalidation, not a trusted replacement for the server's active list. */
internal class ActiveAlertFeed(
    private val changes: Flow<Unit>,
    private val load: suspend () -> List<FloodAlert>,
    private val now: () -> Long = System::currentTimeMillis
) {
    private fun snapshots(requests: Flow<Unit>) = flow {
        val fallback = flow {
            while (true) {
                delay(30_000)
                emit(Unit)
            }
        }
        val live = changes.retryWhen { error, attempt ->
            if (error !is Exception) return@retryWhen false
            currentCoroutineContext().ensureActive()
            delay(2_000L shl attempt.coerceAtMost(4).toInt())
            true
        }

        var last = emptyList<FloodAlert>()
        // One in-flight read and at most one pending refresh, even for bulk expirations.
        merge(live, fallback, requests).onStart { emit(Unit) }.conflate().collect {
            val snapshot = try {
                last = withTimeoutOrNull(12_000) { load() }
                    ?: throw SocketTimeoutException("Alert refresh timed out")
                ActiveAlerts(alerts = last)
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                ActiveAlerts(alerts = last, error = error.toUiError())
            }
            emit(snapshot)
        }
    }

    // Residents might not receive the UPDATE once an expired row is hidden by RLS.
    // Schedule local expiry independently of the network, including during outages.
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(requests: Flow<Unit>): Flow<ActiveAlerts> =
        snapshots(requests).transformLatest { state ->
            val rows = state.alerts.filter { it.isActive }.map { alert ->
                alert to alert.expiresAt?.let { ReportTimestampFormatter.parseInstant(it)?.toEpochMilli() }
            }
            while (true) {
                val time = now()
                val active = rows.filter { (_, end) -> end == null || end > time }
                emit(state.copy(alerts = active.map { it.first }))
                val next = active.mapNotNull { it.second }.minOrNull() ?: break
                delay(next - time)
            }
        }.distinctUntilChanged()
}
