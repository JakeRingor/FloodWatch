package com.example.floodwatch

import android.graphics.Bitmap
import com.example.floodwatch.ui.ResidentThumbnails
import org.junit.Assert.*
import org.junit.Test

class NavigationThumbnailTest {
    private val key = ResidentThumbnails.Key("viewer", "owner/p.jpg", "1", ResidentThumbnails.Kind.MY_REPORT)
    private fun image() = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)

    @Test fun isolatesResidentVersionAndCrop() {
        val store = ResidentThumbnails()
        val original = image()
        store.put(key, original, store.generation)
        val copy = store.get(key)
        assertNotNull(copy)
        assertNotSame(original, copy)
        original.recycle()
        assertFalse(copy!!.isRecycled)
        assertNull(store.get(key.copy(viewer = "other")))
        assertNull(store.get(key.copy(version = "2")))
        assertNull(store.get(key.copy(kind = ResidentThumbnails.Kind.VERIFIED_REPORT)))
        store.remove(key)
        assertNull(store.get(key))
    }

    @Test fun expiresAndRejectsLateWritesAfterClear() {
        var clock = 123L
        val store = ResidentThumbnails(now = { clock })
        val initial = store.generation
        val bitmap = image()
        store.put(key, bitmap, initial)
        clock += 59_999
        assertNotNull(store.get(key))
        clock++
        assertNull(store.get(key))
        store.put(key, bitmap, initial)
        store.clear()
        assertNull(store.get(key))
        store.put(key, bitmap, initial)
        assertNull(store.get(key))
    }

    @Test fun evictionIsBoundedByBytes() {
        val bitmap = image()
        val store = ResidentThumbnails(bitmap.allocationByteCount)
        val next = key.copy(path = "other/p.jpg")
        store.put(key, bitmap, store.generation)
        store.put(next, bitmap, store.generation)
        assertNull(store.get(key))
        assertNotNull(store.get(next))
        store.put(key, Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888), store.generation)
        assertNull(store.get(key))
        assertNotNull(store.get(next))
    }
}
