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

/** Small live preview modeled after the Windows Phone Start personalization screen. */
internal class HomeBackgroundPreviewView(
    context: Context,
    private var mode: BackdropMode,
    private val photo: () -> Bitmap?,
    private var opacity: Int,
    private var tileColor: Int,
    private var backgroundColor: Int
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val photoBounds = RectF()
    private val tileBounds = RectF()

    fun update(mode: BackdropMode, opacity: Int, tileColor: Int, backgroundColor: Int) {
        this.mode = mode
        this.opacity = opacity.coerceIn(0, 100)
        this.tileColor = tileColor
        this.backgroundColor = backgroundColor
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val width = width.toFloat()
        val height = height.toFloat()
        if (width <= 0f || height <= 0f) return
        val inset = 8f * resources.displayMetrics.density
        val availableWidth = (width - inset * 2f).coerceAtLeast(1f)
        val availableHeight = (height - inset * 2f).coerceAtLeast(1f)
        // Keep the preview in a phone-like portrait frame instead of stretching
        // the mock home screen across the landscape-shaped dialog row.
        val screenAspect = 9f / 19.5f
        val screenWidth = minOf(availableWidth, availableHeight * screenAspect)
        val screenHeight = minOf(availableHeight, screenWidth / screenAspect)
        val screenLeft = (width - screenWidth) / 2f
        val screenTop = (height - screenHeight) / 2f
        photoBounds.set(screenLeft, screenTop, screenLeft + screenWidth, screenTop + screenHeight)
        canvas.drawColor(backgroundColor)
        val bitmap = photo()
        if (mode == BackdropMode.FULL_SCREEN && bitmap != null) drawPhoto(canvas, bitmap)
        val columns = 6
        val rows = 4
        val gap = 3f * resources.displayMetrics.density
        val cellW = (photoBounds.width() - gap * (columns - 1)) / columns
        val cellH = (photoBounds.height() - gap * (rows - 1)) / rows
        val spans = arrayOf(
            intArrayOf(0, 0, 2, 1), intArrayOf(2, 0, 2, 1), intArrayOf(4, 0, 2, 1),
            intArrayOf(0, 1, 1, 1), intArrayOf(1, 1, 2, 1), intArrayOf(3, 1, 3, 1),
            intArrayOf(0, 2, 3, 1), intArrayOf(3, 2, 2, 1), intArrayOf(5, 2, 1, 1),
            intArrayOf(0, 3, 2, 1), intArrayOf(2, 3, 2, 1), intArrayOf(4, 3, 2, 1)
        )
        for ((column, row, span, rowSpan) in spans) {
            val left = photoBounds.left + column * (cellW + gap)
            val top = photoBounds.top + row * (cellH + gap)
            tileBounds.set(left, top, left + span * cellW + (span - 1) * gap,
                top + rowSpan * cellH + (rowSpan - 1) * gap)
            if (mode == BackdropMode.PARTITIONED && bitmap != null) {
                val save = canvas.save()
                canvas.clipRect(tileBounds)
                drawPhoto(canvas, bitmap)
                canvas.restoreToCount(save)
            }
            paint.color = when (mode) {
                BackdropMode.SOLID -> tileColor
                else -> tileColor
            }
            paint.alpha = if (mode == BackdropMode.SOLID) 255 else backdropAlpha(opacity)
            canvas.drawRoundRect(tileBounds, 1f, 1f, paint)
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f * resources.displayMetrics.density
        paint.color = 0xff687783.toInt()
        paint.alpha = 255
        canvas.drawRoundRect(photoBounds, 5f * resources.displayMetrics.density,
            5f * resources.displayMetrics.density, paint)
        paint.style = Paint.Style.FILL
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

/** Animated preview: one global photo is revealed through a coordinated tile mosaic. */
internal class SharedPhotoAnimationPreviewView(
    context: Context,
    private val photo: () -> Bitmap?
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val screen = RectF()
    private val tile = RectF()
    private val apertures = Path()
    private var progress = 0f
    private var cachedBitmap: Bitmap? = null
    private val spans = arrayOf(
        intArrayOf(0, 0, 2, 1), intArrayOf(2, 0, 2, 1), intArrayOf(4, 0, 2, 1),
        intArrayOf(0, 1, 1, 1), intArrayOf(1, 1, 2, 1), intArrayOf(3, 1, 3, 1),
        intArrayOf(0, 2, 3, 1), intArrayOf(3, 2, 2, 1), intArrayOf(5, 2, 1, 1),
        intArrayOf(0, 3, 2, 1), intArrayOf(2, 3, 2, 1), intArrayOf(4, 3, 2, 1)
    )
    private val colors = intArrayOf(
        0xff0063b1.toInt(), 0xff107c10.toInt(), 0xffc44e00.toInt(),
        0xff744da9.toInt(), 0xff007c91.toInt(), 0xff537900.toInt()
    )
    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 6_000L
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener {
            progress = it.animatedValue as Float
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val inset = 8f * resources.displayMetrics.density
        val availableWidth = (width - inset * 2f).coerceAtLeast(1f)
        val availableHeight = (height - inset * 2f).coerceAtLeast(1f)
        val aspect = 9f / 19.5f
        val screenWidth = minOf(availableWidth, availableHeight * aspect)
        val screenHeight = minOf(availableHeight, screenWidth / aspect)
        screen.set((width - screenWidth) / 2f, (height - screenHeight) / 2f,
            (width + screenWidth) / 2f, (height + screenHeight) / 2f)
        canvas.drawColor(Color.rgb(18, 22, 28))
        val screenSave = canvas.save()
        canvas.clipRect(screen)
        val columns = 6
        val rows = 4
        val gap = 3f * resources.displayMetrics.density
        val cellW = (screen.width() - gap * (columns - 1)) / columns
        val cellH = (screen.height() - gap * (rows - 1)) / rows
        apertures.reset()
        for ((column, row, span, rowSpan) in spans) {
            val x = screen.left + column * (cellW + gap)
            val y = screen.top + row * (cellH + gap)
            tile.set(x, y, x + span * cellW + (span - 1) * gap,
                y + rowSpan * cellH + (rowSpan - 1) * gap)
            apertures.addRoundRect(tile, 1f, 1f, Path.Direction.CW)
        }
        val bitmap = cachedBitmap ?: photo()?.also { cachedBitmap = it }
        bitmap?.takeIf { it.width > 0 && it.height > 0 }?.let { bitmap ->
            val crop = photoFrame(bitmap.width, bitmap.height,
                screen.width().toInt().coerceAtLeast(1), screen.height().toInt().coerceAtLeast(1))
            val destination = RectF(screen.left + crop.left, screen.top + crop.top,
                screen.left + crop.right, screen.top + crop.bottom)
            val photoSave = canvas.save()
            canvas.clipPath(apertures)
            paint.alpha = 255
            canvas.drawBitmap(bitmap, null, destination, paint)
            canvas.restoreToCount(photoSave)
        }
        spans.forEachIndexed { index, (column, row, span, rowSpan) ->
            val x = screen.left + column * (cellW + gap)
            val y = screen.top + row * (cellH + gap)
            tile.set(x, y, x + span * cellW + (span - 1) * gap,
                y + rowSpan * cellH + (rowSpan - 1) * gap)
            val enterStart = index * .018f
            val enterEnd = .25f + index * .018f
            val exitStart = .79f + (spans.size - 1 - index) * .010f
            val exitEnd = .97f + (spans.size - 1 - index) * .002f
            val open = when {
                progress < enterStart -> 0f
                progress < enterEnd -> ((progress - enterStart) / (enterEnd - enterStart)).coerceIn(0f, 1f)
                progress < exitStart -> 1f
                progress < exitEnd -> (1f - (progress - exitStart) / (exitEnd - exitStart)).coerceIn(0f, 1f)
                else -> 0f
            }
            val dx = (tile.centerX() - screen.centerX()).let {
                (if (it == 0f) if (index % 2 == 0) 1f else -1f else sign(it)) * tile.width() * open
            }
            val dy = (tile.centerY() - screen.centerY()).let {
                (if (it == 0f) if (index % 3 == 0) 1f else -1f else sign(it)) * tile.height() * open
            }
            val save = canvas.save()
            canvas.translate(dx, dy)
            paint.color = colors[index % colors.size]
            paint.alpha = 205
            canvas.drawRoundRect(tile, 1f, 1f, paint)
            canvas.restoreToCount(save)
        }
        paint.color = 0xff687783.toInt()
        paint.alpha = 255
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f * resources.displayMetrics.density
        canvas.drawRoundRect(screen, 5f * resources.displayMetrics.density,
            5f * resources.displayMetrics.density, paint)
        paint.style = Paint.Style.FILL
        canvas.restoreToCount(screenSave)
    }
}
