package com.odinwinchester.windowshome

import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout

internal fun widgetId(key: String?): Int? =
    key?.takeIf { it.startsWith("widget:") }?.substringAfter(':')?.toIntOrNull()?.takeIf { it > 0 }

internal fun availableWidgetSize(minWidth: Int, minHeight: Int, cellPixels: Int, gapPixels: Int): Size? =
    listOf(Size.WIDE, Size.MEDIUM, Size.LARGE, Size.SMALL).firstOrNull {
        it.width * cellPixels - gapPixels >= minWidth && it.height * cellPixels - gapPixels >= minHeight
    }

/** Keep RemoteViews touch handling in normal use and reserve long press for host editing. */
internal class WidgetTouchFrame(context: Context, edit: () -> Unit) : FrameLayout(context) {
    private var x = 0f
    private var y = 0f
    private val hold = Runnable {
        val now = android.os.SystemClock.uptimeMillis()
        val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, x, y, 0)
        super.dispatchTouchEvent(cancel)
        cancel.recycle()
        edit()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                x = event.x
                y = event.y
                postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> if (kotlin.math.hypot(event.x - x, event.y - y) >
                ViewConfiguration.get(context).scaledTouchSlop) removeCallbacks(hold)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> removeCallbacks(hold)
        }
        val handled = super.dispatchTouchEvent(event)
        // A non-interactive widget must still keep receiving this gesture.
        return handled || event.actionMasked == MotionEvent.ACTION_DOWN
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(hold)
        super.onDetachedFromWindow()
    }
}
