package com.odinwinchester.windowshome

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import kotlin.math.roundToInt

internal class MetroColorGrid(
    context: Context,
    private val choices: List<Pair<String, Int?>>,
    initial: Int?,
    private val choose: (Int?) -> Unit
) : LinearLayout(context) {
    private var selected = initial
    private var columns = 0
    private var cellSize = 0
    private val buttons = mutableListOf<TextView>()
    private fun dp(size: Int) = (size * resources.displayMetrics.density).roundToInt()

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.BLACK)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val count = (width / dp(48).coerceAtLeast(1)).coerceIn(1, 8)
        val size = ((width - dp(4) * (count - 1)) / count).coerceAtLeast(1)
        if (columns != count || cellSize != size) {
            columns = count
            cellSize = size
            rebuild()
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun rebuild() {
        removeAllViews()
        buttons.clear()
        choices.chunked(columns).forEach { group ->
            val row = LinearLayout(context).apply { orientation = HORIZONTAL }
            group.forEachIndexed { index, (name, color) ->
                val button = TextView(context).apply {
                    gravity = Gravity.CENTER
                    textSize = 18f
                    isFocusable = true
                    contentDescription = name
                    setOnFocusChangeListener { _, _ -> showSelection(this, color) }
                    setOnClickListener {
                        choose(color)
                        selected = color
                        buttons.zip(choices).forEach { (view, entry) -> showSelection(view, entry.second) }
                    }
                    showSelection(this, color)
                }
                buttons += button
                row.addView(button, LayoutParams(cellSize, cellSize).apply {
                    rightMargin = if (index == columns - 1) 0 else dp(4)
                    bottomMargin = dp(4)
                })
            }
            addView(row, LayoutParams(-1, -2))
        }
    }

    private fun showSelection(button: TextView, color: Int?) {
        val fill = color ?: 0xff222222.toInt()
        val foreground = if (ColorUtils.calculateLuminance(fill or Color.BLACK) > .179) Color.BLACK else Color.WHITE
        button.isSelected = color == selected
        button.text = if (button.isSelected) "✓" else if (color == null) "↺" else ""
        button.setTextColor(foreground)
        button.background = GradientDrawable().apply {
            setColor(fill)
            setStroke(dp(if (button.isFocused || button.isSelected) 3 else 1),
                if (button.isFocused || button.isSelected) foreground else 0xff777777.toInt())
        }
    }
}
