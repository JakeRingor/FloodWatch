package com.example.floodwatch

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.widget.ImageView
import androidx.test.platform.app.InstrumentationRegistry
import com.example.floodwatch.ui.ResidentImage
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** Exercise the wait for a private URL without a network call or a real account. */
class ReportPhotoLoadingTest {
    @Test fun signingShowsThePreviewInsteadOfTheFailureIcon() {
        val runner = InstrumentationRegistry.getInstrumentation()
        runner.runOnMainSync {
            val view = ImageView(runner.targetContext)
            val preview = ColorDrawable(Color.BLUE)
            ResidentImage.prepare(view) {
                placeholder(preview).error(android.R.drawable.ic_dialog_alert)
            }
            assertSame(preview, view.drawable)
            ResidentImage.clear(view)
            assertNull(view.drawable)
        }
    }

    @Test fun pendingRequestWithoutThumbnailDoesNotLookLikeAnError() {
        val runner = InstrumentationRegistry.getInstrumentation()
        runner.runOnMainSync {
            val view = ImageView(runner.targetContext)
            ResidentImage.prepare(view) { error(android.R.drawable.ic_dialog_alert) }
            assertNull(view.drawable)
            ResidentImage.prepare(view) { placeholder(R.drawable.ic_boy) }
            assertNotNull(view.drawable)
            ResidentImage.clear(view)
        }
    }
}
