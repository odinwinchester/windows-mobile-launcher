package com.odinwinchester.windowshome

import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout

internal fun widgetId(key: String?): Int? =
    key?.takeIf { it.startsWith("widget:") }?.substringAfter(':')?.toIntOrNull()?.takeIf { it > 0 }

/** Enforces one visible Android widget per providing application package. */
internal object WidgetProviderIdentity {
    fun hasProvider(
        tiles: List<Tile>,
        packageName: String,
        packageForWidgetId: (Int) -> String?
    ): Boolean {
        if (packageName.isBlank()) return false
        return tiles.asSequence().mapNotNull { widgetId(it.app) }
            .any { packageForWidgetId(it) == packageName }
    }
}

/** Enforces the one-to-one relationship between a tile and an Android AppWidgetHost ID. */
internal object WidgetIdentity {
    fun hasUniqueInstances(tiles: List<Tile>): Boolean {
        val ids = tiles.mapNotNull { widgetId(it.app) }
        return ids.size == ids.toSet().size
    }

    /** Keep the first occurrence; never release an ID still referenced by its surviving tile. */
    fun uniqueInstances(tiles: List<Tile>): List<Tile> {
        val seen = mutableSetOf<Int>()
        return tiles.filter { tile ->
            val id = widgetId(tile.app)
            id == null || seen.add(id)
        }
    }
}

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
internal class WidgetTouchFrame(context: Context, private val edit: () -> Unit) : FrameLayout(context) {
    private var downTime = 0L
    private var x = 0f
    private var y = 0f
    private var tracking = false
    private var longPressTriggered = false

    private val hold = Runnable {
        if (!tracking || longPressTriggered) return@Runnable
        longPressTriggered = true
        val now = android.os.SystemClock.uptimeMillis()
        val cancel = MotionEvent.obtain(downTime, now, MotionEvent.ACTION_CANCEL, x, y, 0)
        super.dispatchTouchEvent(cancel)
        cancel.recycle()
        isPressed = false
        edit()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (longPressTriggered) {
            if (event.actionMasked == MotionEvent.ACTION_UP ||
                event.actionMasked == MotionEvent.ACTION_CANCEL) {
                longPressTriggered = false
                tracking = false
            }
            return true
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downTime = event.downTime
                x = event.x
                y = event.y
                tracking = true
                postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> if (kotlin.math.hypot(event.x - x, event.y - y) >
                ViewConfiguration.get(context).scaledTouchSlop) removeCallbacks(hold)
            MotionEvent.ACTION_POINTER_DOWN -> {
                removeCallbacks(hold)
                tracking = false
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(hold)
                tracking = false
            }
        }
        val handled = super.dispatchTouchEvent(event)
        // A non-interactive widget must still keep receiving this gesture.
        return handled || event.actionMasked == MotionEvent.ACTION_DOWN
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(hold)
        tracking = false
        longPressTriggered = false
        super.onDetachedFromWindow()
    }
}
