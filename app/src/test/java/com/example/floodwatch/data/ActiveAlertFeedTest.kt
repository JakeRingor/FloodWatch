package com.example.floodwatch.data

import com.example.floodwatch.util.UiError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.UnknownHostException

@OptIn(ExperimentalCoroutinesApi::class)
class ActiveAlertFeedTest {
    private val alert = FloodAlert(id = "1", title = "Test", message = "Sample")

    @Test
    fun highestSeverityWinsEvenIfLowerSeverityWasPostedLater() {
        val critical = alert.copy(severity = AlertSeverity.CRITICAL, createdAt = "2026-12-12T05:00:00Z")
        val newer = alert.copy(id = "2", createdAt = "2026-12-12T06:00:00Z")
        val warning = newer.copy(id = "3", severity = AlertSeverity.WARNING)
        assertEquals(critical, ActiveAlerts(listOf(newer, critical, warning)).priorityAlert)
        assertEquals(warning, ActiveAlerts(listOf(warning, newer)).priorityAlert)
    }

    @Test
    fun sameSeverityUsesNewestInstantAcrossOffsetsAndHandlesMissingTime() {
        val earlier = alert.copy(createdAt = "2026-12-12T13:00:00+08:00")
        val later = alert.copy(id = "2", createdAt = "2026-12-12T05:01:00Z")
        assertEquals(later, ActiveAlerts(listOf(earlier, later, alert)).priorityAlert)
    }

    @Test
    fun emptyOrUnavailableFeedHasNoFeaturedAlert() {
        assertNull(ActiveAlerts().priorityAlert)
        assertNull(ActiveAlerts(listOf(alert), error = UiError.OFFLINE).priorityAlert)
        assertNull(ActiveAlerts(listOf(alert), loading = true).priorityAlert)
    }

    @Test
    fun exactExpiryAndInactiveRowsNeverReachEitherTab() = runTest {
        val expired = alert.copy(severity = AlertSeverity.CRITICAL,
            expiresAt = "1970-01-01T08:00:01+08:00")
        val active = alert.copy(id = "2", expiresAt = "1970-01-01T00:00:01.001Z")
        val hidden = active.copy(id = "3", isActive = false)
        val feed = ActiveAlertFeed(emptyFlow(), { listOf(expired, hidden, active) },
            { 1_000L + testScheduler.currentTime })
        val seen = mutableListOf<ActiveAlerts>()
        backgroundScope.launch { feed.observe(emptyFlow()).collect { seen.add(it) } }
        runCurrent()
        assertEquals(listOf(active), seen.single().alerts)
        assertEquals(active, seen.single().priorityAlert)
        advanceTimeBy(1)
        runCurrent()
        assertTrue(seen.last().alerts.isEmpty())
        assertNull(seen.last().priorityAlert)
    }

    @Test
    fun expiredCriticalFallsBackToAdvisoryWithoutWaitingForNetwork() = runTest {
        val expiring = alert.copy(id = "2", severity = AlertSeverity.CRITICAL,
            expiresAt = "1970-01-01T00:00:02Z")
        val feed = ActiveAlertFeed(emptyFlow(), { listOf(alert, expiring) }, { testScheduler.currentTime })
        val featured = mutableListOf<FloodAlert?>()
        backgroundScope.launch { feed.observe(emptyFlow()).collect { featured.add(it.priorityAlert) } }
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(listOf(expiring, alert), featured)
    }

    @Test
    fun supabaseExpiryAndActiveColumnsAreDecoded() {
        val row = Json.decodeFromString<FloodAlert>(
            """{"title":"Test","message":"Sample","severity":"WATCH",
                "is_active":false,"expires_at":"2026-12-12T10:30:00.123456+00:00"}"""
        )
        assertEquals(AlertSeverity.WATCH, row.severity)
        assertEquals(false, row.isActive)
        assertEquals("2026-12-12T10:30:00.123456+00:00", row.expiresAt)
    }

    @Test
    fun timeoutDoesNotStopSubsequentLiveUpdates() = runTest {
        val changes = MutableSharedFlow<Unit>()
        val seen = mutableListOf<ActiveAlerts>()
        var reads = 0
        val feed = ActiveAlertFeed(changes, {
            if (++reads == 1) delay(60_000)
            listOf(alert)
        })
        backgroundScope.launch { feed.observe(emptyFlow()).collect { seen.add(it) } }
        advanceTimeBy(12_000)
        runCurrent()
        assertEquals(UiError.TIMEOUT, seen.last().error)
        changes.emit(Unit)
        runCurrent()
        assertNull(seen.last().error)
        assertEquals(listOf(alert), seen.last().alerts)
    }

    @Test
    fun postAndManualDeactivationDoNotWaitForPolling() = runTest {
        val changes = MutableSharedFlow<Unit>()
        var rows = emptyList<FloodAlert>()
        val feed = ActiveAlertFeed(changes, { rows })
        val seen = mutableListOf<ActiveAlerts>()
        backgroundScope.launch { feed.observe(emptyFlow()).collect { seen.add(it) } }
        runCurrent()
        rows = listOf(alert)
        changes.emit(Unit)
        runCurrent()
        rows = listOf(alert.copy(isActive = false))
        changes.emit(Unit)
        runCurrent()
        assertEquals(listOf(0, 1, 0), seen.map { it.alerts.size })
        assertEquals(0L, testScheduler.currentTime)
    }

    @Test
    fun expiryRunsDuringSlowRefreshAndDoesNotResurrectStaleRows() = runTest {
        val changes = MutableSharedFlow<Unit>()
        val seen = mutableListOf<ActiveAlerts>()
        val expiring = alert.copy(expiresAt = "1970-01-01T08:00:02+08:00")
        val later = alert.copy(id = "2", expiresAt = "1970-01-01T00:00:04Z")
        var reads = 0
        val feed = ActiveAlertFeed(changes, {
            if (++reads > 1) delay(3_000)
            listOf(expiring, later)
        }, { testScheduler.currentTime })
        backgroundScope.launch { feed.observe(emptyFlow()).collect { seen.add(it) } }
        runCurrent()
        changes.emit(Unit)
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(listOf(later), seen.last().alerts)
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(listOf(2, 1, 0), seen.map { it.alerts.size })
        assertEquals(2, reads)
    }

    @Test
    fun failedReadKeepsUnexpiredRowsAndManualRetryRestoresFeed() = runTest {
        val requests = MutableSharedFlow<Unit>()
        val seen = mutableListOf<ActiveAlerts>()
        var offline = false
        val feed = ActiveAlertFeed(emptyFlow(), {
            if (offline) throw UnknownHostException()
            listOf(alert.copy(expiresAt = "1970-01-01T00:00:01.500Z"))
        }, { testScheduler.currentTime })
        backgroundScope.launch { feed.observe(requests).collect { seen.add(it) } }
        runCurrent()
        offline = true
        requests.emit(Unit)
        runCurrent()
        assertEquals(UiError.OFFLINE, seen.last().error)
        assertEquals(1, seen.last().alerts.size)
        advanceTimeBy(1_500)
        runCurrent()
        assertTrue(seen.last().alerts.isEmpty())
        offline = false
        requests.emit(Unit)
        runCurrent()
        assertNull(seen.last().error)
        assertTrue(seen.last().alerts.isEmpty())
    }

    @Test
    fun fallbackRefreshesWithoutRealtimeAndStopsWhenClosed() = runTest {
        var reads = 0
        val feed = ActiveAlertFeed(emptyFlow(), { reads++; emptyList() })
        val job = backgroundScope.launch { feed.observe(emptyFlow()).collect {} }
        advanceTimeBy(30_000)
        assertEquals(1, reads)
        runCurrent()
        assertEquals(2, reads)
        job.cancel()
        advanceTimeBy(60_000)
        assertEquals(2, reads)
    }

    @Test
    fun reconnectLoadsChangesMissedWhileDisconnected() = runTest {
        var attempts = 0
        val changes = flow {
            if (++attempts == 1) throw IOException("Disconnected")
            emit(Unit)
        }
        val seen = mutableListOf<ActiveAlerts>()
        var rows = emptyList<FloodAlert>()
        val feed = ActiveAlertFeed(changes, { rows })
        backgroundScope.launch { feed.observe(emptyFlow()).collect { seen.add(it) } }
        runCurrent()
        rows = listOf(alert)
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(2, attempts)
        assertEquals(listOf(alert), seen.last().alerts)
    }

    @Test
    fun burstWhileLoadingQueuesOnlyOneFollowUp() = runTest {
        val changes = MutableSharedFlow<Unit>()
        val unblock = CompletableDeferred<Unit>()
        var reads = 0
        val feed = ActiveAlertFeed(changes, {
            if (++reads == 1) unblock.await()
            emptyList()
        })
        backgroundScope.launch { feed.observe(emptyFlow()).collect {} }
        runCurrent()
        repeat(10) { changes.emit(Unit) }
        runCurrent()
        assertEquals(1, reads)
        unblock.complete(Unit)
        runCurrent()
        assertEquals(2, reads)
    }
}
