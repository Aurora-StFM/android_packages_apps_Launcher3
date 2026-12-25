/*
 * SPDX-FileCopyrightText: 2026 The SomethingOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.launcher3.somethingos

import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewGroup
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.Launcher
import com.android.launcher3.R
import com.android.launcher3.util.Themes
import com.android.launcher3.views.BaseDragLayer
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Resizing a widget in the widget area ([SomethingWidgetArea]), drawn and handled like Launcher3's
 * own widget resize frame on the home grid: the same outline and handles (Launcher3's
 * `widget_resize_frame` and `ic_widget_resize_handle`, in the workspace accent colour), and the
 * widget resizes live, a whole cell at a time, as a handle is dragged. Touching anywhere else
 * closes it. Remove and Settings are in the long-press pop-up, as on the grid.
 *
 * It's a floating view in the drag layer, so it gets touches before the home screen. Cells here
 * are in this orientation (the area converts to and from its portrait cells).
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
) : AbstractFloatingView(context, null) {

    /** A pair of ints (android.graphics.Point is mutable). */
    data class Point2(val x: Int, val y: Int)

    private val cells = Rect(start)
    private val density = resources.displayMetrics.density
    /** Handles are easy to grab: a finger within this distance takes one. */
    private val handleTouch = 32 * density
    private val accent = Themes.getAttrColor(context, R.attr.workspaceAccentColor)
    private val frame: Drawable? = context.getDrawable(R.drawable.widget_resize_frame)?.mutate()
    private val handle: Drawable? =
        context.getDrawable(R.drawable.ic_widget_resize_handle)?.mutate()?.apply { setTint(accent) }
    private val framePadding = resources.getDimensionPixelSize(R.dimen.resize_frame_margin)

    // Resizing: which side is being dragged, where the drag started and the cells then
    private var dragging = HANDLE_NONE
    private var downX = 0f
    private var downY = 0f
    private val downCells = Rect()

    init {
        setWillNotDraw(false)
    }

    /** Adds this to the launcher's drag layer, over everything. */
    fun open() {
        AbstractFloatingView.closeOpenViews(launcher, false, TYPE_WIDGET_RESIZE_FRAME)
        val lp = BaseDragLayer.LayoutParams(MATCH, MATCH)
        lp.ignoreInsets = true
        launcher.dragLayer.addView(this, lp)
        mIsOpen = true
    }

    override fun handleClose(animate: Boolean) {
        mIsOpen = false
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

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val r = pixels(cells)
        frame?.apply {
            setBounds(
                (r.left - framePadding).roundToInt(),
                (r.top - framePadding).roundToInt(),
                (r.right + framePadding).roundToInt(),
                (r.bottom + framePadding).roundToInt(),
            )
            draw(canvas)
        }
        val h = handle ?: return
        val hw = h.intrinsicWidth.takeIf { it > 0 } ?: (24 * density).roundToInt()
        val hh = h.intrinsicHeight.takeIf { it > 0 } ?: hw
        for ((_, x, y) in handles(r)) {
            h.setBounds((x - hw / 2f).roundToInt(), (y - hh / 2f).roundToInt(), (x + hw / 2f).roundToInt(), (y + hh / 2f).roundToInt())
            h.draw(canvas)
        }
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
        // Anywhere else closes the frame, and the touch goes on to what's underneath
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
                // Only to free cells; otherwise it stays at the last size that fitted. The widget
                // follows straight away, as on the grid.
                if (next != cells && isFree(next)) {
                    cells.set(next)
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onResize(Rect(cells))
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragging = HANDLE_NONE
        }
        return true
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean = false

    companion object {
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val HANDLE_NONE = 0
        private const val HANDLE_LEFT = 1
        private const val HANDLE_RIGHT = 2
        private const val HANDLE_TOP = 3
        private const val HANDLE_BOTTOM = 4
    }
}
