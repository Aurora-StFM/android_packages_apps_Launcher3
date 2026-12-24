/*
 * SPDX-FileCopyrightText: 2026 The SomethingOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.launcher3.somethingos

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.Launcher
import com.android.launcher3.util.Themes
import com.android.launcher3.views.BaseDragLayer
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Editing one widget in the widget area ([SomethingWidgetArea]), like Launcher3's widget resize
 * frame: an outline with a handle on each side the widget can be resized in, and a pop-up with
 * Remove and, for widgets with a set-up screen, Settings. Touching anywhere else closes it.
 *
 * It's a floating view in the drag layer, so it gets touches before the home screen. It covers
 * the drag layer and draws the frame where the widget is; cells here are in this orientation
 * (the area converts to and from its portrait cells).
 */
class SomethingAreaEditFrame(
    context: Context,
    private val launcher: Launcher,
    /** The area's top left in the drag layer. */
    private val areaOrigin: Point2,
    private val pitch: Int,
    private val side: Int,
    private val gap: Int,
    private val columns: Int,
    private val rows: Int,
    /** The widget's cells: left, top, right and bottom (exclusive). */
    start: Rect,
    private val minCells: Point2,
    private val resizeX: Boolean,
    private val resizeY: Boolean,
    /** Whether the widget fits in these cells (no other widget there). */
    private val isFree: (Rect) -> Boolean,
    private val onResize: (Rect) -> Unit,
    private val onRemove: () -> Unit,
    private val onSettings: (() -> Unit)?,
) : AbstractFloatingView(context, null) {

    /** A pair of ints (android.graphics.Point is mutable). */
    data class Point2(val x: Int, val y: Int)

    private val cells = Rect(start)
    private val density = resources.displayMetrics.density
    private val handleRadius = 8 * density
    private val handleTouch = 24 * density
    private val accent = Themes.getColorAccent(context)
    private val outlinePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2 * density
            color = accent
        }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
    private val menu: LinearLayout

    // Resizing: which side is being dragged, where the drag started and the cells then
    private var dragging = HANDLE_NONE
    private var downX = 0f
    private var downY = 0f
    private val downCells = Rect()

    init {
        setWillNotDraw(false)
        val holder = FrameLayout(context)
        addView(holder, LinearLayout.LayoutParams(MATCH, MATCH))
        menu = buildMenu()
        holder.addView(menu, FrameLayout.LayoutParams(WRAP, WRAP))
    }

    private fun buildMenu(): LinearLayout {
        val pad = (12 * density).roundToInt()
        val row = LinearLayout(context)
        row.orientation = LinearLayout.HORIZONTAL
        row.background =
            GradientDrawable().apply {
                cornerRadius = 24 * density
                setColor(Themes.getColorBackgroundFloating(context))
            }
        row.elevation = 4 * density
        fun item(text: CharSequence, action: () -> Unit) {
            val view = TextView(context)
            view.text = text
            view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            view.setTextColor(Themes.getAttrColor(context, android.R.attr.textColorPrimary))
            view.gravity = Gravity.CENTER
            view.setPadding(pad + pad / 2, pad, pad + pad / 2, pad)
            view.setOnClickListener {
                close(false)
                action()
            }
            row.addView(view)
        }
        item(context.getString(com.android.launcher3.R.string.remove_drop_target_label), onRemove)
        onSettings?.let { item(context.getString(com.android.launcher3.R.string.somethingos_widget_settings), it) }
        return row
    }

    /** Adds this to the launcher's drag layer, over everything. */
    fun open() {
        // Like Launcher3's own frame: one editor (or pop-up, folder) at a time
        AbstractFloatingView.closeAllOpenViews(launcher, false)
        val dragLayer = launcher.dragLayer
        val lp = BaseDragLayer.LayoutParams(MATCH, MATCH)
        lp.ignoreInsets = true
        dragLayer.addView(this, lp)
        mIsOpen = true
        post { placeMenu() }
    }

    override fun handleClose(animate: Boolean) {
        (parent as? ViewGroup)?.removeView(this)
    }

    override fun isOfType(type: Int): Boolean = (type and TYPE_WIDGET_RESIZE_FRAME) != 0

    // ---- Geometry ----------------------------------------------------------------------------

    /** [c] in pixels in the drag layer. */
    private fun pixels(c: Rect): RectF {
        val left = areaOrigin.x + c.left * pitch
        val top = areaOrigin.y + c.top * pitch
        return RectF(
            left.toFloat(),
            top.toFloat(),
            (left + c.width() * side + (c.width() - 1) * gap).toFloat(),
            (top + c.height() * side + (c.height() - 1) * gap).toFloat(),
        )
    }

    private fun handles(r: RectF): List<Triple<Int, Float, Float>> = buildList {
        if (resizeX) {
            add(Triple(HANDLE_LEFT, r.left, r.centerY()))
            add(Triple(HANDLE_RIGHT, r.right, r.centerY()))
        }
        if (resizeY) {
            add(Triple(HANDLE_TOP, r.centerX(), r.top))
            add(Triple(HANDLE_BOTTOM, r.centerX(), r.bottom))
        }
    }

    /** The pop-up above the widget, or below it if there's no room above. */
    private fun placeMenu() {
        val r = pixels(cells)
        val margin = 12 * density
        val w = menu.width.takeIf { it > 0 } ?: menu.measuredWidth
        val h = menu.height.takeIf { it > 0 } ?: menu.measuredHeight
        var top = r.top - margin - h
        if (top < 0) top = r.bottom + margin
        val left = (r.centerX() - w / 2f).coerceIn(0f, (width - w).toFloat().coerceAtLeast(0f))
        menu.translationX = left
        menu.translationY = top
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val r = pixels(cells)
        val corner = 16 * density
        canvas.drawRoundRect(r, corner, corner, outlinePaint)
        for ((_, x, y) in handles(r)) canvas.drawCircle(x, y, handleRadius, handlePaint)
    }

    // ---- Touch -------------------------------------------------------------------------------

    override fun onControllerInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.action != MotionEvent.ACTION_DOWN) return dragging != HANDLE_NONE
        // A handle: resize
        val r = pixels(cells)
        val hit = handles(r).minByOrNull { (_, x, y) -> hypot(ev.x - x, ev.y - y) }
        if (hit != null && hypot(ev.x - hit.second, ev.y - hit.third) <= handleTouch) {
            dragging = hit.first
            downX = ev.x
            downY = ev.y
            downCells.set(cells)
            return true
        }
        // The pop-up: let its buttons get the tap
        val menuRect =
            RectF(
                menu.translationX,
                menu.translationY,
                menu.translationX + menu.width,
                menu.translationY + menu.height,
            )
        if (menuRect.contains(ev.x, ev.y)) return false
        // Anywhere else closes the editor, and the touch goes on to what's underneath
        close(false)
        return false
    }

    override fun onControllerTouchEvent(ev: MotionEvent): Boolean {
        if (dragging == HANDLE_NONE) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val dx = ((ev.x - downX) / pitch).roundToInt()
                val dy = ((ev.y - downY) / pitch).roundToInt()
                val next = Rect(downCells)
                when (dragging) {
                    HANDLE_LEFT -> next.left = (downCells.left + dx).coerceIn(0, downCells.right - minCells.x)
                    HANDLE_RIGHT -> next.right = (downCells.right + dx).coerceIn(downCells.left + minCells.x, columns)
                    HANDLE_TOP -> next.top = (downCells.top + dy).coerceIn(0, downCells.bottom - minCells.y)
                    HANDLE_BOTTOM -> next.bottom = (downCells.bottom + dy).coerceIn(downCells.top + minCells.y, rows)
                }
                // Only to free cells; otherwise it stays at the last size that fitted
                if (next != cells && isFree(next)) {
                    cells.set(next)
                    invalidate()
                    placeMenu()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = HANDLE_NONE
                if (cells != downCells) onResize(Rect(cells))
            }
        }
        return true
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean = false

    companion object {
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        private const val HANDLE_NONE = 0
        private const val HANDLE_LEFT = 1
        private const val HANDLE_RIGHT = 2
        private const val HANDLE_TOP = 3
        private const val HANDLE_BOTTOM = 4
    }
}
