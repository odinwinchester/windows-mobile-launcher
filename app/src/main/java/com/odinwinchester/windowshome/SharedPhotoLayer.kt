package com.odinwinchester.windowshome

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.net.Uri
import android.view.View

/** Geometry for a continuous image placed behind the tile grid. */
internal data class SharedPhotoWindow(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

internal object SharedPhotoGeometry {
    fun windows(
        tiles: List<Tile>,
        stride: Int,
        inset: Int,
        gap: Int,
        excludedTileIds: Set<String> = emptySet(),
        verticalOffset: Int = 0
    ): List<SharedPhotoWindow> {
        if (stride <= 0) return emptyList()
        return tiles.asSequence()
            .filterNot { it.id in excludedTileIds }
            .map {
                val left = inset + it.cell.column * stride
                val top = it.cell.row * stride
                SharedPhotoWindow(
                    left.toFloat(),
                    (top - verticalOffset).toFloat(),
                    (left + it.size.width * stride - gap).toFloat(),
                    (top + it.size.height * stride - gap - verticalOffset).toFloat()
                )
            }
            .filter { it.right > it.left && it.bottom > it.top }
            .toList()
    }
}

/**
 * A single bitmap layer behind the Live Tiles. The tile windows are clipping
 * apertures; widgets stay outside this path. It is hidden until the round
 * controller explicitly activates the shared-photo stage.
 */
internal class SharedPhotoLayer(
    context: Context,
    private val loadBitmap: (Uri, Int) -> Bitmap?
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val windowsPath = Path()
    private var photoUri: Uri? = null
    // Retain the last successfully decoded photo while the next URI is loading.
    private var displayedBitmap: Bitmap? = null
    private var boardWidth = 0
    private var boardHeight = 0
    private var boardInset = 0
    private var boardScrollOffset = 0
    private var active = false

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = INVISIBLE
    }

    fun configure(
        uri: String?,
        width: Int,
        height: Int,
        inset: Int,
        windows: List<SharedPhotoWindow>,
        scrollOffset: Int
    ) {
        photoUri = uri?.let(Uri::parse)
        boardWidth = width.coerceAtLeast(0)
        boardHeight = height.coerceAtLeast(0)
        boardInset = inset.coerceAtLeast(0)
        boardScrollOffset = scrollOffset.coerceAtLeast(0)
        windowsPath.reset()
        windows.forEach { window ->
            windowsPath.addRect(
                window.left, window.top, window.right, window.bottom,
                Path.Direction.CW
            )
        }
        invalidate()
    }

    /** Called by the shared-photo round controller after all prerequisites are ready. */
    fun showPhoto() {
        if (photoUri == null || boardWidth <= 0 || boardHeight <= 0 || windowsPath.isEmpty) return
        active = true
        visibility = VISIBLE
        invalidate()
    }

    fun hidePhoto() {
        active = false
        visibility = INVISIBLE
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!active) return
        val uri = photoUri ?: return
        val loaded = loadBitmap(uri, maxOf(boardWidth, boardHeight).coerceAtLeast(80))
        if (loaded != null && loaded.width > 0 && loaded.height > 0) {
            displayedBitmap = loaded
        }
        val bitmap = displayedBitmap ?: return
        if (bitmap.width <= 0 || bitmap.height <= 0) return

        val crop = photoFrameInViewport(
            bitmap.width, bitmap.height, boardWidth, boardHeight, boardScrollOffset
        )
        val destination = RectF(
            crop.left + boardInset, crop.top, crop.right + boardInset, crop.bottom
        )
        val save = canvas.save()
        canvas.clipPath(windowsPath)
        canvas.drawBitmap(bitmap, null, destination, paint)
        canvas.restoreToCount(save)
    }
}
