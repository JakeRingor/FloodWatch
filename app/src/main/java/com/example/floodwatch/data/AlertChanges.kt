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

internal fun alertChanges(): Flow<Unit> = channelFlow {
    val client = SupabaseClient.client
    val channel = client.channel("mobile-alerts-${UUID.randomUUID()}")
    try {
        // Do not filter on is_active: an UPDATE to false must invalidate the list too.
        val changes = channel.postgresChangeFlow<PostgresAction>(schema = "public") {
            table = "flood_alerts"
        }
        launch(start = CoroutineStart.UNDISPATCHED) {
            changes.collect { send(Unit) }
        }
        val joined = withTimeoutOrNull(15_000) {
            channel.subscribe(blockUntilSubscribed = true)
            true
        }
        check(joined == true) { "Alert channel join timed out" }
        // Close the initial fetch/subscribe gap and catch up after socket reconnects.
        channel.status.filter { it == RealtimeChannel.Status.SUBSCRIBED }.collect { send(Unit) }
    } finally {
        withContext(NonCancellable) {
            withTimeoutOrNull(2_000) { client.realtime.removeChannel(channel) }
        }
    }
}
