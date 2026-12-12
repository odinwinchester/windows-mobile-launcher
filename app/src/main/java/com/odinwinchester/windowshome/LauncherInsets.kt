package com.odinwinchester.windowshome

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Insets
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.WindowInsets

internal data class LauncherInsets(val bars: Insets, val safe: Insets, val gestures: Insets)

@Suppress("DEPRECATION")
internal fun launcherInsets(insets: WindowInsets): LauncherInsets {
    if (Build.VERSION.SDK_INT >= 30) {
        val chrome = WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
        return LauncherInsets(
            insets.getInsets(chrome),
            insets.getInsets(chrome or WindowInsets.Type.ime()),
            insets.getInsets(WindowInsets.Type.systemGestures())
        )
    }
    val bars = Insets.of(insets.stableInsetLeft, insets.stableInsetTop,
        insets.stableInsetRight, insets.stableInsetBottom)
    return LauncherInsets(bars, Insets.max(bars, Insets.of(
        insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
        insets.systemWindowInsetRight, insets.systemWindowInsetBottom
    )), insets.systemGestureInsets)
}

/** Layout and bar colors can be configured before the Views attach. */
@Suppress("DEPRECATION")
internal fun configureLauncherWindow(window: android.view.Window) {
    if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
    else window.decorView.systemUiVisibility = android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
        android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    if (Build.VERSION.SDK_INT < 35) window.statusBarColor = Color.TRANSPARENT
    // On Android 15+, this still controls three-button navigation. Gesture navigation is transparent.
    window.navigationBarColor = Color.TRANSPARENT
    window.isStatusBarContrastEnforced = false
    window.isNavigationBarContrastEnforced = false
    window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
}

internal fun applyDarkSystemIndicators(view: android.view.View) {
    if (Build.VERSION.SDK_INT >= 30 && view.isAttachedToWindow) {
        val controller = view.windowInsetsController ?: return
        val darkIconFlags = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        controller.setSystemBarsAppearance(darkIconFlags, darkIconFlags)
    } else if (Build.VERSION.SDK_INT >= 23) {
        var flags = view.systemUiVisibility or android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        if (Build.VERSION.SDK_INT >= 26) flags = flags or android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        view.systemUiVisibility = flags
    }
}

internal fun applyLightSystemIndicators(view: android.view.View) {
    if (Build.VERSION.SDK_INT < 30 || !view.isAttachedToWindow) return
    val controller = view.windowInsetsController ?: return
    val darkIconFlags = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
        android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
    if (controller.systemBarsAppearance and darkIconFlags != 0)
        controller.setSystemBarsAppearance(0, darkIconFlags)
}

/** Tint the wallpaper only around system indicators, with a fade toward launcher content. */
internal class EdgeWallpaperContrast(private val fade: Int) : Drawable() {
    private var insets = Insets.NONE
    private val top = edge(GradientDrawable.Orientation.TOP_BOTTOM)
    private val bottom = edge(GradientDrawable.Orientation.BOTTOM_TOP)
    private val left = edge(GradientDrawable.Orientation.LEFT_RIGHT)
    private val right = edge(GradientDrawable.Orientation.RIGHT_LEFT)

    private fun edge(orientation: GradientDrawable.Orientation) =
        GradientDrawable(orientation, intArrayOf(0xbb000000.toInt(), 0x99000000.toInt(), Color.TRANSPARENT))

    fun updateInsets(value: Insets) {
        if (insets == value) return
        insets = value
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (insets.top > 0) {
            top.setBounds(b.left, b.top, b.right, minOf(b.bottom, b.top + insets.top * 2 + fade))
            top.draw(canvas)
        }
        if (insets.bottom > 0) {
            bottom.setBounds(b.left, maxOf(b.top, b.bottom - insets.bottom * 2 - fade), b.right, b.bottom)
            bottom.draw(canvas)
        }
        if (insets.left > 0) {
            left.setBounds(b.left, b.top, minOf(b.right, b.left + insets.left * 2 + fade), b.bottom)
            left.draw(canvas)
        }
        if (insets.right > 0) {
            right.setBounds(maxOf(b.left, b.right - insets.right * 2 - fade), b.top, b.right, b.bottom)
            right.draw(canvas)
        }
    }

    override fun setAlpha(alpha: Int) {
        top.alpha = alpha
        bottom.alpha = alpha
        left.alpha = alpha
        right.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Opacity is inferred by the drawing framework")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
