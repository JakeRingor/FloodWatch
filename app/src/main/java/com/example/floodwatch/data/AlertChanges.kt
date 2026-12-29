package com.example.floodwatch.data

import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.realtime.realtime
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

internal fun alertChanges(): Flow<Unit> = tableChanges("flood_alerts", "mobile-alerts")

internal fun reportChanges(): Flow<Unit> =
    reportInvalidations(tableChanges("flood_reports", "mobile-verified-reports"))

private fun tableChanges(tableName: String, prefix: String): Flow<Unit> = channelFlow {
    val client = SupabaseClient.client
    val channel = client.channel("$prefix-${UUID.randomUUID()}")
    try {
        // Changes in either direction matter. Never display realtime payloads directly.
        val changes = channel.postgresChangeFlow<PostgresAction>(schema = "public") {
            table = tableName
        }
        launch(start = CoroutineStart.UNDISPATCHED) {
            changes.collect { send(Unit) }
        }
        val joined = withTimeoutOrNull(15_000) {
            channel.subscribe(blockUntilSubscribed = true)
            true
        }
        check(joined == true) { "$tableName channel join timed out" }
        // Close the initial fetch/subscribe gap and catch up after socket reconnects.
        channel.status.filter { it == RealtimeChannel.Status.SUBSCRIBED }.collect { send(Unit) }
    } finally {
        withContext(NonCancellable) {
            withTimeoutOrNull(2_000) { client.realtime.removeChannel(channel) }
        }
    }
}
