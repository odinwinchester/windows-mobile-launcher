package com.odinwinchester.windowshome

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Process
import kotlin.math.roundToInt

enum class AppIconStyle(val label: String) {
    METRO("Estilo Lumia"),
    MINIMAL("Minimalista monocromático"),
    ANDROID("Estilo Android"),
    CUSTOM("Personalizado");

    companion object {
        val default = METRO
    }
}

internal fun tileAppIconScale(style: AppIconStyle): Float =
    if (style == AppIconStyle.MINIMAL) 0.64f else 0.45f

enum class MetroSymbol(val glyph: String, val label: String) {
    PHONE("\uE13A", "Telefone"), MESSAGES("\uE15F", "Mensagens"), PEOPLE("\uE125", "Pessoas"), CALENDAR("\uE163", "Calendário"),
    CAMERA("\uE114", "Câmera"), PHOTOS("\uE158", "Fotos"), MUSIC("\uE142", "Música"), VIDEO("\uE116", "Vídeo"),
    SETTINGS("\uE115", "Configurações"), BROWSER("\uE12B", "Navegador"), FILES("\uE188", "Arquivos"), MAIL("\uE119", "E-mail"),
    CLOCK("\uE121", "Relógio"), CALCULATOR("\uE1D0", "Calculadora"), MAPS("\uE1C4", "Mapas"), STORE("\uE14D", "Loja")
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
        if (style in setOf(AppIconStyle.METRO, AppIconStyle.MINIMAL) && isCurrentProfile)
            packages[packageName] else null
}

internal data class IconChoice(val original: Boolean, val symbol: MetroSymbol?)

internal fun iconChoice(style: AppIconStyle, override: String?, automatic: MetroSymbol?): IconChoice =
    when (style) {
        AppIconStyle.ANDROID -> IconChoice(true, null)
        AppIconStyle.METRO -> IconChoice(automatic == null, automatic)
        AppIconStyle.MINIMAL -> IconChoice(false, automatic)
        AppIconStyle.CUSTOM -> if (override == AppIconStyle.ANDROID.name) IconChoice(true, null)
            else {
                val selected = MetroSymbol.entries.firstOrNull { it.name == override } ?: automatic
                IconChoice(selected == null, selected)
            }
    }

class AppIconDisplay(private val context: Context) {
    private val font by lazy { runCatching { context.resources.getFont(R.font.winjs_symbols) }.getOrNull() }
    private val iconSize by lazy { (24 * context.resources.displayMetrics.density).roundToInt() }

    fun settingsIcon(): Drawable = symbol(MetroSymbol.SETTINGS)
        ?: SymbolDrawable("⚙", Typeface.DEFAULT, iconSize)

    private fun symbol(symbol: MetroSymbol): Drawable? = font?.let {
        SymbolDrawable(symbol.glyph, it, iconSize).takeIf(SymbolDrawable::hasGlyph)
    }

    private fun profileDrawable(drawable: Drawable, personal: Boolean, user: android.os.UserHandle): Drawable =
        if (personal) drawable else context.packageManager.getUserBadgedIcon(drawable, user)

    /** Returns a separate drawable so tinting never mutates the icon shared by app rows. */
    private fun tintedCopy(source: Drawable): Drawable? = runCatching {
        val copy = source.constantState?.newDrawable(context.resources)?.mutate() ?: run {
            val fallbackSize = (48 * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(1)
            val width = source.intrinsicWidth.takeIf { it > 0 }?.coerceAtMost(512) ?: fallbackSize
            val height = source.intrinsicHeight.takeIf { it > 0 }?.coerceAtMost(512) ?: fallbackSize
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val previousBounds = Rect(source.bounds)
            try {
                source.setBounds(0, 0, width, height)
                source.draw(Canvas(bitmap))
            } finally {
                source.bounds = previousBounds
            }
            BitmapDrawable(context.resources, bitmap)
        }
        copy.setTint(Color.WHITE)
        copy
    }.getOrNull()

    private fun minimalIcon(app: InstalledApp): Drawable {
        val adaptive = app.icon as? AdaptiveIconDrawable
        // Android 13+ lets apps provide a purpose-built monochrome layer.
        val source = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            adaptive?.monochrome
        } else null
        val preferred = source ?: adaptive?.foreground ?: app.icon
        val fallback = preferred ?: runCatching {
            context.packageManager.getActivityIcon(app.component)
        }.getOrNull() ?: context.packageManager.defaultActivityIcon
        // Even apps without a monochrome layer are tinted; never fall back to their colored icon.
        return tintedCopy(fallback) ?: SymbolDrawable("□", Typeface.DEFAULT, iconSize)
    }

    fun icon(app: InstalledApp, style: AppIconStyle, custom: String? = null): Drawable? {
        val personal = app.user == Process.myUserHandle()
        if (style == AppIconStyle.MINIMAL) {
            return profileDrawable(minimalIcon(app), personal, app.user)
        }

        val automatic = MetroSymbols.symbolFor(app.component.packageName, AppIconStyle.METRO, personal)
        val choice = iconChoice(style, custom, automatic)
        val mapped = choice.symbol?.let(::symbol)
        if (mapped != null) return profileDrawable(mapped, personal, app.user)
        app.icon?.let { return IndependentIconBounds(it) }
        val fallback = if (personal) runCatching {
            context.packageManager.getActivityIcon(app.component)
        }.getOrNull() else null
        val original = fallback ?: context.packageManager.defaultActivityIcon
        return IndependentIconBounds(if (personal) original
            else context.packageManager.getUserBadgedIcon(original, app.user))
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

    override fun getIntrinsicWidth() = original.intrinsicWidth
    override fun getIntrinsicHeight() = original.intrinsicHeight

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
