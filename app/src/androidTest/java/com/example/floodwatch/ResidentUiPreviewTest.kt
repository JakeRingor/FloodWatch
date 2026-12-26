package com.example.floodwatch

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.test.platform.app.InstrumentationRegistry
import com.example.floodwatch.data.FloodReport
import com.example.floodwatch.databinding.ActivityHomeBinding
import com.example.floodwatch.databinding.FragmentMyReportsBinding
import com.example.floodwatch.databinding.FragmentProfileBinding
import com.example.floodwatch.ui.FloodReportAdapter
import org.junit.Assert.*
import org.junit.Test

/** Local fixtures only; no authenticated sessions, uploads or real withdrawals. */
class ResidentUiPreviewTest {
    @Test fun residentScreens() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val base = runner.targetContext
        runner.runOnMainSync {
            for (dark in listOf(false, true)) {
                val config = Configuration(base.resources.configuration).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                        (if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
                    densityDpi = 320
                    screenWidthDp = 412
                    screenHeightDp = 880
                }
                val ctx = ContextThemeWrapper(base.createConfigurationContext(config), R.style.Theme_FloodWatch)
                val inflater = LayoutInflater.from(ctx)
                val home = ActivityHomeBinding.inflate(inflater)
                val nav = home.bottomNavigation
                fun layout() {
                    fun exact(dp: Int) = View.MeasureSpec.makeMeasureSpec(dp * 2, View.MeasureSpec.EXACTLY)
                    home.root.measure(exact(412), exact(880))
                    home.root.layout(0, 0, 824, 1760)
                    home.root.jumpDrawablesToCurrentState()
                }
                fun save(screen: String) {
                    layout()
                    val bitmap = Bitmap.createBitmap(824, 1760, Bitmap.Config.ARGB_8888)
                    // Match the Activity window in both day and night configurations.
                    bitmap.eraseColor(ctx.getColor(R.color.home_dash_bg))
                    home.root.draw(Canvas(bitmap))
                    val mode = if (dark) "dark" else "light"
                    base.openFileOutput("$screen-$mode.png", 0).use {
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                    bitmap.recycle()
                }
                assertEquals(5, nav.menu.size())
                for (i in 0 until nav.menu.size()) {
                    val item = nav.menu.getItem(i)
                    nav.selectedItemId = item.itemId
                    assertTrue(item.isChecked)
                }
                val profile = FragmentProfileBinding.inflate(inflater, home.fragmentContainer, true)
                profile.textViewUserName.text = "Juan Dela Cruz"
                profile.textViewUserEmail.text = "juan@example.com"
                profile.textViewReportsSubmittedCount.text = "12"
                profile.textViewVerifiedCount.text = "8"
                profile.textViewEmergencyContactName.text = "Maria • 09•• ••• 1234"
                profile.textViewHomeZoneValue.text = "Sta. Ana • 1 km alerts"
                profile.switchFloodAlerts.performClick()
                assertTrue(profile.switchFloodAlerts.isChecked)
                save("profile")
                profile.root.scrollTo(0, profile.logoutBtn.bottom)
                val visibleBottom = profile.root.scrollY + profile.root.height
                assertTrue(profile.logoutBtn.bottom <= visibleBottom)
                assertTrue(profile.logoutBtn.top >= profile.root.scrollY)
                assertTrue(profile.resHelp.bottom < profile.logoutBtn.top)
                save("profile-settings")
                home.fragmentContainer.removeAllViews()
                nav.selectedItemId = R.id.navigation_my_reports
                val reports = FragmentMyReportsBinding.inflate(inflater, home.fragmentContainer, true)
                val filters = reports.myReportsFilters
                assertEquals(6, filters.childCount)
                for (i in 5 downTo 0) {
                    val chip = filters.getChildAt(i)
                    chip.performClick()
                    assertEquals(listOf(chip.id), filters.checkedChipIds)
                }
                var withdrawal: String? = null
                val adapter = FloodReportAdapter(onWithdraw = { withdrawal = it.id })
                val first = FloodReport(id = "a", status = "PENDING", severity = 2,
                    address = "Highway 2000, Sta. Ana", createdAt = "2026-12-14T06:20:00Z",
                    floodLevel = "Moderate", passability = "Small cars not advised",
                    description = "Water is rising near the corner.")
                adapter.submitList(listOf(first, first.copy(id = "b", status = "VERIFIED",
                    address = "Rizal Avenue, Taytay", severity = 1, floodLevel = "Low",
                    passability = "Motorcycles not advised", createdAt = "2026-12-13T01:35:00Z",
                    description = "Shallow flooding along the roadside."),
                    first.copy(id = "c", status = "WITHDRAWN", description = "Duplicate report.")))
                val list = reports.myReportsRecyclerView
                list.layoutManager = LinearLayoutManager(ctx)
                list.adapter = adapter
                layout()
                for (i in 0..1) {
                    val holder = list.findViewHolderForAdapterPosition(i) as FloodReportAdapter.ViewHolder
                    assertEquals(i == 0, holder.buttonWithdraw.visibility == View.VISIBLE)
                    holder.buttonWithdraw.performClick()
                    assertEquals("a", withdrawal)
                    holder.imageReport.visibility = View.VISIBLE
                    runner.context.assets.open("flood_demo/ba_side/$i.jpg").use {
                        holder.imageReport.setImageBitmap(BitmapFactory.decodeStream(it))
                    }
                }
                save("reports")
            }
        }
    }
}
