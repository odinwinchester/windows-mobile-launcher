package com.odinwinchester.windowshome

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.view.View
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object RenderPolicy {
    fun shouldAnimate(visible: Boolean, editing: Boolean, available: Boolean, enabled: Boolean) =
        visible && !editing && available && enabled
}

data class TileFrame(val index: Int, val progress: Float)

object TileMotion {
    fun frame(elapsed: Long, period: Long, duration: Long): TileFrame {
        val time = elapsed.coerceAtLeast(0)
        val step = (time / period).toInt()
        if (step == 0) return TileFrame(0, 1f)
        val linear = (time % period / duration.toFloat()).coerceIn(0f, 1f)
        return TileFrame(step, linear * linear * (3f - 2f * linear))
    }
}

class TileCoordinator(private val update: () -> Unit) {
    private val handler = Handler(Looper.getMainLooper())
    private val visible = linkedSetOf<TileFace>()
    private var active = false
    private var previousMinute = -1L
    private val clock = object : Runnable {
        override fun run() {
            if (!active) return
            val now = System.currentTimeMillis()
            if (now / 60_000 != previousMinute) {
                previousMinute = now / 60_000
                update()
            }
            var wait = TileTime.untilNextMinute(now)
            val uptime = SystemClock.uptimeMillis()
            for (view in visible) wait = min(wait, view.tick(uptime))
            handler.removeCallbacks(this)
            handler.postDelayed(this, wait.coerceAtLeast(16))
        }
    }

    fun setActive(value: Boolean) {
        if (value == active) return
        active = value
        previousMinute = -1
        if (!active) visible.forEach { it.visibility(false) }
        wake()
    }

    fun setVisible(views: Set<TileFace>) {
        if (visible == views) return
        (visible - views).forEach { it.visibility(false) }
        visible.clear()
        visible.addAll(views)
        wake()
    }

    fun redraw() {
        visible.forEach(View::invalidate)
        wake()
    }

    private fun wake() {
        handler.removeCallbacks(clock)
        if (active) handler.post(clock)
    }
}

// Tiles are constructed by the grid with their model and providers.
@SuppressLint("ViewConstructor")
class TileFace(
    context: Context,
    val tile: Tile,
    private val data: TileData,
    private val weather: Weather,
    private val photos: () -> List<Uri>,
    private val icon: Drawable?,
    private val appPackage: String?,
    private val appProfile: Long?,
    private val editing: Boolean,
    initialElapsed: Long
) : View(context) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bounds = RectF()
    private val circle = Path()
    private val photoBounds = RectF()
    private val portraitBounds = RectF()
    private val tileTypeface = Typeface.create("sans-serif", Typeface.NORMAL)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private var frame = TileFrame(0, 1f)
    private var timeText = ""
    private var timeMinute = Long.MIN_VALUE
    private var timeZone = ""
    private var timeStyle = false
    private var elapsed = initialElapsed
    private var since = -1L
    private var board: PortraitBoard? = null
    private var previousPortraits = emptyList<Uri>()
    private val density = resources.displayMetrics.density

    init {
        isFocusable = true
        contentDescription = tile.title
    }

    fun motionTime(): Long = elapsed + if (since >= 0) SystemClock.uptimeMillis() - since else 0L

    fun visibility(visible: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (visible && since < 0) since = now
        if (!visible && since >= 0) {
            elapsed += now - since
            since = -1
        }
    }

    fun tick(now: Long): Long {
        val available = when (tile.kind) {
            Kind.PEOPLE -> data.portraits.size > 1
            Kind.PHOTOS -> photos().size > 1
            else -> false
        }
        if (!RenderPolicy.shouldAnimate(true, editing, available, ValueAnimator.areAnimatorsEnabled())) {
            visibility(false)
            if (frame != TileFrame(0, 1f)) {
                frame = TileFrame(0, 1f)
                invalidate()
            }
            return 60_000
        }
        visibility(true)
        val period = if (tile.kind == Kind.PEOPLE) 8000L else 8500L
        val duration = if (tile.kind == Kind.PEOPLE) 1000L else 2000L
        val time = elapsed + now - since
        val next = TileMotion.frame(time, period, duration)
        if (next != frame) {
            frame = next
            if (next.progress < 1f) postInvalidateOnAnimation() else invalidate()
        }
        return if (next.progress < 1f) 16 else period - time % period
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        bounds.set(0f, 0f, w, h)
        canvas.save()
        canvas.clipRect(bounds)
        ink.color = tile.color ?: when (tile.kind) {
            Kind.PEOPLE -> 0xff205c57.toInt()
            Kind.PHOTOS -> 0xff41496f.toInt()
            Kind.WEATHER -> 0xff265272.toInt()
            Kind.CLOCK -> 0xff48405e.toInt()
            Kind.CALENDAR -> 0xff68424d.toInt()
            else -> 0xff313c48.toInt()
        }
        canvas.drawRect(bounds, ink)
        val locked = keyguard?.isDeviceLocked == true
        tile.image?.takeUnless { locked }?.let { data.image(Uri.parse(it), w.roundToInt()) }?.let {
            photo(canvas, it, bounds, 1f, 150)
        }
        val padding = 10f * density
        val labelBackground = (tile.kind == Kind.PHOTOS || tile.kind == Kind.PEOPLE) || tile.image != null
        when (tile.kind) {
            Kind.PHOTOS -> if (!locked) drawGallery(canvas) else small(canvas, "Conteúdo protegido", padding, h * .62f)
            Kind.PEOPLE -> if (!locked) drawPeople(canvas) else small(canvas, "Conteúdo protegido", padding, h * .62f)
            Kind.CLOCK -> {
                val time = clockLabel()
                text(canvas, time, padding, h * .56f, min(w / 3.15f, 42f * density))
            }
            Kind.CALENDAR -> {
                val now = ZonedDateTime.now()
                text(canvas, now.dayOfMonth.toString(), padding, h * .43f, min(w * .30f, 35f * density))
                if (tile.size != Size.SMALL) {
                    small(canvas, TileTime.date(now), padding, h * .56f)
                    val next = data.appointments.firstOrNull()
                    if (!locked && next != null) {
                        small(canvas, next.title, padding, h * .70f)
                        if (tile.size.width > 2) small(canvas, next.timeLabel(), padding, h * .82f)
                    } else small(canvas, if (locked) "Agenda protegida" else TilePresentation.emptyMessage(
                        Kind.CALENDAR, data.allowed(android.Manifest.permission.READ_CALENDAR)), padding, h * .75f)
                }
            }
            Kind.NOTIFICATIONS -> {
                val active = NoticeFeed.items
                text(canvas, active.size.toString(), padding, h * .47f, min(w * .28f, 38f * density))
                if (tile.size != Size.SMALL) small(canvas,
                    if (!locked) active.firstNotNullOfOrNull(Notice::summary)
                        ?: TilePresentation.emptyMessage(Kind.NOTIFICATIONS, NoticeFeed.connected).takeIf { active.isEmpty() }
                        ?: "Ativas"
                    else "Conteúdo protegido", padding, h * .70f)
            }
            Kind.WEATHER -> {
                val state = weather.value
                if (state == null) {
                    small(canvas, when {
                        weather.place == null -> "Definir localidade"
                        weather.failed -> "Sem conexão"
                        else -> "Consultando…"
                    }, padding, h * .64f)
                } else {
                    text(canvas, "${state.temperature}°", padding, h * .44f, min(w * .27f, 34f * density))
                    val stale = WeatherRules.isStale(state, System.currentTimeMillis()) || weather.failed
                    if (tile.size != Size.SMALL) {
                        weatherGlyph(canvas, state.code, w - padding * 2.5f, h * .34f, padding)
                        small(canvas, WeatherRules.description(state.code), padding, h * .58f)
                        small(canvas, "${state.low}° / ${state.high}°" + if (stale) " · em cache" else "", padding, h * .72f)
                        weather.place?.label?.let { small(canvas, it, padding, h * .83f) }
                    } else if (stale) small(canvas, "Em cache", padding, h * .66f)
                }
            }
            Kind.APP -> {
                val size = min(w, h).times(.37f).roundToInt()
                icon?.apply {
                    val left = (w - size).roundToInt() / 2
                    val top = (h * .45f - size / 2).roundToInt()
                    setBounds(left, top, left + size, top + size)
                    draw(canvas)
                } ?: text(canvas, tile.title.take(1), padding, h * .55f, 28f * density)
                val count = NoticeFeed.items.count { it.packageName == appPackage && it.profile == appProfile }
                if (!locked && count > 0) {
                    val center = w - padding * 1.45f
                    ink.color = 0xffe1ad77.toInt()
                    canvas.drawCircle(center, padding * 1.45f, padding, ink)
                    val badge = if (count > 99) "99+" else count.toString()
                    ink.color = Color.BLACK
                    ink.textSize = 10 * density
                    ink.textAlign = Paint.Align.CENTER
                    canvas.drawText(badge, center, padding * 1.8f, ink)
                    ink.textAlign = Paint.Align.LEFT
                }
            }
            Kind.FOLDER -> {
                val marks = tile.children.take(4)
                marks.forEachIndexed { index, child ->
                    val x = padding + (index % 2) * (w * .36f)
                    val y = padding + (index / 2) * (h * .30f)
                    ink.color = 0xff506573.toInt()
                    canvas.drawRoundRect(x, y, x + w * .26f, y + h * .22f, 4f * density, 4f * density, ink)
                    text(canvas, child.label.take(1), x + padding * .35f, y + h * .16f, 13f * density)
                }
            }
        }
        if (labelBackground) {
            ink.color = 0xb0161a20.toInt()
            canvas.drawRect(0f, h - 25f * density, w, h, ink)
        }
        small(canvas, tile.title, padding, h - 8f * density)
        if (editing) {
            ink.style = Paint.Style.STROKE
            ink.strokeWidth = 2f * density
            ink.color = 0xff75e1cb.toInt()
            canvas.drawRect(1f, 1f, w - 1, h - 1, ink)
            ink.style = Paint.Style.FILL
        }
        canvas.restore()
    }

    private fun clockLabel(): String {
        val now = System.currentTimeMillis()
        val minute = now / 60_000
        val zone = java.time.ZoneId.systemDefault().id
        val style = android.text.format.DateFormat.is24HourFormat(context)
        if (minute != timeMinute || zone != timeZone || style != timeStyle) {
            timeMinute = minute
            timeZone = zone
            timeStyle = style
            timeText = android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(now))
        }
        return timeText
    }

    private fun small(canvas: Canvas, value: String, x: Float, base: Float) =
        text(canvas, value, x, base, 12 * density)

    private fun text(canvas: Canvas, value: String, x: Float, base: Float, size: Float) {
        ink.color = Color.WHITE
        ink.textSize = size
        ink.typeface = tileTypeface
        val available = (width - x - 5 * density).coerceAtLeast(0f)
        val index = ink.breakText(value, true, available, null)
        val shown = if (index >= value.length) value
            else value.take((ink.breakText(value, true, (available - ink.measureText("…")).coerceAtLeast(0f), null)))
                .trimEnd() + "…"
        canvas.drawText(shown, x, base, ink)
    }

    private fun drawGallery(canvas: Canvas) {
        val photos = photos()
        if (photos.isEmpty()) {
            small(canvas, "Escolher fotos", 8 * density, height * .60f)
            return
        }
        val index = frame.index % photos.size
        val current = data.image(photos[index], max(width, height))
        val previous = photos[(index + photos.size - 1) % photos.size]
        if (frame.progress < 1f || current == null) {
            data.image(previous, max(width, height))?.let { photo(canvas, it, bounds, 1f + frame.progress * .10f, 255) }
        }
        if (current != null) photo(canvas, current, bounds, 1.10f - .10f * frame.progress,
            (frame.progress * 255).roundToInt())
        else if (data.image(previous, max(width, height)) == null)
            small(canvas, "Imagem indisponível", 8 * density, height * .60f)
    }

    private fun drawPeople(canvas: Canvas) {
        val portraits = data.portraits
        if (portraits.isEmpty()) {
            small(canvas, TilePresentation.emptyMessage(Kind.PEOPLE,
                data.allowed(android.Manifest.permission.READ_CONTACTS)), 8 * density, height * .60f)
            return
        }
        val cols = if (tile.size == Size.SMALL) 2 else tile.size.width + 1
        val rows = if (tile.size == Size.SMALL) 2 else tile.size.height + 1
        val cellW = width.toFloat() / cols
        val cellH = (height - 12 * density).coerceAtLeast(1f) / rows
        val radius = min(cellW, cellH) * .43f
        if (previousPortraits != portraits || board == null) {
            previousPortraits = portraits
            board = PortraitBoard(cols, rows, portraits.size, frame.index)
        }
        val mosaic = board ?: return
        mosaic.advance(frame.index)
        for (slot in mosaic.slots(frame.progress)) {
            val x = (slot.column + .5f) * cellW
            val y = (slot.row + .5f) * cellH
            if (x + radius < 0 || x - radius > width || y + radius < 0 || y - radius > height) continue
            val index = slot.portrait
            portraitBounds.set(x - radius, y - radius, x + radius, y + radius)
            val bitmap = data.image(portraits[index], (radius * 2).roundToInt(), person = true)
            ink.color = 0xff43827b.toInt()
            canvas.drawCircle(x, y, radius, ink)
            if (bitmap != null) {
                canvas.save()
                circle.reset()
                circle.addCircle(x, y, radius, Path.Direction.CW)
                canvas.clipPath(circle)
                photo(canvas, bitmap, portraitBounds, 1f, 255)
                canvas.restore()
            }
        }
    }

    private fun weatherGlyph(canvas: Canvas, code: Int, x: Float, y: Float, radius: Float) {
        ink.color = if (code == 0) 0xffffcf88.toInt() else 0xffd6edf6.toInt()
        canvas.drawCircle(x, y, radius, ink)
        if (code != 0) {
            canvas.drawCircle(x - radius, y + radius / 3, radius * .72f, ink)
            canvas.drawRoundRect(x - radius * 1.6f, y, x + radius, y + radius, radius, radius, ink)
        }
    }

    private fun photo(canvas: Canvas, image: Bitmap, rect: RectF, zoom: Float, alpha: Int) {
        val scale = max(rect.width() / image.width, rect.height() / image.height) * zoom
        val x = image.width * scale / 2
        val y = image.height * scale / 2
        photoBounds.set(rect.centerX() - x, rect.centerY() - y, rect.centerX() + x, rect.centerY() + y)
        ink.alpha = alpha
        canvas.save()
        canvas.clipRect(rect)
        canvas.drawBitmap(image, null, photoBounds, ink)
        canvas.restore()
        ink.alpha = 255
    }
}
