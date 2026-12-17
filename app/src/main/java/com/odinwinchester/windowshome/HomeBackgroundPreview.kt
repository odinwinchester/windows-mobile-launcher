package com.odinwinchester.windowshome

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.animation.ValueAnimator
import kotlin.math.sign
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.View

/** Draws the selected home photo as a true full-screen backdrop. */
internal class HomePhotoDrawable(private val photo: () -> Bitmap?) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val destination = RectF()

    override fun draw(canvas: Canvas) {
        canvas.drawColor(Color.BLACK)
        val bitmap = photo() ?: return
        val area = bounds
        if (area.width() <= 0 || area.height() <= 0) return
        val crop = photoFrame(bitmap.width, bitmap.height, area.width(), area.height())
        destination.set(
            area.left + crop.left, area.top + crop.top,
            area.left + crop.right, area.top + crop.bottom
        )
        canvas.drawBitmap(bitmap, null, destination, paint)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/** The single home-screen mockup used for both appearance and shared-photo animation. */
internal class HomeBackgroundPreviewView(
    context: Context,
    private var mode: BackdropMode,
    private val photo: () -> Bitmap?,
    private var opacity: Int,
    private var tileColor: Int,
    private var backgroundColor: Int,
    private val sharedPhoto: () -> Bitmap? = { null }
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val photoBounds = RectF()
    private val tileBounds = RectF()
    private var sharedAnimationEnabled = false
    private var animationProgress = 0f
    private var cachedSharedBitmap: Bitmap? = null
    private val sharedPhotoApertures = Path()
    private val spans = arrayOf(
        intArrayOf(0, 0, 2, 1), intArrayOf(2, 0, 2, 1), intArrayOf(4, 0, 2, 1),
        intArrayOf(0, 1, 1, 1), intArrayOf(1, 1, 2, 1), intArrayOf(3, 1, 3, 1),
        intArrayOf(0, 2, 3, 1), intArrayOf(3, 2, 2, 1), intArrayOf(5, 2, 1, 1),
        intArrayOf(0, 3, 2, 1), intArrayOf(2, 3, 2, 1), intArrayOf(4, 3, 2, 1)
    )
    private val animationColors = intArrayOf(
        0xff0063b1.toInt(), 0xff107c10.toInt(), 0xffc44e00.toInt(),
        0xff744da9.toInt(), 0xff007c91.toInt(), 0xff537900.toInt()
    )
    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 6_000L
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener {
            animationProgress = it.animatedValue as Float
            invalidate()
        }
    }

    fun update(mode: BackdropMode, opacity: Int, tileColor: Int, backgroundColor: Int) {
        this.mode = mode
        this.opacity = opacity.coerceIn(0, 100)
        this.tileColor = tileColor
        this.backgroundColor = backgroundColor
        invalidate()
    }

    /** Enables the mosaic effect on this view without replacing its mockup or layout. */
    fun setSharedPhotoAnimation(enabled: Boolean) {
        if (sharedAnimationEnabled == enabled) return
        sharedAnimationEnabled = enabled
        if (enabled && isAttachedToWindow) animator.start() else animator.cancel()
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (sharedAnimationEnabled) animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val width = width.toFloat()
        val height = height.toFloat()
        if (width <= 0f || height <= 0f) return
        val inset = 8f * resources.displayMetrics.density
        val availableWidth = (width - inset * 2f).coerceAtLeast(1f)
        val availableHeight = (height - inset * 2f).coerceAtLeast(1f)
        val screenAspect = 9f / 19.5f
        val screenWidth = minOf(availableWidth, availableHeight * screenAspect)
        val screenHeight = minOf(availableHeight, screenWidth / screenAspect)
        val screenLeft = (width - screenWidth) / 2f
        val screenTop = (height - screenHeight) / 2f
        photoBounds.set(screenLeft, screenTop, screenLeft + screenWidth, screenTop + screenHeight)
        canvas.drawColor(backgroundColor)
        val backdrop = photo()
        if (mode == BackdropMode.FULL_SCREEN && backdrop != null) drawPhoto(canvas, backdrop)
        val columns = 6
        val rows = 4
        val gap = 3f * resources.displayMetrics.density
        val cellW = (photoBounds.width() - gap * (columns - 1)) / columns
        val cellH = (photoBounds.height() - gap * (rows - 1)) / rows
        for ((column, row, span, rowSpan) in spans) {
            val left = photoBounds.left + column * (cellW + gap)
            val top = photoBounds.top + row * (cellH + gap)
            tileBounds.set(left, top, left + span * cellW + (span - 1) * gap,
                top + rowSpan * cellH + (rowSpan - 1) * gap)
            if (mode == BackdropMode.PARTITIONED && backdrop != null) {
                val save = canvas.save()
                canvas.clipRect(tileBounds)
                drawPhoto(canvas, backdrop)
                canvas.restoreToCount(save)
            }
            paint.color = tileColor
            paint.alpha = if (mode == BackdropMode.SOLID) 255 else backdropAlpha(opacity)
            canvas.drawRoundRect(tileBounds, 1f, 1f, paint)
        }

        if (sharedAnimationEnabled) drawSharedPhotoEffect(canvas, gap, cellW, cellH)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f * resources.displayMetrics.density
        paint.color = 0xff687783.toInt()
        paint.alpha = 255
        canvas.drawRoundRect(photoBounds, 5f * resources.displayMetrics.density,
            5f * resources.displayMetrics.density, paint)
        paint.style = Paint.Style.FILL
    }

    /** Reveals one continuous photo through the exact same tile geometry as the static preview. */
    private fun drawSharedPhotoEffect(canvas: Canvas, gap: Float, cellW: Float, cellH: Float) {
        val bitmap = cachedSharedBitmap ?: sharedPhoto()?.takeIf { it.width > 0 && it.height > 0 }
            ?.also { cachedSharedBitmap = it } ?: return
        val apertures = sharedPhotoApertures
        apertures.reset()
        for ((column, row, span, rowSpan) in spans) {
            val left = photoBounds.left + column * (cellW + gap)
            val top = photoBounds.top + row * (cellH + gap)
            tileBounds.set(left, top, left + span * cellW + (span - 1) * gap,
                top + rowSpan * cellH + (rowSpan - 1) * gap)
            apertures.addRoundRect(tileBounds, 1f, 1f, Path.Direction.CW)
        }
        val photoSave = canvas.save()
        canvas.clipPath(apertures)
        drawPhoto(canvas, bitmap)
        canvas.restoreToCount(photoSave)

        spans.forEachIndexed { index, (column, row, span, rowSpan) ->
            val left = photoBounds.left + column * (cellW + gap)
            val top = photoBounds.top + row * (cellH + gap)
            tileBounds.set(left, top, left + span * cellW + (span - 1) * gap,
                top + rowSpan * cellH + (rowSpan - 1) * gap)
            val enterStart = index * .018f
            val enterEnd = .25f + index * .018f
            val exitStart = .79f + (spans.size - 1 - index) * .010f
            val exitEnd = .97f + (spans.size - 1 - index) * .002f
            val open = when {
                animationProgress < enterStart -> 0f
                animationProgress < enterEnd -> ((animationProgress - enterStart) / (enterEnd - enterStart)).coerceIn(0f, 1f)
                animationProgress < exitStart -> 1f
                animationProgress < exitEnd -> (1f - (animationProgress - exitStart) / (exitEnd - exitStart)).coerceIn(0f, 1f)
                else -> 0f
            }
            val horizontal = tileBounds.centerX() - photoBounds.centerX()
            val vertical = tileBounds.centerY() - photoBounds.centerY()
            val dx = (if (horizontal == 0f) if (index % 2 == 0) 1f else -1f else sign(horizontal)) * tileBounds.width() * open
            val dy = (if (vertical == 0f) if (index % 3 == 0) 1f else -1f else sign(vertical)) * tileBounds.height() * open
            val save = canvas.save()
            canvas.translate(dx, dy)
            paint.color = animationColors[index % animationColors.size]
            paint.alpha = 205
            canvas.drawRoundRect(tileBounds, 1f, 1f, paint)
            canvas.restoreToCount(save)
        }
    }

    private fun drawPhoto(canvas: Canvas, bitmap: Bitmap) {
        val crop = photoFrame(bitmap.width, bitmap.height,
            photoBounds.width().toInt().coerceAtLeast(1), photoBounds.height().toInt().coerceAtLeast(1))
        val destination = RectF(
            photoBounds.left + crop.left, photoBounds.top + crop.top,
            photoBounds.left + crop.right, photoBounds.top + crop.bottom
        )
        paint.color = Color.WHITE
        paint.alpha = 255
        canvas.drawBitmap(bitmap, null, destination, paint)
    }
}
