/*
 * SPDX-FileCopyrightText: 2026 The SomethingOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.launcher3.somethingos

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView
import com.android.launcher3.R
import kotlin.math.roundToInt

/**
 * Shown while a widget in the widget area ([SomethingWidgetArea]) is dragged, as NothingOS shows
 * dragging on the home screen: an outline of the cells it would land in, and a "Remove" pill at
 * the top of the screen to drop it on. Fills the drag layer; draws nothing else.
 */
class SomethingAreaDragOverlay(context: Context, topInset: Int) : FrameLayout(context) {
    private val density = resources.displayMetrics.density
    private val outline =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * density
            color = 0xCCFFFFFF.toInt()
        }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x26FFFFFF }
    private var target: RectF? = null
    private var radius = 0f
    private val pill = TextView(context)
    private val pillBackground =
        GradientDrawable().apply {
            cornerRadius = 20 * density
            setStroke((1 * density).roundToInt(), 0x80FFFFFF.toInt())
        }

    init {
        setWillNotDraw(false)
        pill.setText(R.string.somethingos_widget_drop_remove)
        pill.setTextColor(0xFFFFFFFF.toInt())
        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        pill.gravity = Gravity.CENTER
        val pad = (16 * density).roundToInt()
        pill.setPadding(pad, 0, pad, 0)
        pill.compoundDrawablePadding = (6 * density).roundToInt()
        context.getDrawable(R.drawable.somethingos_ic_close)?.mutate()?.let { icon ->
            val size = (16 * density).roundToInt()
            icon.setBounds(0, 0, size, size)
            pill.setCompoundDrawablesRelative(icon, null, null, null)
            pill.compoundDrawableTintList = ColorStateList.valueOf(0xFFFFFFFF.toInt())
        }
        pill.background = pillBackground
        setRemoveHovered(false)
        addView(
            pill,
            LayoutParams(LayoutParams.WRAP_CONTENT, (40 * density).roundToInt(), Gravity.TOP or Gravity.CENTER_HORIZONTAL)
                .apply { topMargin = topInset + (16 * density).roundToInt() },
        )
    }

    /** Whether the finger (screen coordinates) is over the Remove pill, with some room around it. */
    fun isOverRemove(rawX: Float, rawY: Float): Boolean {
        if (pill.width == 0) return false
        val location = IntArray(2)
        pill.getLocationOnScreen(location)
        val slack = (24 * density).roundToInt()
        return Rect(location[0] - slack, location[1] - slack, location[0] + pill.width + slack, location[1] + pill.height + slack)
            .contains(rawX.roundToInt(), rawY.roundToInt())
    }

    fun setRemoveHovered(hovered: Boolean) {
        pillBackground.setColor(if (hovered) 0xE6E5322D.toInt() else 0x4D000000)
    }

    /** The cells it would land in (drag layer pixels), or null if it can't be dropped here. */
    fun showTarget(rect: RectF?, cornerRadius: Float) {
        target = rect
        radius = cornerRadius
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val r = target ?: return
        canvas.drawRoundRect(r, radius, radius, fill)
        canvas.drawRoundRect(r, radius, radius, outline)
    }
}
