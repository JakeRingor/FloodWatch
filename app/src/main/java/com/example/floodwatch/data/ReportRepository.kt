package com.example.floodwatch.data

import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.storage.storage
import io.github.jan.supabase.postgrest.exception.PostgrestRestException
import java.util.UUID
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

object ReportRepository {
    private const val REPORT_BUCKET = "flood-reports"

    /** One identity per resident/photo, kept across Retry and dismiss/re-submit. */
    class Submission(val owner: String, previous: FloodReport? = null) {
        init { require(previous == null || (previous.userId == owner && previous.id != null)) }
        val id = previous?.id ?: UUID.randomUUID().toString()
        internal var pending: FloodReport? = previous
    }

    suspend fun submit(
        submission: Submission,
        originalJpegBytes: ByteArray,
        annotatedJpegBytes: ByteArray,
        report: FloodReport,
        awaitForeground: suspend () -> Unit = {},
        checkpoint: suspend (FloodReport) -> Unit = {}
    ) {
        require(submission.owner == report.userId)
        val table = SupabaseClient.client.from("flood_reports")
        check(submission.pending == null)
        val prefix = "${submission.owner}/report_${UUID.randomUUID()}"
        val originalPath = "${prefix}_original.jpg"
        val annotatedPath = "${prefix}_annotated.jpg"
        val bucket = SupabaseClient.client.storage.from(REPORT_BUCKET)
        val candidate = report.copy(
            id = submission.id,
            imageUrl = bucket.publicUrl(annotatedPath),
            originalImageUrl = bucket.publicUrl(originalPath)
        )
        val attempted = mutableListOf<String>()
        try {
            submission.awaitOwner(awaitForeground)
            attempted += originalPath
            bucket.upload(path = originalPath, data = originalJpegBytes)
            submission.awaitOwner(awaitForeground)
            attempted += annotatedPath
            bucket.upload(path = annotatedPath, data = annotatedJpegBytes)
            submission.awaitOwner(awaitForeground)
            // The same ID and paths must be recoverable before the server can commit.
            withContext(NonCancellable) {
                checkpoint(candidate)
                submission.pending = candidate
            }
            submission.awaitOwner(awaitForeground)
            table.insert(candidate)
        } catch (error: Exception) {
            // Clean only our unique upload attempt before INSERT, or after an
            // explicit constraint/permission rejection of the first INSERT.
            // Timeouts, cancellation during insert and conflicts are ambiguous.
            val rejected = error is PostgrestRestException &&
                error.code in setOf("23502", "23503", "23514", "42501")
            if (submission.pending == null || rejected) {
                submission.pending = null
                deleteOrphans(attempted)
            }
            throw error
        }
        FloodRepository.invalidate()
    }

    // Android may suspend Auth between requests while the task is stopped.
    // Never carry credentials across the pause or continue under a different user.
    private suspend fun Submission.awaitOwner(awaitForeground: suspend () -> Unit) {
        awaitForeground()
        val auth = SupabaseClient.client.auth
        auth.awaitInitialization()
        check(auth.currentUserOrNull()?.id == owner)
    }

    internal suspend fun retry(
        submission: Submission,
        previous: FloodReport,
        awaitForeground: suspend () -> Unit = {}
    ) {
        check(previous === submission.pending)
        submission.awaitOwner(awaitForeground)
        val table = SupabaseClient.client.from("flood_reports")
        // The POST may have committed even if the response never reached us.
        // A failed read must NOT trigger an upload, a new ID or a deletion.
        val existing = table.select {
            filter {
                eq("id", submission.id)
                eq("user_id", submission.owner)
            }
        }.decodeList<FloodReport>().singleOrNull()
        if (existing != null) {
            check(existing.id == submission.id && existing.userId == submission.owner &&
                existing.imageUrl == previous.imageUrl && existing.originalImageUrl == previous.originalImageUrl)
            FloodRepository.invalidate()
            return
        }
        // A late concurrent commit still cannot duplicate the primary key.
        submission.awaitOwner(awaitForeground)
        table.insert(previous)
        FloodRepository.invalidate()
    }

    private suspend fun deleteOrphans(paths: List<String>) = withContext(NonCancellable) {
        val bucket = SupabaseClient.client.storage.from(REPORT_BUCKET)
        paths.forEach { path ->
            runCatching {
                check(withTimeoutOrNull(5_000) { bucket.delete(path); true } == true)
            }.onFailure { android.util.Log.w("FloodWatch", "Could not remove an unsubmitted report image") }
        }
    }
}
