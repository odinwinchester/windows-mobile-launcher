package com.odinwinchester.windowshome

import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout

internal fun widgetId(key: String?): Int? =
    key?.takeIf { it.startsWith("widget:") }?.substringAfter(':')?.toIntOrNull()?.takeIf { it > 0 }

internal const val WIDGET_RESIZE_HORIZONTAL = 1
internal const val WIDGET_RESIZE_VERTICAL = 2

internal fun availableWidgetSizes(
    minWidth: Int,
    minHeight: Int,
    minResizeWidth: Int,
    minResizeHeight: Int,
    resizeMode: Int,
    cellPixels: Int,
    gapPixels: Int,
    currentSize: Size? = null
): List<Size> {
    val horizontalResizable = resizeMode and WIDGET_RESIZE_HORIZONTAL != 0
    val verticalResizable = resizeMode and WIDGET_RESIZE_VERTICAL != 0
    val requiredWidth = if (currentSize != null && horizontalResizable)
        minResizeWidth.takeIf { it > 0 } ?: minWidth else minWidth
    val requiredHeight = if (currentSize != null && verticalResizable)
        minResizeHeight.takeIf { it > 0 } ?: minHeight else minHeight

    return Size.entries.filter { size ->
        size.width * cellPixels - gapPixels >= requiredWidth &&
            size.height * cellPixels - gapPixels >= requiredHeight &&
            (currentSize == null || horizontalResizable || size.width == currentSize.width) &&
            (currentSize == null || verticalResizable || size.height == currentSize.height)
    }.sortedWith(compareBy<Size>({ it.width * it.height }, { it.height }, { it.width }))
}

internal fun nearestWidgetSize(width: Float, height: Float, sizes: List<Size>): Size? =
    sizes.minByOrNull {
        val dx = it.width - width
        val dy = it.height - height
        dx * dx + dy * dy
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
