package com.example.floodwatch.data

import com.example.floodwatch.util.UiError
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class VerifiedReportFeedTest {
    private val other = FloodReport(id = "a-1", userId = "resident-A", status = "VERIFIED")

    @Test fun visibleResidentReceivesChangesAndReconcilesHiddenRowsOnFallback() = runTest {
        val changes = MutableSharedFlow<Unit>()
        var rows = emptyList<FloodReport>()
        var calls = 0
        val feed = verifiedReportFeed(reportInvalidations(changes)) { calls++; rows }
        val seen = mutableListOf<VerifiedReports>()
        val observer = backgroundScope.launch { feed.collect { seen += it } }
        runCurrent()
        assertTrue(seen.last().items.isEmpty())
        rows = listOf(other)
        changes.emit(Unit)
        runCurrent()
        assertEquals(listOf(other), seen.last().items)
        assertEquals(0L, testScheduler.currentTime)
        rows = emptyList()
        advanceTimeBy(30_000)
        runCurrent()
        assertTrue(seen.last().items.isEmpty())
        observer.cancel()
        advanceTimeBy(60_001)
        assertEquals(3, calls)
        assertEquals(0, changes.subscriptionCount.value)
        rows = listOf(other)
        backgroundScope.launch { feed.collect { seen += it } }
        runCurrent()
        assertEquals(4, calls)
        assertEquals(listOf(other), seen.last().items)
    }

    @Test fun verificationDuringSlowReadSupersedesStaleResponse() = runTest {
        val changes = MutableSharedFlow<Unit>()
        var calls = 0
        val feed = verifiedReportFeed(changes) {
            if (++calls == 1) {
                delay(8_000)
                emptyList()
            } else listOf(other)
        }
        val seen = mutableListOf<VerifiedReports>()
        backgroundScope.launch { feed.collect { seen += it } }
        runCurrent()
        changes.emit(Unit)
        runCurrent()
        assertEquals(listOf(other), seen.last().items)
        advanceTimeBy(9_000)
        assertEquals(2, calls)
        assertEquals(listOf(listOf(other)), seen.filterNot { it.loading }.map { it.items })
    }

    @Test fun socketRetryRechecksSnapshotAndUnauthorizedClearsOldRows() = runTest {
        var subscriptions = 0
        val reconnect = flow {
            if (++subscriptions == 1) throw IOException("offline")
            emit(Unit)
            awaitCancellation()
        }
        var reads = 0
        val feed = verifiedReportFeed(reportInvalidations(reconnect)) {
            if (++reads == 2) throw IllegalStateException("401")
            listOf(other)
        }
        val seen = mutableListOf<VerifiedReports>()
        backgroundScope.launch { feed.collect { seen += it } }
        runCurrent()
        assertEquals(listOf(other), seen.last().items)
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(UiError.UNAUTHORIZED, seen.last().error)
        assertTrue(seen.last().items.isEmpty())
        advanceTimeBy(28_000)
        runCurrent()
        assertEquals(listOf(other), seen.last().items)
    }
}
