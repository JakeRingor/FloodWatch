package com.example.floodwatch.notification

internal class ReportStatusDelivery {
    // Mirror send-new-report-push. PENDING is only sent by Realtime.
    private val pushed = setOf("VERIFIED", "DISMISSED", "INVALID_IMAGE", "INVALID_INFORMATION")

    fun useLocal(status: String, hasPush: Boolean) = !hasPush || status !in pushed

    private val recent = linkedMapOf<String, Pair<String, Long>>()

    @Synchronized
    fun acceptPush(id: String, status: String, nowMs: Long): Boolean {
        val last = recent[id]
        if (last != null && last.first == status && nowMs - last.second < 30_000L) return false
        recent.remove(id)
        recent[id] = status to nowMs
        if (recent.size > 128) recent.remove(recent.keys.first())
        return true
    }
}
