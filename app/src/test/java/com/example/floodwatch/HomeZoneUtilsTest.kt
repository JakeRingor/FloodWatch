package com.example.floodwatch

import com.example.floodwatch.util.HomeZoneUtils
import com.example.floodwatch.data.UserProfile
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeZoneUtilsTest {
    @Test fun addressOrOldLabelDoesNotActivateAClearedZone() {
        val profile = UserProfile("fixture", address = "Mailing address", homeZoneLabel = "Old label",
            homeZoneEnabled = false, homeLatitude = 14.5, homeLongitude = 121.1)
        assertNull(HomeZoneUtils.activeRadiusMeters(profile))
        assertNull(HomeZoneUtils.activeRadiusMeters(profile.copy(homeZoneEnabled = true, homeLatitude = null)))
        assertNull(HomeZoneUtils.activeRadiusMeters(null))
    }

    @Test fun enabledZoneUsesTheDeliveryDefaultEvenWithoutLabel() {
        val profile = UserProfile("fixture", homeZoneEnabled = true, homeLatitude = 14.5, homeLongitude = 121.1)
        assertEquals(2_000, HomeZoneUtils.activeRadiusMeters(profile))
        assertEquals(250, HomeZoneUtils.activeRadiusMeters(profile.copy(homeRadiusMeters = 250)))
        assertEquals(10_000, HomeZoneUtils.activeRadiusMeters(profile.copy(homeRadiusMeters = 10_001)))
    }

    @Test
    fun `same coordinate is inside the home zone`() {
        assertTrue(HomeZoneUtils.isWithinRadius(14.5374, 121.1099, 14.5374, 121.1099, 250))
    }

    @Test
    fun `distant coordinate is outside a two kilometer zone`() {
        assertFalse(HomeZoneUtils.isWithinRadius(14.5374, 121.1099, 14.6000, 121.1099, 2_000))
    }

    @Test
    fun `notification radius is constrained to safe limits`() {
        assertEquals(250, HomeZoneUtils.normalizeRadius(1))
        assertEquals(10_000, HomeZoneUtils.normalizeRadius(50_000))
    }
}
