package com.example.floodwatch.util

import com.example.floodwatch.data.FloodReport
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class FloodRiskSelectorTest {
    private val now = Instant.parse("2026-12-14T06:00:00Z").toEpochMilli()
    private fun report(street: String, severity: Int, age: Long) = FloodReport(
        status = "VERIFIED", address = street, severity = severity,
        createdAt = Instant.ofEpochMilli(now - age).toString()
    )
    private fun pick(vararg items: FloodReport) = FloodRiskSelector.select(items.toList(), now)

    @Test fun mapDropsOlderMarkersEvenWhenTheyAreNotTheHighestRisk() {
        val old = report("A", 1, FloodRiskSelector.WINDOW_MS - 500)
        val critical = report("B", 4, 1000)
        val first = FloodRiskSelector.window(listOf(old, critical), now)
        assertEquals(now + 500, first.nextExpiry)
        val next = FloodRiskSelector.window(first.reports, now + 500)
        assertEquals(listOf(critical), next.reports)
        assertEquals(critical, FloodRiskSelector.select(next.reports, now + 500)?.report)
        val end = FloodRiskSelector.window(next.reports, now + FloodRiskSelector.WINDOW_MS)
        assertTrue(end.reports.isEmpty())
        assertNull(end.nextExpiry)
    }

    @Test fun expiredCriticalReportFallsBackToRemainingLocation() {
        val low = report("B", 1, 0)
        val rows = listOf(report("A", 4, FloodRiskSelector.WINDOW_MS - 10), low,
            report("C", 4, 0).copy(status = "PENDING"), report("D", 4, -100))
        val snapshot = FloodRiskSelector.window(rows, now + 10)
        assertEquals(listOf(low), snapshot.reports)
        assertEquals(1, FloodRiskSelector.select(snapshot.reports, now + 10)?.severity)
    }

    @Test fun newestLowAtAnotherStreetDoesNotClearCritical() {
        val critical = report("A", 4, 3000)
        assertEquals(critical, pick(report("B", 1, 0), critical)?.report)
    }

    @Test fun newerReportAtSameSpotReplacesOlderReading() {
        val high = report("A", 4, 1000).copy(latitude = 14.56, longitude = 121.1)
        val low = report(" a ", 1, 0).copy(latitude = 14.5601, longitude = 121.1)
        assertEquals(1, pick(high, low)?.severity)
        assertEquals(4, pick(high, low.copy(latitude = 14.58))?.severity)
        assertEquals(4, pick(high, low.copy(address = "B"))?.severity)
    }

    @Test fun addressFallbackAndMissingLocation() {
        val old = report("Main   St", 4, 200)
        assertEquals(1, pick(old, report("main st", 1, 0))?.severity)
        assertEquals(4, pick(old.copy(address = null), report("", 1, 0))?.severity)
    }

    @Test fun rejectsExpiredFutureDeletedAndUnverifiedReports() {
        val first = report("A", 3, 0)
        assertNull(pick(first.copy(status = "PENDING"), first.copy(deletedAt = "deleted"),
            first.copy(createdAt = "invalid"), report("B", 4, -1),
            report("C", 3, FloodRiskSelector.WINDOW_MS)))
        assertNotNull(pick(report("C", 3, FloodRiskSelector.WINDOW_MS - 1)))
    }

    @Test fun tiesUseMostRecentThenHighestAndShowPhilippineTime() {
        val result = pick(report("A", 2, 200), report("B", 1, 0), report("B", 2, 0))
        assertEquals("B", result?.location)
        assertEquals("Dec 14, 2026 • 2:00 PM PHT", result?.timestamp)
    }

    @Test fun missingSeverityUsesLevelOrUnknown() {
        val item = report("A", 2, 0).copy(severity = null)
        assertEquals(3, pick(item.copy(floodLevel = "High"))?.severity)
        assertEquals(0, pick(item)?.severity)
    }
}
