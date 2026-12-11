package com.odinwinchester.windowshome

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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
    private var tileColor: Int
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val photoBounds = RectF()
    private val tileBounds = RectF()

    fun update(mode: BackdropMode, opacity: Int, tileColor: Int) {
        this.mode = mode
        this.opacity = opacity.coerceIn(0, 100)
        this.tileColor = tileColor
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
        canvas.drawColor(Color.rgb(18, 22, 28))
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
