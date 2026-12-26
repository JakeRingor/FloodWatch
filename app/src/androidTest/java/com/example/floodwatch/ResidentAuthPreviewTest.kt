package com.example.floodwatch

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ScrollView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class ResidentAuthPreviewTest {
    @Test fun brandMarkIsDecodedAtDisplayDensity() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val config = Configuration(base.resources.configuration).apply { densityDpi = 640 }
        val context = base.createConfigurationContext(config)
        val logo = context.getDrawable(R.drawable.fragment_home_logo) as BitmapDrawable
        // The largest placement is the 92 dp legacy launch screen, not a full-size photo.
        assertTrue("Brand bitmap exceeds 1 MiB", logo.bitmap.allocationByteCount <= 1024 * 1024)
        assertTrue("Brand bitmap too small", logo.bitmap.height >= 360)
    }

    @Test fun authAndLegalLayouts() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val base = runner.targetContext
        runner.runOnMainSync {
            for (dark in listOf(false, true)) {
                val config = Configuration(base.resources.configuration).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                        (if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
                    densityDpi = 240
                    screenWidthDp = 400
                    screenHeightDp = 840
                }
                val ctx = ContextThemeWrapper(base.createConfigurationContext(config), R.style.Theme_FloodWatch)
                val inflater = LayoutInflater.from(ctx)
                for ((name, res) in mapOf("login" to R.layout.activity_login, "signup" to R.layout.activity_signup,
                    "forgot" to R.layout.activity_forgot_password, "reset" to R.layout.activity_reset_password,
                    "legal" to R.layout.activity_legal_document)) {
                    val root = inflater.inflate(res, null)
                    if (name == "reset") {
                        root.findViewById<View>(R.id.layoutLoading).visibility = View.GONE
                        root.findViewById<View>(R.id.layoutForm).visibility = View.VISIBLE
                    }
                    fun layout(h: Int) {
                        root.measure(View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                        root.layout(0, 0, 600, h)
                    }
                    layout(1260)
                    if (name == "legal") continue
                    val height = maxOf(1260, (root as ScrollView).getChildAt(0).height + root.paddingTop + root.paddingBottom)
                    layout(height)
                    assertFalse(root.canScrollVertically(1))
                    val mode = if (dark) "dark" else "light"
                    val bitmap = Bitmap.createBitmap(600, height, Bitmap.Config.ARGB_8888)
                    // Offscreen rendering has no Activity window behind the root.
                    bitmap.eraseColor(ctx.getColor(R.color.home_dash_bg))
                    root.draw(Canvas(bitmap))
                    base.openFileOutput("$name-$mode.png", 0).use {
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                    bitmap.recycle()
                    layout(740)
                    val content = root.getChildAt(0)
                    root.scrollTo(0, content.bottom)
                    assertTrue("Form must fit or scroll to the end: $name",
                        content.bottom <= root.scrollY + root.height - root.paddingBottom)
                    root.scrollTo(0, 0)
                    layout(600)
                    assertTrue("Short viewport must scroll: $name", root.canScrollVertically(1))
                    layout(height)
                    for (id in listOf(R.id.editTextPassword, R.id.editTextConfirmPassword, R.id.editTextNewPassword)) {
                        val field = root.findViewById<EditText>(id) ?: continue
                        val box = field.parent.parent as ViewGroup
                        val eye = box.findViewById<View>(com.google.android.material.R.id.text_input_end_icon)
                        assertNotNull(field.transformationMethod)
                        eye.performClick()
                        assertNull(field.transformationMethod)
                        eye.performClick()
                        assertNotNull(field.transformationMethod)
                    }
                }
            }
        }
    }
}
