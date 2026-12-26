package com.example.floodwatch.util

import com.example.floodwatch.data.FloodReport
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal object FloodRiskSelector {
    const val WINDOW_MS = 24L * 60 * 60 * 1000
    private const val SAME_SPOT_METERS = 25.0
    private val whitespace = Regex("\\s+")
    private val manila = DateTimeFormatter.ofPattern("MMM d, yyyy • h:mm a 'PHT'", Locale.ENGLISH)
        .withZone(ZoneId.of("Asia/Manila"))

    data class Reading(val report: FloodReport, val time: Long, val severity: Int) {
        val address = report.address?.trim()?.replace(whitespace, " ")?.ifBlank { null }
        val hasPoint = report.latitude in -90.0..90.0 && report.longitude in -180.0..180.0 &&
            (report.latitude != 0.0 || report.longitude != 0.0)
        val location: String? get() = address ?: if (hasPoint)
            String.format(Locale.US, "%.5f, %.5f", report.latitude, report.longitude) else null
        val timestamp: String get() = manila.format(Instant.ofEpochMilli(time))

        fun sameSpot(other: Reading): Boolean {
            // Do not let a nearby but differently named street clear this location.
            val named = address != null && other.address != null
            if (named && !address.equals(other.address, ignoreCase = true)) return false
            if (!hasPoint || !other.hasPoint) return named
            return PermanentFloodZoneResolver.distanceMeters(
                report.latitude, report.longitude, other.report.latitude, other.report.longitude
            ) <= SAME_SPOT_METERS
        }
    }

    data class Window(val reports: List<FloodReport>, val nextExpiry: Long?)

    private fun activeTime(report: FloodReport, now: Long): Long? {
        if (!report.status.equals("verified", true) || report.deletedAt != null) return null
        val created = report.createdAt ?: return null
        val time = runCatching { OffsetDateTime.parse(created).toInstant().toEpochMilli() }
            .getOrNull() ?: return null
        return time.takeIf { it > now - WINDOW_MS && it <= now }
    }

    fun window(reports: List<FloodReport>, now: Long): Window {
        var next: Long? = null
        val active = reports.filter { report ->
            val time = activeTime(report, now) ?: return@filter false
            next = minOf(next ?: Long.MAX_VALUE, time + WINDOW_MS)
            true
        }
        return Window(active, next)
    }

    fun select(reports: List<FloodReport>, now: Long): Reading? {
        val readings = reports.mapNotNull { report ->
            val time = activeTime(report, now) ?: return@mapNotNull null
            val level = report.severity?.takeIf { it in 1..4 } ?: when (report.floodLevel?.trim()?.uppercase()) {
                "CRITICAL" -> 4
                "HIGH" -> 3
                "MODERATE", "MEDIUM" -> 2
                "LOW" -> 1
                else -> 0
            }
            Reading(report, time, level)
        }.sortedWith(compareByDescending<Reading> { it.time }.thenByDescending { it.severity })

        val newest = mutableListOf<Reading>()
        for (reading in readings) {
            if (newest.none { it.sameSpot(reading) }) newest.add(reading)
        }
        return newest.maxWithOrNull(compareBy<Reading> { it.severity }.thenBy { it.time })
    }
}
