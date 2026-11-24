package com.odinwinchester.windowshome

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Process
import kotlin.math.roundToInt

enum class AppIconStyle {
    METRO, ANDROID;

    companion object {
        val default = ANDROID
    }
}

enum class MetroSymbol(val glyph: String) {
    PHONE("\uE13A"), MESSAGES("\uE15F"), PEOPLE("\uE125"), CALENDAR("\uE163"),
    CAMERA("\uE114"), PHOTOS("\uE158"), MUSIC("\uE142"), VIDEO("\uE116"),
    SETTINGS("\uE115"), BROWSER("\uE12B"), FILES("\uE188"), MAIL("\uE119"),
    CLOCK("\uE121"), CALCULATOR("\uE1D0"), MAPS("\uE1C4"), STORE("\uE14D")
}

object MetroSymbols {
    private val packages = mapOf(
        "com.google.android.dialer" to MetroSymbol.PHONE,
        "com.android.dialer" to MetroSymbol.PHONE,
        "com.google.android.apps.messaging" to MetroSymbol.MESSAGES,
        "com.android.mms" to MetroSymbol.MESSAGES,
        "com.google.android.contacts" to MetroSymbol.PEOPLE,
        "com.android.contacts" to MetroSymbol.PEOPLE,
        "com.google.android.calendar" to MetroSymbol.CALENDAR,
        "com.android.calendar" to MetroSymbol.CALENDAR,
        "com.google.android.GoogleCamera" to MetroSymbol.CAMERA,
        "com.android.camera" to MetroSymbol.CAMERA,
        "com.android.camera2" to MetroSymbol.CAMERA,
        "com.google.android.apps.photos" to MetroSymbol.PHOTOS,
        "com.miui.gallery" to MetroSymbol.PHOTOS,
        "com.google.android.apps.youtube.music" to MetroSymbol.MUSIC,
        "com.miui.player" to MetroSymbol.MUSIC,
        "com.miui.videoplayer" to MetroSymbol.VIDEO,
        "org.videolan.vlc" to MetroSymbol.VIDEO,
        "com.android.settings" to MetroSymbol.SETTINGS,
        "com.android.chrome" to MetroSymbol.BROWSER,
        "org.mozilla.firefox" to MetroSymbol.BROWSER,
        "com.microsoft.emmx" to MetroSymbol.BROWSER,
        "com.google.android.apps.nbu.files" to MetroSymbol.FILES,
        "com.mi.android.globalFileexplorer" to MetroSymbol.FILES,
        "com.android.fileexplorer" to MetroSymbol.FILES,
        "com.google.android.gm" to MetroSymbol.MAIL,
        "com.microsoft.office.outlook" to MetroSymbol.MAIL,
        "com.google.android.deskclock" to MetroSymbol.CLOCK,
        "com.android.deskclock" to MetroSymbol.CLOCK,
        "com.google.android.calculator" to MetroSymbol.CALCULATOR,
        "com.miui.calculator" to MetroSymbol.CALCULATOR,
        "com.google.android.apps.maps" to MetroSymbol.MAPS,
        "com.android.vending" to MetroSymbol.STORE
    )

    fun symbolFor(
        packageName: String,
        style: AppIconStyle = AppIconStyle.default,
        isCurrentProfile: Boolean
    ): MetroSymbol? =
        if (style == AppIconStyle.METRO && isCurrentProfile) packages[packageName] else null
}

class AppIconDisplay(private val context: Context, private val style: AppIconStyle = AppIconStyle.default) {
    private val font by lazy { runCatching { context.resources.getFont(R.font.winjs_symbols) }.getOrNull() }

    fun settingsIcon(): Drawable = symbol(MetroSymbol.SETTINGS)
        ?: SymbolDrawable("⚙", Typeface.DEFAULT, 24)

    private fun symbol(symbol: MetroSymbol): Drawable? = font?.let {
        SymbolDrawable(symbol.glyph, it, (24 * context.resources.displayMetrics.density).roundToInt())
            .takeIf(SymbolDrawable::hasGlyph)
    }

    fun icon(app: InstalledApp, independentBounds: Boolean = false): Drawable? {
        val symbol = MetroSymbols.symbolFor(app.component.packageName, style, app.user == Process.myUserHandle())
        if (symbol != null) symbol(symbol)?.let { return it }
        val original = app.icon ?: return null
        if (!independentBounds) return original
        return original.constantState?.newDrawable(context.resources)?.mutate()
            ?: IndependentIconBounds(original)
    }
}

/** Some profile-badged drawables cannot be cloned. Keep their A–Z bounds intact. */
private class IndependentIconBounds(private val original: Drawable) : Drawable() {
    private val previousBounds = Rect()

    override fun draw(canvas: Canvas) {
        original.copyBounds(previousBounds)
        try {
            original.bounds = bounds
            original.draw(canvas)
        } finally {
            original.bounds = previousBounds
        }
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Opacity is inferred by the drawing framework")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

private class SymbolDrawable(private val glyph: String, font: Typeface, private val iconSize: Int) : Drawable() {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = font
        color = Color.WHITE
        textSize = 100f
    }
    private val glyphBounds = Rect().apply { ink.getTextBounds(glyph, 0, glyph.length, this) }
    val hasGlyph = !glyphBounds.isEmpty && ink.hasGlyph(glyph)

    override fun draw(canvas: Canvas) {
        if (!hasGlyph || bounds.isEmpty) return
        val scale = minOf(bounds.width().toFloat() / glyphBounds.width(),
            bounds.height().toFloat() / glyphBounds.height()) * 0.82f
        val saved = canvas.save()
        canvas.translate(bounds.exactCenterX(), bounds.exactCenterY())
        canvas.scale(scale, scale)
        canvas.drawText(glyph, -glyphBounds.exactCenterX(), -glyphBounds.exactCenterY(), ink)
        canvas.restoreToCount(saved)
    }

    override fun getIntrinsicWidth() = iconSize
    override fun getIntrinsicHeight() = iconSize
    override fun setAlpha(alpha: Int) {
        ink.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        ink.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Opacity is inferred by the drawing framework")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
