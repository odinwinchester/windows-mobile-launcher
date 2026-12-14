package com.odinwinchester.windowshome

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF

internal enum class BackdropMode(val label: String) {
    SOLID("Nenhuma"), TRANSPARENT("Transparência"), PARTITIONED("Imagem nos blocos"),
    FULL_SCREEN("Imagem em tela inteira")
}

internal val homeBackdropChoices = listOf(
    BackdropMode.SOLID to "Cor sólida",
    BackdropMode.TRANSPARENT to "Transparência sobre a cor do fundo",
    BackdropMode.PARTITIONED to "Foto compartilhada nos blocos"
)

// A imagem geral de fundo e o papel de parede do Android não fazem mais parte
// da tela inicial. A foto compartilhada continua restrita à superfície dos blocos.
internal fun usesSystemWallpaper(mode: BackdropMode): Boolean = false

internal fun backdropMode(global: BackdropMode, override: String?): BackdropMode =
    when (override?.let { BackdropMode.entries.firstOrNull { mode -> mode.name == it } } ?: global) {
        BackdropMode.FULL_SCREEN -> BackdropMode.PARTITIONED
        else -> override?.let { BackdropMode.entries.firstOrNull { mode -> mode.name == it } } ?: global
    }

internal fun backdropAlpha(percentage: Int): Int = (percentage.coerceIn(0, 100) * 255 + 50) / 100

internal fun partitionPhotoVisible(locked: Boolean, sharedPhotoActive: Boolean): Boolean =
    !locked && !sharedPhotoActive

/** Shared-photo apertures must reveal the image without tinting away tile identity. */
internal fun tileFaceAlpha(
    mode: BackdropMode,
    opacity: Int,
    locked: Boolean,
    sharedPhotoActive: Boolean
): Int = if (sharedPhotoActive) 255 else if (
    !locked && mode in setOf(BackdropMode.TRANSPARENT, BackdropMode.PARTITIONED, BackdropMode.FULL_SCREEN)
) backdropAlpha(opacity) else 255

/** Keeps photo rendering aligned with the full visible board when the tile grid is shorter. */
internal fun boardHeightForViewport(viewportHeight: Int, occupiedHeight: Int, stride: Int): Int =
    maxOf(viewportHeight, occupiedHeight, stride, 1)

/** Tile origin expressed in the fixed viewport coordinate space. */
internal fun tileViewportTop(row: Int, stride: Int, scrollOffset: Int): Int =
    row * stride - scrollOffset

internal data class PhotoFrame(val left: Float, val top: Float, val right: Float, val bottom: Float)

/** One center crop in board coordinates. Each tile translates it by its own position. */
internal fun photoFrame(bitmapWidth: Int, bitmapHeight: Int, boardWidth: Int, boardHeight: Int): PhotoFrame {
    val scale = maxOf(boardWidth.toFloat() / bitmapWidth, boardHeight.toFloat() / bitmapHeight)
    val width = bitmapWidth * scale
    val height = bitmapHeight * scale
    val left = (boardWidth - width) / 2f
    val top = (boardHeight - height) / 2f
    return PhotoFrame(left, top, left + width, top + height)
}

internal class TileBackdrop(
    val mode: BackdropMode,
    private val opacity: Int,
    private val x: Int,
    private val y: Int,
    private val boardWidth: Int,
    private val boardHeight: Int,
    private val photo: () -> Bitmap?
) {
    private val destination = RectF()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var sourceWidth = 0
    private var sourceHeight = 0

    fun draw(canvas: Canvas, bounds: RectF, color: Int, locked: Boolean, suppressPartitionPhoto: Boolean = false) {
        // During the animated shared-photo round the single global photo layer is
        // the only image source. Drawing this tile's partition again creates the
        // appearance of miniature/repeated photographs on individual tiles.
        if (partitionPhotoVisible(locked, suppressPartitionPhoto) && mode == BackdropMode.PARTITIONED) {
            photo()?.let { bitmap ->
                if (bitmap.width != sourceWidth || bitmap.height != sourceHeight) {
                    sourceWidth = bitmap.width
                    sourceHeight = bitmap.height
                    val crop = photoFrame(sourceWidth, sourceHeight, boardWidth, boardHeight)
                    destination.set(crop.left - x, crop.top - y, crop.right - x, crop.bottom - y)
                }
                paint.color = 0xffffffff.toInt()
                paint.alpha = 255
                canvas.drawBitmap(bitmap, null, destination, paint)
                // The tile color acts as the Lumia-style translucent tint over
                // the shared photograph; the same opacity control drives it.
                paint.color = color
                paint.alpha = backdropAlpha(opacity)
                canvas.drawRect(bounds, paint)
                return
            }
        }
        paint.color = color
        paint.alpha = tileFaceAlpha(mode, opacity, locked, suppressPartitionPhoto)
        canvas.drawRect(bounds, paint)
    }
}
