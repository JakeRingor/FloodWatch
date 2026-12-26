package com.example.floodwatch

import android.net.ConnectivityManager
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.example.floodwatch.databinding.FragmentHomeBinding
import com.example.floodwatch.ui.HomeFragment
import com.example.floodwatch.ui.LoginActivity
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Run only on an isolated offline emulator. No sign-in, credentials or live data. */
class HomeRefreshTest {
    @Test fun offlineHomeShowsRetryAndDoesNotClaimSuccessfulSync() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val cm = runner.targetContext.getSystemService(ConnectivityManager::class.java)
        assumeTrue(cm?.activeNetwork == null)
        ActivityScenario.launch(LoginActivity::class.java).use { scenario ->
            val home = HomeFragment()
            scenario.onActivity { host ->
                host.supportFragmentManager.beginTransaction()
                    .add(android.R.id.content, home, "offline-home").commitNow()
            }
            fun waitFor(condition: (FragmentHomeBinding) -> Boolean) {
                val deadline = SystemClock.elapsedRealtime() + 25_000
                while (SystemClock.elapsedRealtime() < deadline) {
                    var ok = false
                    scenario.onActivity { ok = condition(FragmentHomeBinding.bind(home.requireView())) }
                    if (ok) return
                    SystemClock.sleep(150)
                }
                fail("Dashboard did not reach expected state")
            }
            waitFor { it.homeNotice.isShown && it.homeSwipe.height > 0 &&
                it.textViewRiskLevel.text == home.getString(R.string.data_unavailable) }
            scenario.onActivity {
                val b = FragmentHomeBinding.bind(home.requireView())
                assertEquals(home.getString(R.string.home_offline), b.homeNoticeText.text)
                assertTrue(b.homeRetry.performClick())
                assertTrue(b.homeSwipe.isRefreshing)
            }
            // isRefreshing becomes false before AndroidX finishes animating the
            // previous spinner away. Dispatch a real gesture only on a focused,
            // settled view, rather than cancelling the previous animation.
            waitFor {
                val swipe = it.homeSwipe
                swipe.hasWindowFocus() && !swipe.isRefreshing &&
                    (0 until swipe.childCount).none { i ->
                        swipe.getChildAt(i).animation?.hasEnded() == false
                    }
            }
            // Deliver each event on its own frame. Sending DOWN through UP
            // in a single main-thread callback prevents drawing during the drag.
            val start = SystemClock.uptimeMillis()
            fun motion(action: Int, fraction: Float) {
                scenario.onActivity {
                    val swipe = FragmentHomeBinding.bind(home.requireView()).homeSwipe
                    val e = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action,
                        swipe.width / 2f, swipe.height * fraction, 0)
                    try {
                        swipe.dispatchTouchEvent(e)
                        if (action == MotionEvent.ACTION_UP) {
                            assertTrue("Downward gesture should start refresh", swipe.isRefreshing)
                        }
                    } finally {
                        e.recycle()
                    }
                }
                SystemClock.sleep(32)
            }
            motion(MotionEvent.ACTION_DOWN, 0.06f)
            motion(MotionEvent.ACTION_MOVE, 0.16f)
            motion(MotionEvent.ACTION_MOVE, 0.35f)
            motion(MotionEvent.ACTION_MOVE, 0.55f)
            motion(MotionEvent.ACTION_UP, 0.55f)
            waitFor { !it.homeSwipe.isRefreshing }
            scenario.onActivity {
                val b = FragmentHomeBinding.bind(home.requireView())
                b.buttonCloudLayer.performClick()
                assertEquals(home.getString(R.string.fragment_home_text_11), b.textLastUpdated.text)
                assertEquals(View.VISIBLE, b.homeNotice.visibility)
                assertTrue(b.refreshHome.hasOnClickListeners())
                it.supportFragmentManager.beginTransaction().remove(home).commitNow()
            }
        }
    }
}
