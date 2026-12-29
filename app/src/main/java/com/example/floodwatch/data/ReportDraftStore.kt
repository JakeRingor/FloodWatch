package com.example.floodwatch.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

@Serializable
internal data class ReportDraft(
    val owner: String,
    val address: String,
    val latitude: Double,
    val longitude: Double,
    val located: Boolean,
    val depth: String,
    val elevation: Double?,
    val accuracy: Float?,
    val source: String,
    val wheels: Int?,
    val confidence: Float?,
    val submerged: Float?,
    val estimate: Float?,
    val analysis: String,
    val wheelText: String,
    val pending: FloodReport?,
    val savedAt: Long,
    val jpeg: String = "",
    val floodDetected: Boolean? = null,
    val analysisVersion: Int = 0
)

/** One encrypted, non-backed-up checkpoint per resident. No session or signed URLs. */
internal object ReportDraftStore {
    // Queue writes before a replacement fragment reads. No view/Activity is retained.
    private val queue = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private const val MAX_BYTES = 12 * 1024 * 1024

    private fun file(app: Context, owner: String) =
        AtomicFile(File(app.noBackupFilesDir, "report-v1-" + UUID.fromString(owner)))

    fun save(app: Context, draft: ReportDraft, photo: Bitmap) = queue.async {
        runCatching {
            val jpeg = draft.jpeg.ifEmpty {
                ByteArrayOutputStream().use {
                    check(photo.compress(Bitmap.CompressFormat.JPEG, 95, it))
                    Base64.encodeToString(it.toByteArray(), Base64.NO_WRAP)
                }
            }
            val checkpoint = draft.copy(jpeg = jpeg)
            val bytes = SecureSessionCipher.encrypt(Json.encodeToString(checkpoint)).toByteArray()
            check(bytes.size <= MAX_BYTES)
            val target = file(app, draft.owner)
            val out = target.startWrite()
            try {
                out.write(bytes)
                target.finishWrite(out)
            } catch (e: Exception) {
                target.failWrite(out)
                throw e
            }
            checkpoint
        }.onFailure { Log.w("FloodWatch", "Unable to save report draft") }.getOrNull()
    }

    suspend fun load(app: Context, owner: String) = queue.async {
        val target = file(app, owner)
        runCatching {
            val bytes = target.openRead().use {
                require(it.channel.size() in 1L..MAX_BYTES.toLong())
                it.readBytes()
            }
            val draft = Json.decodeFromString<ReportDraft>(SecureSessionCipher.decrypt(String(bytes, Charsets.UTF_8)))
            require(draft.owner == owner)
            draft.pending?.let { require(it.userId == owner && it.id != null) }
            val image = Base64.decode(draft.jpeg, Base64.NO_WRAP)
            draft to checkNotNull(BitmapFactory.decodeByteArray(image, 0, image.size))
        }.getOrNull()
    }.await()

    fun clear(app: Context, owner: String) = queue.async { file(app, owner).delete() }
}
