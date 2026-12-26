package com.example.floodwatch.ui

import android.app.Dialog
import android.graphics.Color
import android.view.*
import android.widget.*
import com.example.floodwatch.R

internal object ReportPhoto {
    fun open(source: View, url: String? = null) {
        val context = source.context
        val dialog = Dialog(context, android.R.style.Theme_Material_NoActionBar)
        val photo = ImageView(context).apply {
            contentDescription = context.getString(R.string.flood_report_photo)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }

        val scale = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val factor = (photo.scaleX * detector.scaleFactor).coerceIn(1f, 5f)
                photo.scaleX = factor
                photo.scaleY = factor
                pan(photo, 0f, 0f)
                return true
            }
        })
        val close = Button(context).apply {
            setText(android.R.string.ok)
            setOnClickListener { dialog.dismiss() }
        }
        val frame = object : FrameLayout(context) {
            private var doubleTap = false
            private val gesture = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent) = true
                override fun onDoubleTap(e: MotionEvent): Boolean {
                    doubleTap = true
                    return true
                }
                override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                    if (!scale.isInProgress) pan(photo, dx, dy)
                    return true
                }
            })

            override fun performClick(): Boolean {
                super.performClick()
                photo.scaleX = if (photo.scaleX > 1f) 1f else 2f
                photo.scaleY = photo.scaleX
                pan(photo, 0f, 0f)
                return true
            }

            override fun onInterceptTouchEvent(event: MotionEvent): Boolean =
                event.actionMasked == MotionEvent.ACTION_DOWN &&
                    event.y >= paddingTop && event.y < height - paddingBottom &&
                    !(event.x in close.left.toFloat()..close.right.toFloat() && event.y <= close.bottom)

            override fun onTouchEvent(event: MotionEvent): Boolean {
                scale.onTouchEvent(event)
                gesture.onTouchEvent(event)
                if (doubleTap) {
                    doubleTap = false
                    performClick()
                }
                return true
            }
        }
        photo.setOnClickListener { frame.performClick() }
        frame.setBackgroundColor(Color.BLACK)
        frame.addView(photo, -1, -1)
        frame.addView(TextView(context).apply {
            setText(R.string.res_zoom_hint)
            setTextColor(Color.WHITE)
            setBackgroundColor(0xBB102943.toInt())
            gravity = Gravity.CENTER
            setPadding(16, 24, 16, 36)
        }, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        frame.addView(close, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END))
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(frame) { view, insets ->
            val bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        dialog.setContentView(frame)
        dialog.show()
        dialog.window?.setLayout(-1, -1)
        // Give the dialog its own drawable bounds without decoding the thumbnail again.
        val preview = (source as? ImageView)?.drawable?.constantState?.newDrawable(context.resources)
        if (url == null) photo.setImageDrawable(preview)
        else ResidentImage.load(photo, url) {
            override(2048, 2048).fitCenter().placeholder(preview)
                .error(android.R.drawable.ic_dialog_alert)
        }
        dialog.setOnDismissListener { ResidentImage.clear(photo) }
    }

    private fun pan(photo: View, dx: Float, dy: Float) {
        val x = photo.width * (photo.scaleX - 1) / 2
        val y = photo.height * (photo.scaleY - 1) / 2
        photo.translationX = (photo.translationX - dx).coerceIn(-x, x)
        photo.translationY = (photo.translationY - dy).coerceIn(-y, y)
    }
}
