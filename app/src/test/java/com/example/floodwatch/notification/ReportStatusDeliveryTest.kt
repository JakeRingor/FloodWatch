package com.example.floodwatch.notification

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportStatusDeliveryTest {
    private val delivery = ReportStatusDelivery()

    @Test fun pushOwnsModerationButNotPending() {
        for (status in listOf("DISMISSED", "VERIFIED", "INVALID_IMAGE", "INVALID_INFORMATION")) {
            assertFalse(delivery.useLocal(status, true))
            assertTrue(delivery.useLocal(status, false))
        }
        assertTrue(delivery.useLocal("PENDING", true))
    }

    @Test fun repeatedDismissalIsSuppressedButOtherUpdatesPass() {
        assertTrue(delivery.acceptPush("a", "DISMISSED", 0))
        assertFalse(delivery.acceptPush("a", "DISMISSED", 1000))
        assertTrue(delivery.acceptPush("b", "DISMISSED", 1001))
        assertTrue(delivery.acceptPush("a", "VERIFIED", 1002))
        assertTrue(delivery.acceptPush("a", "DISMISSED", 1003))
        assertTrue(delivery.acceptPush("a", "DISMISSED", 31003))
    }

    @Test fun interleavedAlertsAndPendingDoNotHideLegitimateEvents() {
        assertTrue(delivery.acceptPush("a:official:1", "", 0))
        assertTrue(delivery.acceptPush("a:official:2", "", 1))
        assertFalse(delivery.acceptPush("a:official:1", "", 29_999))
        assertTrue(delivery.acceptPush("b:official:1", "", 29_999))
        assertTrue(delivery.acceptPush("a:report:1", "DISMISSED", 30_000))
        assertTrue(delivery.acceptPush("a:report:1", "PENDING", 30_001))
        assertTrue(delivery.acceptPush("a:report:1", "DISMISSED", 30_002))
    }
}
