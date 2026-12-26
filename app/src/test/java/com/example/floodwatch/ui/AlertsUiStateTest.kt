package com.example.floodwatch.ui

import com.example.floodwatch.R
import com.example.floodwatch.data.FloodReport
import com.example.floodwatch.util.UiError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlertsUiStateTest {
    @Test
    fun reportsErrorIsNotAnEmptyResultAndClearsOnRetry() {
        val failed = AlertsUiState(reportsUnavailable = true, error = UiError.OFFLINE)
        assertEquals(R.string.verified_reports_unavailable, failed.reportsNotice)
        val retrying = failed.copy(loading = true, reportsUnavailable = false, error = null)
        assertNull(retrying.reportsNotice)
        assertEquals(R.string.fragment_alerts_text_4, retrying.copy(loading = false).reportsNotice)
    }

    @Test
    fun cachedReportsAreMarkedStaleOnlyIfTheirOwnRefreshFailed() {
        val state = AlertsUiState(reports = listOf(FloodReport()), alertsUnavailable = true,
            error = UiError.TIMEOUT)
        assertNull(state.reportsNotice)
        assertEquals(R.string.verified_reports_stale, state.copy(reportsUnavailable = true).reportsNotice)
    }
}
