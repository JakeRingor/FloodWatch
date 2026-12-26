package com.example.floodwatch.ui

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.LruCache

/** Foreground-only, main-thread copies. Never use a hit instead of a fresh Storage grant. */
internal class ResidentThumbnails(
    maxBytes: Int = 4 * 1024 * 1024,
    private val now: () -> Long = SystemClock::elapsedRealtime
) {
    enum class Kind { AVATAR, MY_REPORT, VERIFIED_REPORT }
    data class Key(val viewer: String, val path: String, val version: String, val kind: Kind)
    private data class Entry(val bitmap: Bitmap, val savedAt: Long)

    private val images = object : LruCache<Key, Entry>(maxBytes) {
        override fun sizeOf(key: Key, value: Entry) = value.bitmap.allocationByteCount
    }
    var generation = 0
        private set

    fun get(key: Key): Bitmap? {
        val entry = images.get(key) ?: return null
        if (now() - entry.savedAt in 0L until 60_000L) return entry.bitmap
        images.remove(key)
        return null
    }

    fun put(key: Key, source: Bitmap, startedIn: Int) {
        if (startedIn != generation || source.isRecycled || source.width.toLong() * source.height * 4 > images.maxSize()) return
        // Glide can recycle its own bitmap as soon as a row is rebound.
        val copy = source.copy(Bitmap.Config.ARGB_8888, false) ?: return
        images.put(key, Entry(copy, now()))
    }

    fun remove(key: Key) {
        images.remove(key)
    }

    fun clear() {
        generation++
        images.evictAll()
    }
}
