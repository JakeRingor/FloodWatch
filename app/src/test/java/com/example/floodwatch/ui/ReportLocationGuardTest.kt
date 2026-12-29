package com.example.floodwatch.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportLocationGuardTest {
    @Test fun onlyActiveVerifiedDraftMayReceiveFixes() {
        assertTrue(reportLocationEditable(true, "a", "a", false, false, false))
        assertFalse(reportLocationEditable(false, "a", "a", false, false, false))
        assertFalse(reportLocationEditable(true, null, null, false, false, false))
        assertFalse(reportLocationEditable(true, "a", null, false, false, false))
        assertFalse(reportLocationEditable(true, "a", "b", false, false, false))
    }

    @Test fun confirmationSubmissionAndPendingRetryFreezeLocation() {
        assertFalse(reportLocationEditable(true, "a", "a", true, false, false))
        assertFalse(reportLocationEditable(true, "a", "a", false, true, false))
        assertFalse(reportLocationEditable(true, "a", "a", false, false, true))
    }
}
