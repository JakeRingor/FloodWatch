package com.example.floodwatch.data

import android.util.Log
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.realtime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/** The caller's lifecycle owns the channel, even when subscribe is still waiting for a socket. */
internal fun CoroutineScope.launchResidentChannel(
    prefix: String,
    collect: suspend (RealtimeChannel) -> Unit
) = launch {
    try {
        val client = SupabaseClient.client
        // Never let late cleanup from a prior view remove the replacement's channel.
        val channel = client.channel("$prefix-${UUID.randomUUID()}")
        try {
            collect(channel)
        } finally {
            // unsubscribe alone leaves the channel registered. The lifecycle is
            // already cancelling, so finish only this bounded teardown.
            withContext(NonCancellable) {
                withTimeoutOrNull(2_000L) { client.realtime.removeChannel(channel) }
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        Log.w("FloodWatch", "Resident realtime channel unavailable")
    }
}
