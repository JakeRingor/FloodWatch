package com.example.floodwatch.data

import org.junit.Assert.assertEquals
import org.junit.Test

class AuthRedirectTest {
    @Test fun residentSignupUsesCloudflareLandingPage() {
        assertEquals("https://floodwatch-admin.pages.dev/email-verified.html", SupabaseClient.VERIFY_EMAIL_REDIRECT)
    }

    @Test fun confirmationAndRecoveryUseSeparateAppRoutes() {
        assertEquals("com.example.floodwatch://verify-email",
            "${SupabaseClient.AUTH_SCHEME}://${SupabaseClient.VERIFY_EMAIL_HOST}")
        assertEquals("com.example.floodwatch://reset-password", SupabaseClient.RESET_PASSWORD_REDIRECT)
    }
}
