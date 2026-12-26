package com.example.floodwatch

import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.test.platform.app.InstrumentationRegistry
import com.example.floodwatch.data.FloodReport
import com.example.floodwatch.data.ReportDraft
import com.example.floodwatch.data.ReportDraftStore
import com.example.floodwatch.data.ReportRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

class ReportDraftStoreTest {
    @Test fun isolatedEncryptedCheckpoint() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(app.cacheDir, "fixture-" + UUID.randomUUID())
        check(dir.mkdir())
        val isolated = object : ContextWrapper(app) {
            override fun getNoBackupFilesDir() = dir
        }
        val owner = UUID.randomUUID().toString()
        val other = UUID.randomUUID().toString()
        val report = FloodReport(id = UUID.randomUUID().toString(), userId = owner)
        val draft = ReportDraft(
            owner, "Synthetic address", 14.1, 121.1, true, "16-30 cm",
            null, null, "UNAVAILABLE", null, null, null, null, "", "",
            report, System.currentTimeMillis()
        )
        val photo = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888)
        try {
            runBlocking {
                assertNotNull(ReportDraftStore.save(isolated, draft, photo).await())
                val stored = dir.listFiles()!!.single()
                assertTrue(stored.readText().startsWith("enc:v1:"))
                assertFalse(stored.readText().contains(draft.address))
                assertNull(ReportDraftStore.load(isolated, other))
                val recovered = requireNotNull(ReportDraftStore.load(isolated, owner))
                assertEquals(draft, recovered.first.copy(jpeg = ""))
                assertEquals(photo.width, recovered.second.width)
                assertEquals(report.id, ReportRepository.Submission(owner, recovered.first.pending).id)
                assertTrue(runCatching { ReportRepository.Submission(other, report) }.isFailure)
                ReportDraftStore.clear(isolated, other).await()
                assertTrue(stored.exists())
                stored.writeText("invalid fixture")
                assertNull(ReportDraftStore.load(isolated, owner))
                ReportDraftStore.clear(isolated, owner).await()
                assertFalse(stored.exists())
            }
        } finally {
            photo.recycle()
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }
}
