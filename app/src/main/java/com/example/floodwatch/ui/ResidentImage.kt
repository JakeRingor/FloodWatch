package com.example.floodwatch.ui

import android.content.ContextWrapper
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.widget.ImageView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.Glide
import com.bumptech.glide.RequestBuilder
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.request.target.DrawableImageViewTarget
import com.example.floodwatch.BuildConfig
import com.example.floodwatch.R
import com.example.floodwatch.data.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.storage.storage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.time.Duration.Companion.minutes

// Legacy public URLs remain stable identifiers for existing rows and Retry.
// Only sign canonical paths; never put a session token on an image request.
internal object ResidentImage {
    // Slow connections can exceed Glide's default before the first image byte arrives.
    private const val IMAGE_TIMEOUT_MS = 12_000
    private val slots = Semaphore(4)
    private val key = Regex("[a-zA-Z0-9_-]+/[a-zA-Z0-9_-]+[.][a-zA-Z0-9]+")

    fun path(url: String, bucket: String, origin: String): String? {
        val prefix = origin.trimEnd('/') + "/storage/v1/object/public/$bucket/"
        if (!url.startsWith(prefix)) return null
        return url.removePrefix(prefix).substringBefore('?').takeIf { key.matches(it) }
    }

    fun clear(view: ImageView) {
        (view.getTag(R.id.resident_image_job) as? Job)?.cancel()
        view.setTag(R.id.resident_image_job, null)
        Glide.with(view.context.applicationContext).clear(view)
        view.setImageDrawable(null)
    }

    fun load(view: ImageView, url: String, bucket: String = "flood-reports",
             thumbnail: ResidentThumbnails.Kind? = null,
             style: RequestBuilder<Drawable>.() -> RequestBuilder<Drawable>) {
        clear(view)
        val owner = generateSequence(view.context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<LifecycleOwner>().firstOrNull() ?: return
        val client = SupabaseClient.client
        val uid = client.auth.currentUserOrNull()?.id ?: return
        val name = path(url, bucket, BuildConfig.SUPABASE_URL)
        val request = prepare(view, style)
        if (name == null || (bucket == "profile-images" && name.substringBefore('/') != uid)) {
            view.display(request.errorPlaceholder, request.errorId)
            return
        }
        // Only card/portrait previews participate. Never store a signed URL or the full photo.
        val previews = (owner as? HomeActivity)?.thumbnails
        val generation = previews?.generation
        val previewKey = thumbnail?.let {
            ResidentThumbnails.Key(uid, name, url.substringAfter("?v=", "").substringBefore('&'), it)
        }
        val job = owner.lifecycleScope.launch {
            try {
                val signed = slots.withPermit {
                    client.storage.from(bucket).createSignedUrl(name, 5.minutes)
                }
                if (client.auth.currentUserOrNull()?.id != uid || coroutineContext[Job]?.isActive != true) return@launch
                // Re-authorize even a warm preview. A denied request must never display old pixels.
                if (previews == null || previewKey == null || generation == null) {
                    request.load(signed).into(view)
                    return@launch
                }
                val cached = previews.get(previewKey)
                if (cached != null) {
                    view.setImageBitmap(cached)
                    return@launch
                }
                request.load(signed).disallowHardwareConfig().into(object : DrawableImageViewTarget(view) {
                    override fun setResource(resource: Drawable?) {
                        if (resource != null && client.auth.currentUserOrNull()?.id != uid) return
                        super.setResource(resource)
                        if (resource is BitmapDrawable && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                            previews.put(previewKey, resource.bitmap, generation)
                        }
                    }
                })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Signing failed. Never retry with a public URL or update a recycled view.
                if (client.auth.currentUserOrNull()?.id == uid && coroutineContext[Job]?.isActive == true) {
                    if (previewKey != null) previews?.remove(previewKey)
                    view.display(request.errorPlaceholder, request.errorId)
                }
            }
        }
        view.setTag(R.id.resident_image_job, job)
    }

    internal fun prepare(
        view: ImageView,
        style: RequestBuilder<Drawable>.() -> RequestBuilder<Drawable>
    ): RequestBuilder<Drawable> {
        val request = Glide.with(view.context).asDrawable().style()
            .timeout(IMAGE_TIMEOUT_MS)
            .diskCacheStrategy(DiskCacheStrategy.NONE).skipMemoryCache(true)
        // A null Glide model triggers the error drawable. Wait for the signed URL instead.
        view.display(request.placeholderDrawable, request.placeholderId)
        return request
    }

    private fun ImageView.display(drawable: Drawable?, @androidx.annotation.DrawableRes id: Int) {
        if (drawable != null) setImageDrawable(drawable) else setImageResource(id)
    }
}
