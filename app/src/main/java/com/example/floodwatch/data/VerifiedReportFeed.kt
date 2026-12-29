package com.example.floodwatch.data

import com.example.floodwatch.util.UiError
import com.example.floodwatch.util.toUiError
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.withTimeoutOrNull
import java.net.SocketTimeoutException

// Each visible screen owns its subscription. RLS can hide the UPDATE that makes
// a previously visible row private; reconcile even if the socket stays connected.
internal fun reportInvalidations(changes: Flow<Unit>): Flow<Unit> {
    val live = changes.retryWhen { error, attempt ->
        if (error !is Exception) return@retryWhen false
        currentCoroutineContext().ensureActive()
        delay(2_000L shl attempt.coerceAtMost(4).toInt())
        true
    }
    val fallback = flow {
        while (true) {
            delay(30_000)
            emit(Unit)
        }
    }
    return merge(live, fallback).conflate()
}

internal data class VerifiedReports(
    val items: List<FloodReport> = emptyList(),
    val loading: Boolean = false,
    val error: UiError? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
internal fun verifiedReportFeed(
    changes: Flow<Unit>,
    load: suspend () -> List<FloodReport>
): Flow<VerifiedReports> = flow {
    var last = emptyList<FloodReport>()
    emit(VerifiedReports(loading = true))
    changes.onStart { emit(Unit) }.mapLatest {
        // An invalidation supersedes any pre-verification read still in flight.
        try {
            val rows = withTimeoutOrNull(12_000) { load() }
                ?: throw SocketTimeoutException("Verified reports timed out")
            currentCoroutineContext().ensureActive()
            VerifiedReports(items = rows)
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            val reason = error.toUiError()
            if (reason == UiError.UNAUTHORIZED) last = emptyList()
            VerifiedReports(items = last, error = reason)
        }
    }.collect { snapshot ->
        last = snapshot.items
        emit(snapshot)
    }
}.distinctUntilChanged()
