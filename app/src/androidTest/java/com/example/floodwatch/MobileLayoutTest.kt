package com.example.floodwatch

import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.camera.view.PreviewView
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.floodwatch.data.FloodReport
import com.example.floodwatch.databinding.ActivityLoginBinding
import com.example.floodwatch.databinding.FragmentAlertsBinding
import com.example.floodwatch.databinding.FragmentHomeBinding
import com.example.floodwatch.databinding.FragmentProfileBinding
import com.example.floodwatch.databinding.FragmentReportBinding
import com.example.floodwatch.ui.FloodReportAdapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Uses the real Android layouts with local data only. No login, uploads or live alerts. */
@RunWith(AndroidJUnit4::class)
class MobileLayoutTest {
    private fun onMain(block: (LayoutInflater) -> Unit) {
        val test = InstrumentationRegistry.getInstrumentation()
        test.runOnMainSync {
            val context = ContextThemeWrapper(test.targetContext, R.style.Theme_FloodWatch)
            block(LayoutInflater.from(context))
        }
    }

    @Test
    fun lazyHomeIntroInflatesWithoutReplacingDashboardControls() = onMain { inflater ->
        val home = FragmentHomeBinding.inflate(inflater)
        val panel = home.introPanel.inflate()
        assertEquals(View.VISIBLE, panel.visibility)
        assertTrue(panel.findViewById<View>(R.id.dismissIntro).isClickable)
        assertTrue(home.root.findViewById<View>(R.id.mapView) === home.mapView)
        assertTrue(home.root.findViewById<View>(R.id.refreshHome) === home.refreshHome)
    }

    @Test
    fun cameraContentAttachesToActivityContainerWithoutOpeningCamera() = onMain { inflater ->
        val content = FrameLayout(inflater.context)
        inflater.inflate(R.layout.activity_camera_capture, content, true)
        val preview = content.findViewById<PreviewView>(R.id.cameraPreview)
        assertEquals(PreviewView.ScaleType.FIT_CENTER, preview.scaleType)
        val width = 360 * 3
        val height = 800 * 3
        content.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        content.layout(0, 0, width, height)
        assertTrue(preview.height > 0)
        assertTrue(preview.height <= content.findViewById<View>(R.id.buttonCapturePhoto).top)
        for (id in listOf(R.id.buttonCloseCamera, R.id.buttonCapturePhoto, R.id.cameraProgress)) {
            assertTrue(content.findViewById<View>(id).let { it.width > 0 && it.height > 0 })
        }
    }

    @Test
    fun narrowDisplayWithLargeTextKeepsHomeAndLoginLabelsSeparate() = onMain { inflater ->
        val config = Configuration(inflater.context.resources.configuration).apply {
            fontScale = 2f
            screenWidthDp = 320
        }
        val context = ContextThemeWrapper(
            inflater.context.createConfigurationContext(config), R.style.Theme_FloodWatch
        )
        val large = LayoutInflater.from(context)
        fun layout(root: View) {
            val density = context.resources.displayMetrics.density
            root.measure(
                View.MeasureSpec.makeMeasureSpec((320 * density).toInt(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec((560 * density).toInt(), View.MeasureSpec.EXACTLY)
            )
            root.layout(0, 0, root.measuredWidth, root.measuredHeight)
        }
        fun checkRow(first: View, second: View) {
            val row = first.parent as ViewGroup
            assertTrue("Both labels need space", first.width > 0 && second.width > 0)
            assertTrue("Labels overlap", first.right <= second.left || second.right <= first.left)
            assertTrue("Labels must fit", first.right <= row.width && second.right <= row.width)
        }
        val login = ActivityLoginBinding.inflate(large)
        layout(login.root)
        checkRow(login.passwordLabel, login.textViewForgot)
        assertTrue(login.root.canScrollVertically(1))
        assertTrue(login.textViewSignUp.width > 0)

        val home = FragmentHomeBinding.inflate(large)
        assertEquals(View.GONE, home.textViewAlertDetails.visibility)
        assertTrue(home.textViewAlertDesc.text.isEmpty())
        home.textViewAlertDetails.visibility = View.VISIBLE
        home.textViewAlertUpdated.text = "Updated 25 minutes ago"
        home.textViewRiskArea.text = "Sta. Ana, Taytay, Rizal"
        home.textViewStreetStatus.text = "NOT PASSABLE"
        home.textViewEvacStatus.text = "EVACUATE"
        layout(home.root)
        val status = home.textViewEvacStatus
        assertTrue("Evacuation status clipped", status.height >= status.layout.height)
        checkRow(home.iconAlert, home.textViewActiveAlerts)
        checkRow(home.textViewActiveAlerts, home.textViewAlertDetails)
        checkRow(home.textViewRiskLevel, home.textViewStreetStatus)
    }

    @Test
    fun profileSettingsAreReachableWithLargeTextOnANarrowDisplay() = onMain { inflater ->
        val config = Configuration(inflater.context.resources.configuration).apply {
            fontScale = 2f
            screenWidthDp = 320
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
        }
        val context = ContextThemeWrapper(
            inflater.context.createConfigurationContext(config), R.style.Theme_FloodWatch
        )
        val profile = FragmentProfileBinding.inflate(LayoutInflater.from(context))
        val scroll = profile.root
        val density = context.resources.displayMetrics.density
        scroll.measure(
            View.MeasureSpec.makeMeasureSpec((320 * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((560 * density).toInt(), View.MeasureSpec.EXACTLY)
        )
        scroll.layout(0, 0, scroll.measuredWidth, scroll.measuredHeight)
        val alerts = profile.switchFloodAlerts
        assertTrue(alerts.layout.lineCount > 0)
        assertEquals(alerts.text.length, alerts.layout.getLineEnd(alerts.layout.lineCount - 1))
        assertTrue(alerts.height >= alerts.layout.height)
        assertTrue(scroll.canScrollVertically(1))
        scroll.scrollTo(0, scroll.getChildAt(0).height)
        assertTrue(profile.logoutBtn.top >= scroll.scrollY)
        assertTrue(profile.logoutBtn.bottom <= scroll.scrollY + scroll.height)
    }

    @Test
    fun profileAlertSwitchStaysDistinctInBothThemes() = onMain { inflater ->
        for (mode in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
            val config = Configuration(inflater.context.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mode
            }
            val themed = ContextThemeWrapper(
                inflater.context.createConfigurationContext(config), R.style.Theme_FloodWatch
            )
            val alerts = FragmentProfileBinding.inflate(LayoutInflater.from(themed)).switchFloodAlerts
            val card = themed.getColor(R.color.home_dash_card)
            for (checked in listOf(false, true)) {
                alerts.isChecked = checked
                val state = alerts.drawableState
                val track = requireNotNull(alerts.trackTintList).getColorForState(state, card)
                val thumb = requireNotNull(alerts.thumbTintList).getColorForState(state, track)
                assertTrue("Track blends into card", ColorUtils.calculateContrast(track, card) >= 3.0)
                assertTrue("Thumb blends into track", ColorUtils.calculateContrast(thumb, track) >= 3.0)
            }
        }
    }

    @Test
    fun restoredScreensInflateInLightAndDarkModes() = onMain { inflater ->
        val backgrounds = listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES).map { mode ->
            val config = Configuration(inflater.context.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mode
            }
            val themed = ContextThemeWrapper(
                inflater.context.createConfigurationContext(config), R.style.Theme_FloodWatch
            )
            val themedInflater = LayoutInflater.from(themed)
            val home = FragmentHomeBinding.inflate(themedInflater)
            val report = FragmentReportBinding.inflate(themedInflater)
            val alerts = FragmentAlertsBinding.inflate(themedInflater)
            assertEquals(View.NO_ID, report.radioGroupFloodLevel.checkedRadioButtonId)
            assertTrue(home.textViewAlertDesc.text.isEmpty())
            val card = themedInflater.inflate(R.layout.item_active_alert, alerts.layoutAlerts, false)
            assertTrue(card.findViewById<View>(R.id.alertStripe) != null)
            themed.getColor(R.color.home_dash_bg)
        }
        assertTrue(backgrounds.first() != backgrounds.last())
    }

    @Test
    fun dashboardBindsMapAndAlertControls() = onMain { inflater ->
        val home = FragmentHomeBinding.inflate(inflater)
        assertEquals(View.VISIBLE, home.mapView.visibility)
        assertTrue(home.textViewAlertDetails.text.isNotBlank())
        assertTrue(home.textViewRiskDetails.text.isNotBlank())
    }

    @Test
    fun depthOptionsAreMutuallyExclusive() = onMain { inflater ->
        val form = FragmentReportBinding.inflate(inflater)
        val buttons = listOf(form.radioDepthAnkle, form.radioDepthLeg, form.radioDepthKnee,
            form.radioDepthThigh, form.radioDepthWaist, form.radioDepthAboveWaist)
        assertEquals(6, form.radioGroupFloodLevel.childCount)
        assertEquals(View.NO_ID, form.radioGroupFloodLevel.checkedRadioButtonId)
        assertEquals(6, buttons.map { it.text }.distinct().size)
        for (button in buttons) {
            button.performClick()
            assertEquals(button.id, form.radioGroupFloodLevel.checkedRadioButtonId)
            assertEquals(1, buttons.count { it.isChecked })
        }
        assertTrue(form.buttonSubmit.isEnabled)
    }

    @Test
    fun verifiedReportShowsDepthAndPassabilityWithoutWithdraw() = onMain { inflater ->
        val screen = FragmentAlertsBinding.inflate(inflater)
        val adapter = FloodReportAdapter(itemLayout = R.layout.item_verified_report)
        screen.recyclerViewReports.layoutManager = LinearLayoutManager(screen.root.context)
        screen.recyclerViewReports.adapter = adapter
        val row = adapter.onCreateViewHolder(screen.recyclerViewReports, 0)
        adapter.submitList(listOf(FloodReport(id = "sample", status = "verified",
            floodLevel = "LOW", passability = "Sample guidance")))
        adapter.onBindViewHolder(row, 0)
        assertEquals("VERIFIED", row.textStatus.text.toString())
        assertTrue(row.textFloodLevel.text.contains("LOW"))
        assertTrue(row.textFloodLevel.text.contains("Sample guidance"))
        assertEquals(View.GONE, row.buttonWithdraw.visibility)
    }
}
