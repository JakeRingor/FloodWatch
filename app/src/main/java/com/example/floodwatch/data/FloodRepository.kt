package com.example.floodwatch.data

import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Central data source for flood alerts/reports. UI classes never build database queries. */
object FloodRepository {
    private const val CACHE_TTL_MS = 60_000L
    private const val DASHBOARD_LIMIT = 100L
    private val cacheMutex = Mutex()
    private var cachedPermanentZones: CacheEntry<PermanentFloodZone>? = null

    // The foreground feed serializes alert reads. Never queue them behind map/report I/O.
    suspend fun activeAlerts(): List<FloodAlert> =
        SupabaseClient.client.from("flood_alerts").select {
            filter { eq("is_active", true) }
            order("created_at", Order.DESCENDING)
            range(0, DASHBOARD_LIMIT - 1)
        }.decodeList<FloodAlert>()

    // Always re-read shared reports after a change or foreground resume. Never queue
    // that read behind the permanent-zone cache. RLS remains authoritative.
    private suspend fun verifiedPage(offset: Long, since: String?): List<FloodReport> =
        SupabaseClient.client.from("flood_reports").select {
            filter {
                ilike("status", "VERIFIED")
                FloodReport::deletedAt.isExact(null)
                exact("archived_at", null)
                if (since != null) gt("created_at", since)
            }
            order("created_at", Order.DESCENDING)
            order("id", Order.DESCENDING)
            range(offset, offset + DASHBOARD_LIMIT - 1)
        }.decodeList()

    suspend fun verifiedReports(): List<FloodReport> = verifiedPage(0, null)

    // Home needs all locations within the window, even on days with over 100 reports.
    suspend fun homeReports(cutoff: Long): List<FloodReport> {
        val items = mutableListOf<FloodReport>()
        val since = java.time.Instant.ofEpochMilli(cutoff).toString()
        do {
            val page = verifiedPage(items.size.toLong(), since)
            items.addAll(page)
        } while (page.size == DASHBOARD_LIMIT.toInt())
        return items
    }

    suspend fun userReports(
        userId: String,
        statusPatterns: List<String>,
        offset: Long,
        pageSize: Long
    ): List<FloodReport> = SupabaseClient.client.from("flood_reports").select {
        filter {
            eq("user_id", userId)
            when (statusPatterns.size) {
                1 -> ilike("status", statusPatterns.first())
                in 2..Int.MAX_VALUE -> ilikeAny("status", statusPatterns)
            }
        }
        order("created_at", Order.DESCENDING)
        range(offset, offset + pageSize - 1)
    }.decodeList()

    suspend fun withdrawPendingReport(reportId: String): Boolean =
        SupabaseClient.client.postgrest.rpc(
            function = "withdraw_own_pending_report",
            parameters = buildJsonObject { put("p_report_id", reportId) }
        ).decodeAs()

    suspend fun permanentFloodZones(forceRefresh: Boolean = false): List<PermanentFloodZone> =
        cacheMutex.withLock {
            cachedPermanentZones?.takeIf { !forceRefresh && it.isFresh() }?.items?.let {
                return@withLock it
            }
            val items = SupabaseClient.client.from("permanent_flood_zones").select {
                filter { eq("is_active", true) }
                order("name", Order.ASCENDING)
            }.decodeList<PermanentFloodZone>()
            cachedPermanentZones = CacheEntry(items)
            items
        }

    fun invalidate() {
        cachedPermanentZones = null
    }

    private data class CacheEntry<T>(
        val items: List<T>,
        val loadedAt: Long = System.currentTimeMillis()
    ) {
        fun isFresh(): Boolean = System.currentTimeMillis() - loadedAt < CACHE_TTL_MS
    }
}
