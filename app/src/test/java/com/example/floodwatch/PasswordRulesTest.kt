package com.example.floodwatch

import com.example.floodwatch.util.PasswordRules

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordRulesTest {
    @Test
    fun passwordRoundTripsWithLeadingAndTrailingSpaces() {
        val input = StringBuilder(" FloodWatch#2026 ")
        val password = PasswordRules.readSecret(input)
        input.clear()
        assertTrue(PasswordRules.isValid(password))
        assertEquals(" FloodWatch#2026 ", password)
        assertFalse(password == PasswordRules.readSecret("FloodWatch#2026"))
    }

    @Test
    fun missingOrBlankPasswordDoesNotPassValidation() {
        assertEquals("", PasswordRules.readSecret(null))
        assertFalse(PasswordRules.isValid(PasswordRules.readSecret("            ")))
    }

    @Test
    fun acceptsStrongPassword() {
        assertTrue(PasswordRules.isValid("FloodWatch#2026"))
    }

    @Test
    fun rejectsShortPassword() {
        assertFalse(PasswordRules.isValid("Flood#1"))
    }

    @Test
    fun rejectsPasswordWithoutUppercaseNumberOrSpecialCharacter() {
        assertFalse(PasswordRules.isValid("floodwatch#2026"))
        assertFalse(PasswordRules.isValid("FloodWatchOnly#"))
        assertFalse(PasswordRules.isValid("FloodWatch2026"))
    }
}
