package com.odinwinchester.windowshome

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Matrix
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

    fun shouldKeepDeferredSharedPhotoWaiter(visible: Boolean, budgetBlocked: Boolean) =
        visible || budgetBlocked
}

data class TileFrame(val index: Int, val progress: Float)

private val StillFrame = TileFrame(0, 1f)
private val historicalKinds = setOf(Kind.APP, Kind.NOTIFICATIONS, Kind.WEATHER, Kind.CALENDAR)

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
    private var motionSuspended = false
    private val animating = linkedSetOf<TileFace>()
    private val nextAnimating = linkedSetOf<TileFace>()
    private val waiting = linkedSetOf<TileFace>()
    private val budget = TileAnimationBudget()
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
            budget.reset()
            nextAnimating.clear()
            fun advance(view: TileFace) {
                var deferred = false
                val delay = view.tick(uptime) {
                    val admitted = budget.admit()
                    if (admitted) nextAnimating.add(view) else deferred = true
                    admitted
                }
                if (deferred) waiting.add(view) else waiting.remove(view)
                wait = min(wait, delay)
            }
            if (!motionSuspended) {
                for (view in animating) advance(view)
                // Preserve FIFO for tiles already due before considering new requests.
                val previouslyWaiting = waiting.toList()
                for (view in previouslyWaiting) advance(view)
                for (view in visible) if (view !in animating && view !in previouslyWaiting) advance(view)
            }
            animating.clear()
            animating.addAll(nextAnimating)
            handler.removeCallbacks(this)
            handler.postDelayed(this, wait.coerceAtLeast(16))
        }
    }

    fun setActive(value: Boolean) {
        if (value == active) return
        active = value
        previousMinute = -1
        if (!active) pauseFaces()
        wake()
    }

    fun setVisible(views: Set<TileFace>) {
        if (visible == views) return
        (visible - views).forEach { it.visibility(false) }
        visible.clear()
        visible.addAll(views)
        animating.retainAll(views)
        nextAnimating.retainAll(views)
        // A shared-photo participant denied an animation slot must keep receiving
        // retries even after scrolling offscreen. Otherwise its round barrier can
        // wait forever for a frame that the coordinator no longer ticks.
        waiting.retainAll { view ->
            RenderPolicy.shouldKeepDeferredSharedPhotoWaiter(
                visible = view in views,
                budgetBlocked = view.isSharedPhotoBudgetBlocked()
            )
        }
        wake()
    }

    fun setMotionSuspended(value: Boolean) {
        if (motionSuspended == value) return
        motionSuspended = value
        if (value) pauseFaces()
        wake()
    }

    private fun pauseFaces() {
        visible.forEach { it.visibility(false) }
        animating.clear()
        nextAnimating.clear()
        // Keep blocked shared-photo waiters across lifecycle pauses; they must
        // resume when the coordinator becomes active again, even if offscreen.
        waiting.retainAll { it.isSharedPhotoBudgetBlocked() }
    }

    fun redraw() {
        visible.forEach(View::invalidate)
        wake()
    }

    fun redrawUpdates(scheduleChanged: Boolean) {
        for (face in visible) if (face.tile.app == LIMIAR_UPDATES_KEY) face.invalidate()
        if (scheduleChanged) wake()
    }

    private fun wake() {
        handler.removeCallbacks(clock)
        if (active) handler.post(clock)
    }
}

/** Lives with a tile ID, independently of any one Home view. */
class TileVisualState(tileId: String, elapsed: Long = 0L) {
    val clock = VisibleTileClock(elapsed)
    val periodOffset = Math.floorMod(tileId.hashCode(), 901).toLong()
    val historical = HistoricalPlayback(Math.floorMod(tileId.hashCode(), 1_200).toLong(), periodOffset)
    internal val decorative by lazy { AppDecorationPlayback(tileId) }
    val peoplePeriod = PeopleMotion.period(periodOffset)
    var peopleFrame = StillFrame
    private val peopleSeed = tileId.hashCode()
    private val peopleBoards = mutableMapOf<Int, PortraitBoard>()

    internal fun peopleBoard(cells: Int) =
        peopleBoards.getOrPut(cells) { PortraitBoard(cells, peopleSeed) }
}

// Tiles are constructed by the grid with their model and providers.
@SuppressLint("ViewConstructor")
class TileFace internal constructor(
    context: Context,
    val tile: Tile,
    private val data: TileData,
    private val weather: Weather,
    private val photos: () -> List<Uri>,
    private var icon: Drawable?,
    private val appPackage: String?,
    private val appProfile: Long?,
    private val editing: Boolean,
    private val visualState: TileVisualState,
    private val updatesState: (() -> UpdateState)? = null,
    private val iconStyle: () -> AppIconStyle,
    private val editingNow: () -> Boolean
) : View(context) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bounds = RectF()
    private val circle = Path()
    private val photoBounds = RectF()
    private val portraitBounds = RectF()
    private val tileTypeface = context.resources.getFont(R.font.selawik_regular)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val canDecorate = updatesState == null && tile.kind == Kind.APP && appPackage != null && tile.title.isNotBlank()
    private var presenting = false
    private var frame = TileFrame(0, 1f)
    private var timeText = ""
    private var timeMinute = Long.MIN_VALUE
    private var timeZone = ""
    private var timeStyle = false
    private val motionClock = visualState.clock
    private val density = resources.displayMetrics.density
    private var historicalContent: Any? = null
    private var historicalFrame = HistoricalFrame()
    private var configuredMotionSample: TileMotionSample? = null
    private val flipCamera by lazy { Camera() }
    private val flipMatrix by lazy { Matrix() }
    private var notices: List<Notice>? = null
    private var cachedSummary: String? = null
    private var cachedPeekSummary: String? = null
    private var appointments: List<Appointment>? = null
    private var cachedCycle = emptyList<Appointment>()
    // Keep one last-known photo per period; a daytime image must never be
    // shown as the fallback after the tile switches to its nighttime pool.
    private val lastWeatherBitmaps = mutableMapOf<String, Bitmap>()

    // Null keeps the legacy renderer untouched until the shared-photo controller
    // explicitly supplies a frame for this tile.
    private var sharedPhotoFrame: SharedPhotoTileFrame? = null
    private var sharedPhotoRoundActive = false
    private var sharedPhotoFrameProvider: ((Long) -> SharedPhotoTileFrame?)? = null
    private var sharedPhotoFrameDeferred: ((Long) -> Unit)? = null
    private var sharedPhotoFrameApplied: ((SharedPhotoTileFrame?, Long) -> Unit)? = null
    private var sharedPhotoBudgetBlocked: (() -> Boolean)? = null

    internal fun setSharedPhotoFrameProvider(
        provider: ((Long) -> SharedPhotoTileFrame?)?,
        onDeferred: ((Long) -> Unit)? = null,
        onApplied: ((SharedPhotoTileFrame?, Long) -> Unit)? = null,
        isBudgetBlocked: (() -> Boolean)? = null
    ) {
        sharedPhotoFrameProvider = provider
        sharedPhotoFrameDeferred = onDeferred
        sharedPhotoFrameApplied = onApplied
        sharedPhotoBudgetBlocked = isBudgetBlocked
        if (provider == null) {
            updateSharedPhotoFrame(null)
            sharedPhotoFrameApplied?.invoke(null, SystemClock.uptimeMillis())
        }
    }

    internal fun isSharedPhotoBudgetBlocked(): Boolean =
        sharedPhotoBudgetBlocked?.invoke() == true

    internal fun updateSharedPhotoFrame(frame: SharedPhotoTileFrame?) {
        sharedPhotoRoundActive = frame?.roundActive == true
        if (sharedPhotoFrame == frame) return
        sharedPhotoFrame = frame
        invalidate()
    }


    private fun visibleSummary(): String? {
        if (!NoticeFeed.connected || tile.kind == Kind.APP && appPackage == null) return null
        val current = NoticeFeed.items
        if (current !== notices) {
            notices = current
            cachedSummary = publicTileSummary(current, appPackage, appProfile)
            cachedPeekSummary = if (tile.kind == Kind.NOTIFICATIONS) {
                publicTileSummary(current, appPackage, appProfile, excluding = cachedSummary)
            } else cachedSummary
        }
        return cachedSummary
    }

    private fun peekSummary(): String? {
        visibleSummary() ?: return null
        return cachedPeekSummary
    }

    private fun appointmentCycle(): List<Appointment> {
        val current = data.appointments
        if (current !== appointments) {
            appointments = current
            cachedCycle = cycleAppointments(current, tile.size.width > 2)
        }
        return cachedCycle
    }

    init {
        isFocusable = true
        contentDescription = tile.title
    }

    fun visibility(visible: Boolean, now: Long = SystemClock.uptimeMillis()) {
        motionClock.setVisible(visible, now)
        if (!visible) {
            historicalContent = null
            if (presenting) invalidate()
        }
        presenting = visible
    }

    private fun motionAllowed() =
        RenderPolicy.shouldAnimate(true, editingNow(), keyguard?.isDeviceLocked != true,
            ValueAnimator.areAnimatorsEnabled())

    fun tick(now: Long, admit: () -> Boolean): Long {
        var admitted = false
        val allowTransition = {
            if (admitted) true else admit().also { admitted = it }
        }
        val sharedWait = tickSharedPhoto(now, allowTransition)
        if (sharedPhotoRoundActive) {
            // Freeze regular tile motion until every participant has exited the
            // shared photo. This also keeps hidden transitions out of the budget.
            visibility(false, now)
            return sharedWait
        }
        val contentWait = when {
            tile.kind == Kind.PEOPLE -> tickPeople(now, allowTransition)
            tile.kind != Kind.PHOTOS -> tickHistorical(now, allowTransition)
            else -> {
                val available = photos().size > 1
                if (!motionAllowed() || !available) {
                    visibility(false, now)
                    if (frame != TileFrame(0, 1f)) {
                        frame = TileFrame(0, 1f)
                        invalidate()
                    }
                    60_000L
                } else {
                    visibility(true, now)
                    val period = 8500L + visualState.periodOffset
                    val duration = 2000L
                    val time = motionClock.elapsed(now)
                    val next = TileMotion.frame(time, period, duration)
                    if (next.progress < 1f && !allowTransition()) deferTransition(now)
                    else {
                        if (next != frame) {
                            frame = next
                            if (next.progress < 1f) postInvalidateOnAnimation() else invalidate()
                        }
                        if (next.progress < 1f) 16L else period - time % period
                    }
                }
            }
        }
        return min(sharedWait, contentWait)
    }

    private fun tickSharedPhoto(now: Long, admit: () -> Boolean): Long {
        val provider = sharedPhotoFrameProvider ?: run {
            sharedPhotoRoundActive = false
            return Long.MAX_VALUE
        }
        val next = provider(now)
        if (next == null) {
            updateSharedPhotoFrame(null)
            sharedPhotoFrameApplied?.invoke(null, now)
            return Long.MAX_VALUE
        }
        // Keep the global barrier current even when this tile must wait for
        // an animation slot; do not advance its visual frame until admitted.
        sharedPhotoRoundActive = next.roundActive
        val transitioning = next.phase == SharedPhotoPhase.ENTERING ||
            next.phase == SharedPhotoPhase.EXITING
        if (transitioning && !admit()) {
            // The controller shifts this participant's schedule by the time
            // spent waiting, instead of letting its visual phase expire.
            sharedPhotoFrameDeferred?.invoke(now)
            return 80L
        }
        updateSharedPhotoFrame(next)
        sharedPhotoFrameApplied?.invoke(next, now)
        return if (transitioning) 16L else 250L
    }

    private fun tickPeople(now: Long, admit: () -> Boolean): Long {
        val active = motionAllowed() && width > 0 && height > 0 &&
            (!hasReadyPortraits || !contactsAllowed() || peoplePortraits().size > 1)
        visibility(active, now)
        if (!active) return Long.MAX_VALUE
        val elapsed = motionClock.elapsed(now)
        val period = visualState.peoplePeriod
        val next = TileMotion.frame(elapsed, period, PeopleMotion.duration)
        if (next.progress < 1f && !admit()) return deferTransition(now)
        if (next != visualState.peopleFrame) {
            visualState.peopleFrame = next
            if (next.progress < 1f) postInvalidateOnAnimation() else invalidate()
        }
        return if (next.progress < 1f) 16 else period - elapsed % period
    }

    private fun deferTransition(now: Long): Long {
        // Hold the visual clock at the pending transition until a slot is free.
        motionClock.setVisible(false, now)
        return 80
    }

    private fun tickHistorical(now: Long, admit: () -> Boolean): Long {
        if (tile.kind !in historicalKinds) return Long.MAX_VALUE
        val liveSummary = if (canDecorate) peekSummary() else null
        val automaticMotion = TileMotionPolicy.resolve(tile, canDecorate)
        if (automaticMotion != null) {
            val active = height > 0 && motionAllowed()
            visibility(active, now)
            if (!active) {
                if (configuredMotionSample != null) {
                    configuredMotionSample = null
                    invalidate()
                }
                return Long.MAX_VALUE
            }
            val sample = TileMotionPlayback(tile.id, automaticMotion).sample(motionClock.elapsed(now))
            if (sample.isTransitioning && !admit()) return deferTransition(now)
            if (sample != configuredMotionSample) {
                configuredMotionSample = sample
                if (sample.isTransitioning) postInvalidateOnAnimation() else invalidate()
            }
            // Keep live notification content independent from the moving app face.
            // The renderer draws this summary after restoring the motion transform.
            if (historicalContent != liveSummary) {
                historicalContent = liveSummary
                historicalFrame = if (liveSummary != null) {
                    HistoricalFrame(previous = 1, current = 1)
                } else {
                    HistoricalFrame()
                }
                invalidate()
            }
            return sample.waitMillis
        }
        configuredMotionSample = null
        val canAnimate = height > 0 && motionAllowed()
        val roomForData = height >= 56f * density
        val realContent = if (!canAnimate) null else when (tile.kind) {
            Kind.APP -> if (updatesState != null) updatesState.invoke().availableLabel()
                else if (roomForData) peekSummary() else null
            Kind.NOTIFICATIONS -> if (roomForData) peekSummary() else null
            Kind.WEATHER -> if (roomForData) weather.value else null
            Kind.CALENDAR -> if (roomForData && calendarVisible()) appointmentCycle() else null
            else -> null
        }
        val decorate = canAnimate && canDecorate && realContent == null
        if (decorate) visibility(true, now)
        val decoration = if (canDecorate) visualState.decorative.sample(decorate, motionClock.elapsed(now)) else null
        val content = realContent ?: decoration?.first
        val effect = when (content) {
            is List<*> -> HistoricalEffect.CYCLE
            is String -> HistoricalEffect.PEEK
            else -> HistoricalEffect.FLIP
        }
        val count = if (content is List<*>) content.size else if (content != null) 2 else 0
        val eligible = count >= 2
        visibility(eligible, now)
        val next = decoration?.second ?: visualState.historical.sample(effect, count, motionClock.elapsed(now))
        if (next.isTransitioning && !admit()) {
            if (historicalContent != content || !historicalFrame.isTransitioning) {
                historicalContent = content
                historicalFrame = HistoricalFrame(next.previous, next.previous)
                invalidate()
            }
            return deferTransition(now)
        }
        val contentChanged = historicalContent != content
        historicalContent = content
        if (contentChanged || next.previous != historicalFrame.previous || next.current != historicalFrame.current ||
            next.progress != historicalFrame.progress) {
            historicalFrame = next
            if (next.isTransitioning) postInvalidateOnAnimation() else invalidate()
        }
        return next.wait
    }

    private fun contactsAllowed() = data.allowed(android.Manifest.permission.READ_CONTACTS)

    private fun calendarVisible() = tile.size != Size.SMALL &&
        data.allowed(android.Manifest.permission.READ_CALENDAR)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        bounds.set(0f, 0f, w, h)
        val outerSave = canvas.save()
        canvas.clipRect(bounds)
        val sharedFrame = sharedPhotoFrame
        val sharedTransform = sharedFrame?.let {
            SharedPhotoReveal.transform(it, tile.id, w, h)
        }
        if (sharedTransform != null && sharedFrame?.phase != SharedPhotoPhase.WAITING &&
            sharedFrame?.phase != SharedPhotoPhase.COMPLETE) {
            canvas.saveLayerAlpha(bounds, (sharedTransform.alpha * 255f).roundToInt().coerceIn(0, 255))
            canvas.translate(w / 2f + sharedTransform.translationX, h / 2f + sharedTransform.translationY)
            if (sharedTransform.rotationY != 0f) {
                flipCamera.save()
                flipCamera.setLocation(0f, 0f, -max(8f, w / 36f))
                flipCamera.rotateY(sharedTransform.rotationY)
                flipCamera.getMatrix(flipMatrix)
                flipCamera.restore()
                flipMatrix.preTranslate(-w / 2f, -h / 2f)
                flipMatrix.postTranslate(w / 2f, h / 2f)
                canvas.concat(flipMatrix)
            }
            canvas.scale(sharedTransform.scaleX, sharedTransform.scaleY)
            canvas.translate(-w / 2f, -h / 2f)
        }
        val locked = keyguard?.isDeviceLocked == true
        val configured = configuredMotionSample?.takeIf {
            tile.kind == Kind.APP && it.isTransitioning && !sharedPhotoRoundActive &&
                (sharedTransform == null || sharedFrame?.phase == SharedPhotoPhase.WAITING ||
                    sharedFrame?.phase == SharedPhotoPhase.COMPLETE)
        }
        val fixedConfiguredBackdrop = configured != null
        if (fixedConfiguredBackdrop) {
            drawSurface(canvas, locked)
        }
        val configuredSave = canvas.save()
        configured?.let { sample ->
            val transform = TileMotionTransform.calculate(sample, w, h)
            if (sample.effect == TileMotionEffect.FADE) {
                canvas.saveLayerAlpha(bounds, (transform.alpha * 255f).roundToInt().coerceIn(0, 255))
            }
            if (sample.effect == TileMotionEffect.FLIP) {
                flipCamera.save()
                flipCamera.setLocation(0f, 0f, -max(8f, w / 36f))
                flipCamera.rotateY(transform.rotationY)
                flipCamera.getMatrix(flipMatrix)
                flipCamera.restore()
                flipMatrix.preTranslate(-w / 2f, -h / 2f)
                flipMatrix.postTranslate(w / 2f, h / 2f)
                canvas.concat(flipMatrix)
            } else {
                canvas.translate(w / 2f + transform.translationX, h / 2f + transform.translationY)
                canvas.scale(transform.scaleX, transform.scaleY)
                canvas.translate(-w / 2f, -h / 2f)
            }
        }
        val appEffect = (historicalContent as? HistoricalEffect)?.takeIf {
            presenting && !locked && motionAllowed() && (height < 56f * density || peekSummary() == null)
        }
        val flip = historicalFrame.takeIf {
            tile.kind == Kind.WEATHER && !locked && motionAllowed() && !sharedPhotoRoundActive &&
                historicalContent != null && historicalContent == weather.value
        }
        val turning = flip ?: historicalFrame.takeIf {
            appEffect == HistoricalEffect.FLIP && !sharedPhotoRoundActive
        }
        val fixedBackdrop = fixedConfiguredBackdrop || appEffect == HistoricalEffect.FLIP && backdrop != null
        if (fixedBackdrop && !fixedConfiguredBackdrop) drawSurface(canvas, locked)
        if (turning != null && turning.isTransitioning) {
            val angle = turning.flipAngle
            if (kotlin.math.abs(angle) >= 89.9f) {
                canvas.restoreToCount(outerSave)
                return
            }
            flipCamera.save()
            flipCamera.setLocation(0f, 0f, -max(8f, w / 36f))
            flipCamera.rotateY(angle)
            flipCamera.getMatrix(flipMatrix)
            flipCamera.restore()
            flipMatrix.preTranslate(-w / 2, -h / 2)
            flipMatrix.postTranslate(w / 2, h / 2)
            canvas.concat(flipMatrix)
        }
        if (!fixedBackdrop) drawSurface(canvas, locked)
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
                    if (!locked && calendarVisible() && next != null) {
                        val cycle = appointmentCycle()
                        if (motionAllowed() && historicalContent == cycle && cycle.size > 1) {
                            drawAppointmentCycle(canvas, cycle, padding, h)
                        } else drawAppointment(canvas, next, padding, h)
                    } else small(canvas, if (locked) "Agenda protegida" else TilePresentation.emptyMessage(
                        Kind.CALENDAR, data.allowed(android.Manifest.permission.READ_CALENDAR)), padding, h * .75f)
                }
            }
            Kind.NOTIFICATIONS -> {
                val active = NoticeFeed.items
                text(canvas, active.size.toString(), padding, h * .47f, min(w * .28f, 38f * density))
                if (tile.size != Size.SMALL) small(canvas,
                    if (!locked) visibleSummary()
                        ?: TilePresentation.emptyMessage(Kind.NOTIFICATIONS, NoticeFeed.connected).takeIf { active.isEmpty() }
                        ?: "Ativas"
                    else "Conteúdo protegido", padding, h * .70f)
                if (!locked) drawNoticePeek(canvas, padding, w, h)
            }
            Kind.WEATHER -> drawForecast(canvas, padding, w, h, flip?.flipFace == 1)
            Kind.APP -> {
                if (updatesState != null) drawUpdateTile(canvas, updatesState.invoke(), padding, w, h)
                else if (appEffect == null) {
                    if (configured?.effect == TileMotionEffect.FLIP && configured.progress < .5f) {
                        drawColorFace(canvas, padding, w, h)
                    } else {
                        drawAppIdentity(canvas, 0, padding, w, h)
                    }
                    if (!locked && configured == null) drawNoticePeek(canvas, padding, w, h)
                } else drawAppFaces(canvas, appEffect, padding, w, h)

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
        val titleAlreadyDrawnOnConfiguredFlipFace =
            configured?.effect == TileMotionEffect.FLIP && configured.progress < .5f
        if (!titleAlreadyDrawnOnConfiguredFlipFace &&
            (appEffect == null || appEffect == HistoricalEffect.FLIP && historicalFrame.flipFace == 0)) {
            small(canvas, tile.title, padding, h - 8f * density)
        }
        if (editing) {
            ink.style = Paint.Style.STROKE
            ink.strokeWidth = 2f * density
            ink.color = 0xff75e1cb.toInt()
            canvas.drawRect(1f, 1f, w - 1, h - 1, ink)
            ink.style = Paint.Style.FILL
        }
        canvas.restoreToCount(configuredSave)
        if (tile.kind == Kind.APP && !locked) {
            drawAppNoticeBadge(canvas, padding, w)
            if (configured != null) drawNoticePeek(canvas, padding, w, h)
        }
        canvas.restoreToCount(outerSave)
    }

    private fun drawSurface(canvas: Canvas, locked: Boolean) {
        val surface = backdrop
        if (surface == null) {
            ink.color = faceColor
            canvas.drawRect(bounds, ink)
        } else surface.draw(canvas, bounds, faceColor, locked, suppressPartitionPhoto = sharedPhotoRoundActive)
    }

    private fun drawAppIdentity(
        canvas: Canvas, face: Int, padding: Float, w: Float, h: Float,
        effect: TileMotionEffect = TileMotionEffect.FLIP
    ) {
        if (face == 1) {
            drawColorFace(canvas, padding, w, h)
            return
        }
        val size = min(w, h).times(tileAppIconScale(iconStyle())).roundToInt()
        icon?.apply {
            val left = (w - size).roundToInt() / 2
            val top = (h * .45f - size / 2).roundToInt()
            setBounds(left, top, left + size, top + size)
            draw(canvas)
        } ?: text(canvas, tile.title.take(1), padding, h * .55f, 28f * density)
    }

    /** Render a plain reverse side using the tile's own color. */
    private fun drawColorFace(canvas: Canvas, padding: Float, w: Float, h: Float) {
        ink.style = Paint.Style.FILL
        ink.color = faceColor
        canvas.drawRect(0f, 0f, w, h, ink)
        // A narrow shaded edge preserves a little depth during the 3D flip.
        ink.color = 0x33000000
        canvas.drawRect(w - max(2f * density, w * .045f), 0f, w, h, ink)
        small(canvas, tile.title, padding, h - 8f * density)
    }

    private fun drawAppFaces(canvas: Canvas, effect: HistoricalEffect, padding: Float, w: Float, h: Float) {
        val current = historicalFrame
        val tileEffect = effect.asTileMotionEffect()
        when {
            effect == HistoricalEffect.FLIP -> drawAppIdentity(canvas, current.flipFace, padding, w, h, tileEffect)
            !current.isTransitioning -> drawAppPanel(canvas, current.current, 0f, padding, w, h, tileEffect)
            effect == HistoricalEffect.PEEK -> {
                val offset = current.peekOffset(h)
                val edge = h + offset
                val saved = canvas.save()
                canvas.clipRect(0f, edge, w, h)
                drawAppPanel(canvas, 0, 0f, padding, w, h, tileEffect)
                canvas.restoreToCount(saved)
                drawAppPanel(canvas, 1, offset, padding, w, h, tileEffect)
            }
            else -> {
                val offset = h * current.progress
                drawAppPanel(canvas, current.previous, -offset, padding, w, h, tileEffect)
                drawAppPanel(canvas, current.current, h - offset, padding, w, h, tileEffect)
            }
        }
    }

    private fun drawAppPanel(
        canvas: Canvas, face: Int, offset: Float, padding: Float, w: Float, h: Float,
        effect: TileMotionEffect
    ) {
        val saved = canvas.save()
        canvas.translate(0f, offset)
        canvas.clipRect(bounds)
        drawAppIdentity(canvas, face, padding, w, h, effect)
        if (face == 0) small(canvas, tile.title, padding, h - 8f * density)
        canvas.restoreToCount(saved)
    }

    private val defaultFaceColor = when (tile.kind) {
        Kind.PEOPLE -> 0xff205c57.toInt()
        Kind.PHOTOS -> 0xff41496f.toInt()
        Kind.WEATHER -> 0xff265272.toInt()
        Kind.CLOCK -> 0xff48405e.toInt()
        Kind.CALENDAR -> 0xff68424d.toInt()
        else -> 0xff313c48.toInt()
    }

    private var faceColor = tile.color ?: defaultFaceColor
    private var backdrop: TileBackdrop? = null

    internal fun updateBackdrop(value: TileBackdrop?) {
        backdrop = value
        invalidate()
    }

    fun updateAppIcon(drawable: Drawable?) {
        icon = drawable
        invalidate()
    }

    fun updateGlobalColor(color: Int?, individual: Int? = tile.color) {
        val next = resolveTileColor(individual, color.takeIf { tile.kind.followsGlobalColor() }, defaultFaceColor)
        if (faceColor == next) return
        faceColor = next
        invalidate()
    }

    private fun drawForecast(canvas: Canvas, padding: Float, w: Float, h: Float, back: Boolean) {
        val state = weather.value
        if (state == null) {
            small(canvas, when {
                weather.place == null -> "Definir localidade"
                weather.failed -> "Sem conexão"
                else -> "Consultando…"
            }, padding, h * .64f)
            return
        }
        val bottom = h - 10 * density
        val now = System.currentTimeMillis()
        val stale = WeatherRules.isStale(state, now) || weather.failed
        weather.photoName(now)?.let { name ->
            val period = WeatherPhotoRules.periodFromKey(name)
            val loaded = data.weatherPhoto(name, max(w, h).roundToInt())
            if (loaded != null) lastWeatherBitmaps[period] = loaded
            (loaded ?: lastWeatherBitmaps[period])?.let { bitmap ->
                photo(canvas, bitmap, bounds, 1f, 255)
                ink.color = 0x66000000
                canvas.drawRect(bounds, ink)
            }
        }
        if (back) {
            small(canvas, "Mín. ${state.low}°", padding, bottom * .40f)
            small(canvas, "Máx. ${state.high}°", padding, bottom * .66f)
            if (!stale && tile.size != Size.SMALL) {
                weather.place?.label?.let { small(canvas, it, padding, bottom * .85f) }
            }
        } else {
            text(canvas, "${state.temperature}°", padding, h * .44f, min(w * .27f, 34f * density))
            if (tile.size != Size.SMALL) {
                weatherGlyph(canvas, state.code, w - padding * 2.5f, h * .34f, padding)
                small(canvas, WeatherRules.description(state.code), padding, h * .58f)
                small(canvas, "${state.low}° / ${state.high}°" + if (stale) " · em cache" else "",
                    padding, h * .72f)
                weather.place?.label?.let { small(canvas, it, padding, h * .83f) }
            } else if (stale) small(canvas, "Em cache", padding, h * .66f)
        }
        if (back && stale) small(canvas, "Em cache", padding, bottom * .94f)
    }

    private fun drawUpdateTile(canvas: Canvas, state: UpdateState, padding: Float, w: Float, h: Float) {
        when (state) {
            is UpdateState.Downloading -> text(canvas, "${state.percent}%", padding, h * .55f, min(w * .3f, 36f * density))
            is UpdateState.Ready -> small(canvas, if (tile.size == Size.SMALL) "Pronto" else "Pronto para instalar", padding, h * .56f)
            else -> drawAppIdentity(canvas, 0, padding, w, h)
        }
        val version = state.availableLabel() ?: return
        if (version == historicalContent) drawPeek(canvas, version, padding, w, h)
    }

    private fun drawAppNoticeBadge(canvas: Canvas, padding: Float, w: Float) {
        if (updatesState != null) return
        val count = NoticeFeed.items.count { it.packageName == appPackage && it.profile == appProfile }
        if (count <= 0) return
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

    private fun drawNoticePeek(canvas: Canvas, padding: Float, w: Float, h: Float) {
        if (!presenting || !motionAllowed()) return
        val summary = peekSummary()?.takeIf { it == historicalContent } ?: return
        drawPeek(canvas, summary, padding, w, h)
    }

    private fun drawPeek(canvas: Canvas, summary: String, padding: Float, w: Float, h: Float) {
        if (!presenting || !motionAllowed()) return
        val top = if (tile.kind == Kind.NOTIFICATIONS) h * .50f else 0f
        val bottom = h - 22 * density
        if (bottom <= top) return
        val offset = historicalFrame.peekOffset(bottom - top)
        if (offset <= top - bottom) return
        val saved = canvas.save()
        canvas.clipRect(0f, top, w, bottom)
        canvas.translate(0f, offset)
        ink.color = faceColor
        canvas.drawRect(0f, top, w, bottom, ink)
        small(canvas, summary, padding, top + (bottom - top) * .64f)
        canvas.restoreToCount(saved)
    }

    private fun drawAppointment(canvas: Canvas, appointment: Appointment, padding: Float, h: Float) {
        small(canvas, appointment.title, padding, h * .70f)
        if (tile.size.width > 2) small(canvas, appointment.timeLabel(), padding, h * .82f)
    }

    private fun drawAppointmentCycle(canvas: Canvas, items: List<Appointment>, padding: Float, h: Float) {
        val current = items[historicalFrame.current.coerceIn(items.indices)]
        if (!historicalFrame.isTransitioning) {
            drawAppointment(canvas, current, padding, h)
            return
        }
        val top = h * .58f
        val bottom = max(top, h - 15 * density)
        val saved = canvas.save()
        canvas.clipRect(0f, top, width.toFloat(), bottom)
        val (out, incoming) = historicalFrame.cycleOffsets(bottom - top)
        val outgoing = canvas.save()
        canvas.translate(0f, out)
        drawAppointment(canvas, items[historicalFrame.previous.coerceIn(items.indices)], padding, h)
        canvas.restoreToCount(outgoing)
        canvas.translate(0f, incoming)
        drawAppointment(canvas, current, padding, h)
        canvas.restoreToCount(saved)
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
        // Keep text readable on newly supported light solid colors such as white.
        val lightSolidSurface = backdrop == null && tile.image == null && Color.luminance(faceColor) > .48f
        ink.color = if (lightSolidSurface) Color.BLACK else Color.WHITE
        if (backdrop != null) ink.setShadowLayer(2f * density, 0f, density, Color.BLACK)
        ink.textSize = size
        ink.typeface = tileTypeface
        val available = (width - x - 5 * density).coerceAtLeast(0f)
        val index = ink.breakText(value, true, available, null)
        val shown = if (index >= value.length) value
            else value.take((ink.breakText(value, true, (available - ink.measureText("…")).coerceAtLeast(0f), null)))
                .trimEnd() + "…"
        canvas.drawText(shown, x, base, ink)
        ink.clearShadowLayer()
    }

    private fun drawGallery(canvas: Canvas) {
        val photos = photos()
        if (photos.isEmpty()) {
            small(canvas, "Escolher fotos", 8 * density, height * .60f)
            return
        }
        val currentFrame = if (presenting && motionAllowed()) frame else StillFrame
        val index = currentFrame.index % photos.size
        val current = data.image(photos[index], max(width, height))
        val previous = photos[(index + photos.size - 1) % photos.size]
        if (currentFrame.progress < 1f || current == null) {
            data.image(previous, max(width, height))?.let { photo(canvas, it, bounds, 1f + currentFrame.progress * .10f, 255) }
        }
        if (current != null) photo(canvas, current, bounds, 1.10f - .10f * currentFrame.progress,
            (currentFrame.progress * 255).roundToInt())
        else if (data.image(previous, max(width, height)) == null)
            small(canvas, "Imagem indisponível", 8 * density, height * .60f)
    }

    private var hasReadyPortraits = false
    private var portraitSource: List<Uri>? = null
    private var uniquePortraits = emptyList<Uri>()

    private fun peoplePortraits(): List<Uri> {
        if (!contactsAllowed()) {
            portraitSource = null
            uniquePortraits = emptyList()
        } else if (portraitSource !== data.portraits) {
            portraitSource = data.portraits
            uniquePortraits = data.portraits.distinct()
        }
        return uniquePortraits
    }

    private fun drawPeople(canvas: Canvas) {
        val current = visualState.peopleFrame
        val phase = if (presenting && motionAllowed()) current else PeopleMotion.settled(current)
        val available = peoplePortraits()
        hasReadyPortraits = available.isNotEmpty() && drawPortraitMosaic(canvas, phase, available)
        if (!hasReadyPortraits) drawPeopleColors(canvas, phase)
    }

    private fun drawPortraitMosaic(canvas: Canvas, phase: TileFrame, portraits: List<Uri>): Boolean {
        val grid = peopleGrid(tile.size, true)
        val board = visualState.peopleBoard(grid.cells)
        val cellW = width.toFloat() / grid.columns
        val cellH = peopleMosaicHeight() / grid.rows
        val radius = min(cellW, cellH) * .43f
        val pixels = (radius * 2).roundToInt()
        var drewPortrait = false

        for (cell in 0 until grid.cells) {
            val index = board.portrait(cell, phase.index, portraits.size)
            val next = data.image(portraits[index], pixels, person = true)
            val previous = if (portraits.size > 1 && board.changing(cell, phase.index) &&
                (phase.progress < 1f || next == null)) {
                data.image(portraits[board.portrait(cell, phase.index - 1, portraits.size)], pixels, person = true)
            } else null
            val base = previous ?: next ?: continue
            val x = (cell % grid.columns + .5f) * cellW
            val y = (cell / grid.columns + .5f) * cellH
            portraitBounds.set(x - radius, y - radius, x + radius, y + radius)
            val saved = canvas.save()
            circle.reset()
            circle.addCircle(x, y, radius, Path.Direction.CW)
            canvas.clipPath(circle)
            photo(canvas, base, portraitBounds, 1f, 255)
            if (previous != null && next != null) {
                photo(canvas, next, portraitBounds, 1f, (phase.progress * 255).roundToInt())
            }
            canvas.restoreToCount(saved)
            drewPortrait = true
        }
        return drewPortrait
    }

    private fun peopleMosaicHeight() = (height - 25 * density).coerceAtLeast(1f)

    private fun drawPeopleColors(canvas: Canvas, phase: TileFrame) {
        val grid = peopleGrid(tile.size, false)
        val board = visualState.peopleBoard(grid.cells)
        val cellW = width.toFloat() / grid.columns
        val cellH = peopleMosaicHeight() / grid.rows
        val inset = min(density * .5f, min(cellW, cellH) / 5)
        val lightness = 299 * Color.red(faceColor) + 587 * Color.green(faceColor) + 114 * Color.blue(faceColor)
        ink.color = if (lightness >= 128_000) Color.BLACK else Color.WHITE
        for (cell in 0 until grid.cells) {
            ink.alpha = board.shade(cell, phase)
            val left = (cell % grid.columns) * cellW
            val top = (cell / grid.columns) * cellH
            canvas.drawRect(left + inset, top + inset, left + cellW - inset, top + cellH - inset, ink)
        }
        ink.alpha = 255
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