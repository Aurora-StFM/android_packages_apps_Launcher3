/*
 * SPDX-FileCopyrightText: 2026 The SomethingOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.launcher3.somethingos

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Bundle
import android.util.AttributeSet
import android.util.Log
import android.util.SizeF
import android.view.Gravity
import android.view.MotionEvent
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.CheckLongPressHelper
import com.android.launcher3.DeviceProfile
import com.android.launcher3.InsettableFrameLayout
import com.android.launcher3.Insettable
import com.android.launcher3.Launcher
import com.android.launcher3.R
import com.android.launcher3.popup.PopupCategory
import com.android.launcher3.popup.PopupContainer
import com.android.launcher3.popup.PopupData

/**
 * The widget area beside SomethingOS's square home grid on tablets (docs/design/home-screen.md
 * in the vendor repo): 10 cells the size of the grid's, 5 x 2 above the grid in portrait and
 * 2 x 5 to its left in landscape, the same on every home screen page, for any app's widgets.
 *
 * - Long-press the empty area to add a widget (Android's widget picker). Long-press a widget
 *   and drag to move it; let go without moving to edit it ([SomethingAreaEditFrame]: resize
 *   handles, Remove, Settings), like widgets on the home grid.
 * - Widgets are saved in portrait cells (column 0-4, row 0-1); landscape swaps rows and
 *   columns, so a 2 x 1 widget becomes 1 x 2 there and the arrangement is kept.
 * - It has its own widget host ([HOST_ID]): the launcher deletes widget ids its own host has
 *   that aren't on the workspace.
 * - It follows the workspace: placed from the workspace's position, and faded with it (all
 *   apps, overview).
 *
 * Only shown with the square grid ([SomethingSquareGrid]); otherwise it's gone.
 */
class SomethingWidgetArea
@JvmOverloads
constructor(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs), Insettable {

    private val launcher: Launcher? =
        try {
            Launcher.getLauncher(context)
        } catch (e: RuntimeException) {
            null
        }
    private val manager: AppWidgetManager? = AppWidgetManager.getInstance(context)
    private val host = AppWidgetHost(context.applicationContext, HOST_ID)
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private var listening = false
    private var pendingId = AppWidgetManager.INVALID_APPWIDGET_ID

    /** One placed widget, in portrait cells. */
    private data class Item(val id: Int, val x: Int, val y: Int, val w: Int, val h: Int)

    private var items: List<Item> = load()
    private var side = 0
    private var gap = 0
    private var landscape = false

    private val longPress = CheckLongPressHelper(this) { addWidget(); true }

    private val layoutListener =
        View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> post { place() } }

    init {
        clipChildren = false
        clipToPadding = false
    }

    override fun setInsets(insets: Rect) {
        // Placed from the workspace's position, which already has the insets
        post { place() }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        try {
            host.startListening()
            listening = true
        } catch (e: RuntimeException) {
            Log.w(TAG, "Couldn't start the widget host", e)
        }
        launcher?.workspace?.addOnLayoutChangeListener(layoutListener)
        viewTreeObserver.addOnPreDrawListener(followWorkspace)
        post { place() }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        launcher?.workspace?.removeOnLayoutChangeListener(layoutListener)
        viewTreeObserver.removeOnPreDrawListener(followWorkspace)
        if (listening) {
            try {
                host.stopListening()
            } catch (e: RuntimeException) {
                // Nothing to do
            }
            listening = false
        }
    }

    /** Fades with the workspace (all apps, overview, app launches). */
    private val followWorkspace = android.view.ViewTreeObserver.OnPreDrawListener {
        val workspace = launcher?.workspace
        if (workspace != null && visibility != GONE) {
            alpha = workspace.alpha
            visibility = if (workspace.visibility == VISIBLE) VISIBLE else INVISIBLE
        }
        true
    }

    // ---- Placement --------------------------------------------------------------------------

    /** Puts the area beside the grid and lays out its widgets. */
    private fun place() {
        val launcher = launcher ?: return
        val dp = launcher.deviceProfile
        if (!SomethingSquareGrid.applies(launcher.deviceProfile.inv, dp.deviceProperties)) {
            visibility = GONE
            return
        }
        val profile = dp.workspaceProfile
        side = profile.cellSize.x
        gap = maxOf(profile.cellLayoutBorderSpacePx.x, profile.cellLayoutBorderSpacePx.y)
        landscape = dp.deviceProperties.isLandscape
        if (side <= 0) return

        // The grid in the drag layer, this view's parent (shared with the app drawer card)
        val grid = SomethingDrawerCard.gridInDragLayer(launcher) ?: return
        val gridLeft = grid.left
        val gridTop = grid.top
        val gridSize = SomethingSquareGrid.COLUMNS * side + (SomethingSquareGrid.COLUMNS - 1) * gap
        val depth = SomethingSquareGrid.AREA_CELLS * side + (SomethingSquareGrid.AREA_CELLS - 1) * gap
        val toGrid = SomethingSquareGrid.AREA_GAP * gap

        val lp = (layoutParams as? FrameLayout.LayoutParams) ?: return
        val width = if (landscape) depth else gridSize
        val height = if (landscape) gridSize else depth
        val left = if (landscape) gridLeft - toGrid - depth else gridLeft
        val top = if (landscape) gridTop else gridTop - toGrid - depth
        // Only when something changed: setting the layout params lays out the parent again,
        // which would call this again
        if (lp.width != width || lp.height != height || lp.leftMargin != left ||
            lp.topMargin != top || lp.gravity != (Gravity.TOP or Gravity.START)
        ) {
            lp.gravity = Gravity.TOP or Gravity.START
            lp.width = width
            lp.height = height
            lp.leftMargin = left
            lp.topMargin = top
            lp.rightMargin = 0
            lp.bottomMargin = 0
            layoutParams = lp
        }
        if (visibility == GONE) visibility = VISIBLE
        layoutWidgets()
    }

    /** Portrait cells to this orientation's: landscape swaps columns and rows. */
    private fun cellRect(item: Item): Rect {
        val (x, y, w, h) =
            if (landscape) listOf(item.y, item.x, item.h, item.w) else listOf(item.x, item.y, item.w, item.h)
        val left = x * (side + gap)
        val top = y * (side + gap)
        return Rect(left, top, left + w * side + (w - 1) * gap, top + h * side + (h - 1) * gap)
    }

    private fun layoutWidgets() {
        val wanted = items.map { it.id }.toSet()
        // Drop views of removed widgets
        for (i in childCount - 1 downTo 0) {
            val child = getChildAt(i)
            if ((child.tag as? Int) !in wanted) removeViewAt(i)
        }
        val density = resources.displayMetrics.density
        for (item in items) {
            val rect = cellRect(item)
            val container =
                (0 until childCount).map { getChildAt(it) }.firstOrNull { it.tag == item.id }
                    as? WidgetContainer ?: createContainer(item) ?: continue
            val lp = FrameLayout.LayoutParams(rect.width(), rect.height())
            lp.leftMargin = rect.left
            lp.topMargin = rect.top
            container.layoutParams = lp
            container.hostView?.let { view ->
                view.setPadding(0, 0, 0, 0)
                // updateAppWidgetSize takes Android's default widget padding off; add it back
                val padding = AppWidgetHostView.getDefaultPaddingForWidget(context, null, null)
                view.updateAppWidgetSize(
                    Bundle(),
                    listOf(
                        SizeF(
                            (rect.width() + padding.left + padding.right) / density,
                            (rect.height() + padding.top + padding.bottom) / density,
                        )
                    ),
                )
            }
        }
    }

    private fun createContainer(item: Item): WidgetContainer? {
        val info =
            try {
                manager?.getAppWidgetInfo(item.id)
            } catch (e: RuntimeException) {
                null
            } ?: return null
        val view =
            try {
                host.createView(context, item.id, info)
            } catch (e: RuntimeException) {
                Log.w(TAG, "Couldn't show widget ${item.id}", e)
                return null
            }
        val container = WidgetContainer(context, view, item.id, this)
        container.tag = item.id
        addView(container)
        return container
    }

    /**
     * A widget; taps still reach it. Long-press lifts it: drag to move it, or let go without
     * moving to edit it.
     */
    private class WidgetContainer(
        context: Context,
        val hostView: AppWidgetHostView?,
        private val id: Int,
        private val area: SomethingWidgetArea,
    ) : FrameLayout(context) {
        private val helper = CheckLongPressHelper(this) { lift(); true }
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private var downX = 0f
        private var downY = 0f
        private var lifted = false
        private var moving = false
        // The wallpaper blur behind the widget's shape, in Translucent
        private val frost = SomethingWidgetFrost(this)

        override fun dispatchDraw(canvas: Canvas) {
            frost.draw(canvas, hostView)
            super.dispatchDraw(canvas)
        }

        init {
            hostView?.let {
                addView(it, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
        }

        private fun lift() {
            lifted = true
            moving = false
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            // Keep the home screen's swipes (all apps, pages) from taking the drag
            parent?.requestDisallowInterceptTouchEvent(true)
            animate().scaleX(LIFT).scaleY(LIFT).setDuration(150).start()
            bringToFront()
            // As on the home grid: the widget's pop-up straight away; dragging closes it
            area.showMenu(id, this)
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                downX = ev.rawX
                downY = ev.rawY
                lifted = false
            }
            helper.onTouchEvent(ev)
            return helper.hasPerformedLongPress()
        }

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            helper.onTouchEvent(ev)
            if (!lifted) return true
            val dx = ev.rawX - downX
            val dy = ev.rawY - downY
            when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    if (!moving && Math.hypot(dx.toDouble(), dy.toDouble()) > slop) {
                        moving = true
                        area.startDrag()
                    }
                    if (moving) {
                        translationX = dx
                        translationY = dy
                        area.dragMoved(id, this, ev.rawX, ev.rawY)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    lifted = false
                    animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(150).start()
                    if (moving) {
                        moving = false
                        area.endDrag(id, this, ev.rawX, ev.rawY, ev.actionMasked == MotionEvent.ACTION_UP)
                    }
                    // Let go without moving: the pop-up stays open
                }
            }
            return true
        }
    }

    // ---- Adding and removing ----------------------------------------------------------------

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        // Long-press on the empty area adds a widget
        longPress.onTouchEvent(ev)
        return true
    }

    /** Opens SomethingOS's widget picker (the same as the home screen's) for the area. */
    private fun addWidget() {
        val launcher = launcher ?: return
        SomethingWidgetPicker.show(launcher) { option -> addFromPicker(option) }
    }

    /** The size picked for the widget being added, in portrait cells. */
    private var pendingSpan: Pair<Int, Int>? = null

    /**
     * Adds the widget picked in [SomethingWidgetPicker]: binds it (asking for permission if the
     * system wants it), opens its set-up screen if it has one, then places it at the picked size.
     */
    private fun addFromPicker(option: SomethingWidgetCatalog.Option) {
        val launcher = launcher ?: return
        val id =
            try {
                host.allocateAppWidgetId()
            } catch (e: RuntimeException) {
                Log.w(TAG, "Couldn't get a widget id", e)
                return
            }
        pendingId = id
        pendingSpan = option.spanX to option.spanY
        val bound =
            try {
                manager?.bindAppWidgetIdIfAllowed(id, option.info.profile, option.info.provider, null) == true
            } catch (e: RuntimeException) {
                false
            }
        if (bound) {
            afterBind(id)
            return
        }
        val ask =
            Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, option.info.provider)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, option.info.profile)
        try {
            launcher.startActivityForResult(ask, REQUEST_BIND)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Couldn't ask to bind the widget", e)
            cancelPending(id)
        }
    }

    /** A bound widget: its set-up screen first, if it has one, then into the area. */
    private fun afterBind(id: Int) {
        val launcher = launcher ?: return
        val info = manager?.getAppWidgetInfo(id)
        if (info == null) {
            cancelPending(id)
            return
        }
        if (info.configure != null) {
            try {
                host.startAppWidgetConfigureActivityForResult(launcher, id, 0, REQUEST_CONFIGURE, null)
                return
            } catch (e: RuntimeException) {
                Log.w(TAG, "Couldn't open the widget's set-up screen", e)
            }
        }
        placeNew(id, info)
    }

    private fun placeNew(id: Int, info: android.appwidget.AppWidgetProviderInfo) {
        val (w, h) = pendingSpan ?: (info.targetCellWidth to info.targetCellHeight)
        place(id, w.coerceIn(1, SomethingSquareGrid.COLUMNS), h.coerceIn(1, SomethingSquareGrid.AREA_CELLS))
        pendingSpan = null
        pendingId = AppWidgetManager.INVALID_APPWIDGET_ID
    }

    private fun cancelPending(id: Int) {
        if (id != AppWidgetManager.INVALID_APPWIDGET_ID) {
            try {
                host.deleteAppWidgetId(id)
            } catch (e: RuntimeException) {
                // Already gone
            }
        }
        pendingSpan = null
        pendingId = AppWidgetManager.INVALID_APPWIDGET_ID
    }

    /** The launcher passes results here first; returns true if it was ours. */
    fun handleActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        // A changed set-up: the widget updates itself
        if (requestCode == REQUEST_RECONFIGURE) return true
        if (requestCode != REQUEST_PICK && requestCode != REQUEST_CONFIGURE && requestCode != REQUEST_BIND) {
            return false
        }
        val id =
            data?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pendingId) ?: pendingId
        if (resultCode != android.app.Activity.RESULT_OK || id == AppWidgetManager.INVALID_APPWIDGET_ID) {
            cancelPending(id)
            return true
        }
        when (requestCode) {
            REQUEST_BIND, REQUEST_PICK -> afterBind(id)
            REQUEST_CONFIGURE -> {
                val info = manager?.getAppWidgetInfo(id)
                if (info == null) cancelPending(id) else placeNew(id, info)
            }
        }
        return true
    }

    /** Places a new widget at the first free spot (portrait cells), shrinking it if needed. */
    private fun place(id: Int, width: Int, height: Int) {
        for ((w, h) in listOf(width to height, minOf(width, 2) to height, 1 to 1)) {
            for (y in 0..(SomethingSquareGrid.AREA_CELLS - h)) {
                for (x in 0..(SomethingSquareGrid.COLUMNS - w)) {
                    if (items.none { overlaps(it, x, y, w, h) }) {
                        items = items + Item(id, x, y, w, h)
                        save()
                        place()
                        return
                    }
                }
            }
        }
        // No room: let it go
        host.deleteAppWidgetId(id)
        android.widget.Toast.makeText(context, R.string.out_of_space, android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun overlaps(item: Item, x: Int, y: Int, w: Int, h: Int) =
        x < item.x + item.w && item.x < x + w && y < item.y + item.h && item.y < y + h

    // ---- Editing ----------------------------------------------------------------------------

    /** Cells across and down in this orientation. */
    private val orientedColumns
        get() = if (landscape) SomethingSquareGrid.AREA_CELLS else SomethingSquareGrid.COLUMNS
    private val orientedRows
        get() = if (landscape) SomethingSquareGrid.COLUMNS else SomethingSquareGrid.AREA_CELLS

    /** [item]'s cells in this orientation, as left, top, right, bottom. */
    private fun oriented(item: Item): Rect =
        if (landscape) Rect(item.y, item.x, item.y + item.h, item.x + item.w)
        else Rect(item.x, item.y, item.x + item.w, item.y + item.h)

    /** Cells in this orientation back to a portrait item. */
    private fun portrait(id: Int, c: Rect): Item =
        if (landscape) Item(id, c.top, c.left, c.height(), c.width())
        else Item(id, c.left, c.top, c.width(), c.height())

    /** Whether [c] (this orientation) is inside the area and clear of other widgets. */
    private fun isFree(id: Int, c: Rect): Boolean {
        if (c.left < 0 || c.top < 0 || c.right > orientedColumns || c.bottom > orientedRows) return false
        val wanted = portrait(id, c)
        return items.none { it.id != id && overlaps(it, wanted.x, wanted.y, wanted.w, wanted.h) }
    }

    private fun update(id: Int, c: Rect) {
        items = items.map { if (it.id == id) portrait(id, c) else it }
        save()
        layoutWidgets()
    }

    /** The cells a dragged widget would land in (this orientation), or null if they're taken. */
    private fun dropTarget(id: Int, view: View): Rect? {
        val item = items.firstOrNull { it.id == id } ?: return null
        val pitch = side + gap
        if (pitch <= 0) return null
        val now = oriented(item)
        val lp = view.layoutParams as FrameLayout.LayoutParams
        val left = Math.round((lp.leftMargin + view.translationX) / pitch)
            .coerceIn(0, orientedColumns - now.width())
        val top = Math.round((lp.topMargin + view.translationY) / pitch)
            .coerceIn(0, orientedRows - now.height())
        val target = Rect(left, top, left + now.width(), top + now.height())
        return if (target == now || isFree(id, target)) target else null
    }

    /** A dragged widget let go: to the cells it would land in, or back where it was. */
    private fun drop(id: Int, view: View) {
        val item = items.firstOrNull { it.id == id }
        val target = dropTarget(id, view)
        if (item != null && target != null && target != oriented(item)) {
            // Keep it where the finger left it, then slide into its new cells
            val lp = view.layoutParams as FrameLayout.LayoutParams
            val oldLeft = lp.leftMargin + view.translationX
            val oldTop = lp.topMargin + view.translationY
            update(id, target)
            val newLp = view.layoutParams as FrameLayout.LayoutParams
            view.translationX = oldLeft - newLp.leftMargin
            view.translationY = oldTop - newLp.topMargin
        }
        view.animate().translationX(0f).translationY(0f).setDuration(150).start()
    }

    // ---- Dragging: like the home grid, an outline where it would land and a Remove target ----

    private var dragOverlay: SomethingAreaDragOverlay? = null

    private fun startDrag() {
        val launcher = launcher ?: return
        AbstractFloatingView.closeOpenViews(launcher, false, AbstractFloatingView.TYPE_ACTION_POPUP)
        dragOverlay?.let { launcher.dragLayer.removeView(it) }
        val overlay = SomethingAreaDragOverlay(context, launcher.deviceProfile.insets.top)
        val lp = com.android.launcher3.views.BaseDragLayer.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        lp.ignoreInsets = true
        launcher.dragLayer.addView(overlay, lp)
        dragOverlay = overlay
    }

    private fun dragMoved(id: Int, view: View, rawX: Float, rawY: Float) {
        val overlay = dragOverlay ?: return
        val overRemove = overlay.isOverRemove(rawX, rawY)
        overlay.setRemoveHovered(overRemove)
        view.alpha = if (overRemove) 0.5f else 1f
        val target = if (overRemove) null else dropTarget(id, view)
        overlay.showTarget(target?.let { pixelsInParent(it) }, cornerRadius(view))
    }

    private fun endDrag(id: Int, view: View, rawX: Float, rawY: Float, released: Boolean) {
        val overlay = dragOverlay
        val remove = released && overlay?.isOverRemove(rawX, rawY) == true
        overlay?.let { launcher?.dragLayer?.removeView(it) }
        dragOverlay = null
        if (remove) {
            remove(id)
        } else {
            drop(id, view)
        }
    }

    /** [c] (this orientation's cells) in pixels in this view's parent, the drag layer. */
    private fun pixelsInParent(c: Rect): android.graphics.RectF {
        val x0 = this.left + translationX + c.left * (side + gap)
        val y0 = this.top + translationY + c.top * (side + gap)
        return android.graphics.RectF(
            x0,
            y0,
            x0 + c.width() * side + (c.width() - 1) * gap,
            y0 + c.height() * side + (c.height() - 1) * gap,
        )
    }

    private fun cornerRadius(view: View): Float =
        resources.getDimension(android.R.dimen.system_app_widget_background_radius)
            .coerceAtMost(minOf(view.width, view.height) / 2f)

    // ---- The long-press pop-up (Launcher3's, as for widgets on the home grid) ----------------

    private fun showMenu(id: Int, view: View) {
        val launcher = launcher ?: return
        val info =
            try {
                manager?.getAppWidgetInfo(id)
            } catch (e: RuntimeException) {
                null
            }
        val sizes =
            info?.let { SomethingWidgetCatalog.ownSizes(context, it) }.orEmpty()
        val menu = buildList<PopupData> {
            add(
                PopupData(R.drawable.ic_remove_no_shadow, R.string.remove_drop_target_label, PopupCategory.SYSTEM_SHORTCUT) { _, _, _ ->
                    // Not the list's own remove(): this is inside buildList
                    this@SomethingWidgetArea.remove(id)
                }
            )
            if (info?.configure != null) {
                add(
                    PopupData(R.drawable.ic_setting, R.string.widget_settings, PopupCategory.SYSTEM_SHORTCUT) { _, _, _ ->
                        reconfigure(id)
                    }
                )
            }
            if (sizes.size > 1) {
                add(
                    PopupData(R.drawable.ic_widget, R.string.somethingos_widget_change_size, PopupCategory.SYSTEM_SHORTCUT) { _, _, _ ->
                        changeSize(id, sizes)
                    }
                )
            } else if ((info?.resizeMode ?: 0) != android.appwidget.AppWidgetProviderInfo.RESIZE_NONE) {
                add(
                    PopupData(R.drawable.ic_widget, R.string.somethingos_widget_resize, PopupCategory.SYSTEM_SHORTCUT) { _, _, _ ->
                        edit(id)
                    }
                )
            }
        }
        PopupContainer.showForMenuItems(launcher, view, menu)
    }

    /** SomethingOS's own widgets come in sizes: pick another one, as in the picker. */
    private fun changeSize(id: Int, sizes: List<SomethingWidgetCatalog.Option>) {
        val launcher = launcher ?: return
        val item = items.firstOrNull { it.id == id } ?: return
        val start = sizes.indexOfFirst { it.spanX == item.w && it.spanY == item.h }.coerceAtLeast(0)
        SomethingWidgetDetailSheet(launcher, sizes.first().label, sizes, start) { option ->
            resizeTo(id, option.spanX, option.spanY)
        }
            .open()
    }

    /** Gives a widget another size (portrait cells): in place if it fits, else anywhere free. */
    private fun resizeTo(id: Int, w: Int, h: Int) {
        val item = items.firstOrNull { it.id == id } ?: return
        if (w == item.w && h == item.h) return
        val others = items.filter { it.id != id }
        fun fits(x: Int, y: Int) =
            x >= 0 && y >= 0 && x + w <= SomethingSquareGrid.COLUMNS &&
                y + h <= SomethingSquareGrid.AREA_CELLS && others.none { overlaps(it, x, y, w, h) }
        val spot =
            if (fits(item.x, item.y)) item.x to item.y
            else
                (0..(SomethingSquareGrid.AREA_CELLS - h)).asSequence()
                    .flatMap { y -> (0..(SomethingSquareGrid.COLUMNS - w)).asSequence().map { x -> x to y } }
                    .firstOrNull { (x, y) -> fits(x, y) }
        if (spot == null) {
            android.widget.Toast.makeText(context, R.string.out_of_space, android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        items = items.map { if (it.id == id) Item(id, spot.first, spot.second, w, h) else it }
        save()
        layoutWidgets()
    }

    /** Opens the resize frame on a widget (from the pop-up's Resize). */
    private fun edit(id: Int) {
        val launcher = launcher ?: return
        val item = items.firstOrNull { it.id == id } ?: return
        val info =
            try {
                manager?.getAppWidgetInfo(id)
            } catch (e: RuntimeException) {
                null
            }
        val pitch = side + gap
        // The widget's smallest size, in cells (its minimum resize size, in pixels)
        fun minCells(px: Int) = if (px <= 0) 1 else ((px + gap + pitch - 1) / pitch).coerceAtLeast(1)
        val minW = minCells(info?.minResizeWidth ?: 0)
        val minH = minCells(info?.minResizeHeight ?: 0)
        val mode = info?.resizeMode ?: 0
        val now = oriented(item)
        SomethingAreaEditFrame(
                context,
                launcher,
                SomethingAreaEditFrame.Point2(left, top),
                pitch,
                side,
                gap,
                orientedColumns,
                orientedRows,
                now,
                SomethingAreaEditFrame.Point2(minW.coerceAtMost(now.width()), minH.coerceAtMost(now.height())),
                resizeX = (mode and android.appwidget.AppWidgetProviderInfo.RESIZE_HORIZONTAL) != 0,
                resizeY = (mode and android.appwidget.AppWidgetProviderInfo.RESIZE_VERTICAL) != 0,
                isFree = { c -> isFree(id, c) },
                onResize = { c -> update(id, c) },
            )
            .open()
    }

    private fun remove(id: Int) {
        items = items.filter { it.id != id }
        save()
        try {
            host.deleteAppWidgetId(id)
        } catch (e: RuntimeException) {
            // Already gone
        }
        place()
    }

    /** The widget's set-up screen again. */
    private fun reconfigure(id: Int) {
        val launcher = launcher ?: return
        try {
            host.startAppWidgetConfigureActivityForResult(launcher, id, 0, REQUEST_RECONFIGURE, null)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Couldn't open the widget's set-up screen", e)
        }
    }

    // ---- Storage -----------------------------------------------------------------------------

    private fun load(): List<Item> = loadItems(prefs)

    private fun save() {
        prefs.edit()
            .putString(KEY_ITEMS, items.joinToString(";") { "${it.id},${it.x},${it.y},${it.w},${it.h}" })
            .apply()
    }

    companion object {
        private fun loadItems(prefs: android.content.SharedPreferences): List<Item> =
            prefs.getString(KEY_ITEMS, "").orEmpty().split(';').mapNotNull { entry ->
                val parts = entry.split(',').map { it.toIntOrNull() }
                if (parts.size != 5 || parts.any { it == null }) null
                else Item(parts[0]!!, parts[1]!!, parts[2]!!, parts[3]!!, parts[4]!!)
            }

        /**
         * The widget area in Wallpaper & style's home screen preview (LauncherPreviewRenderer):
         * the same widgets in the same cells, above the grid in portrait or beside it in
         * landscape, not interactive. [root] is the preview's root and [grid] its first page;
         * the area follows the page's layout. Does nothing without the square grid.
         */
        @JvmStatic
        fun addPreview(context: Context, dp: DeviceProfile, root: ViewGroup, grid: View) {
            if (!SomethingSquareGrid.applies(dp.inv, dp.deviceProperties)) return
            val items =
                loadItems(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE))
            if (items.isEmpty()) return
            val profile = dp.workspaceProfile
            val side = profile.cellSize.x
            val gap = maxOf(profile.cellLayoutBorderSpacePx.x, profile.cellLayoutBorderSpacePx.y)
            if (side <= 0) return
            val landscape = dp.deviceProperties.isLandscape
            val manager = AppWidgetManager.getInstance(context) ?: return
            // Not listening: the preview is a snapshot, and the real area's host listens
            val host = AppWidgetHost(context.applicationContext, HOST_ID)
            val area = FrameLayout(context)
            area.clipChildren = false
            val density = context.resources.displayMetrics.density
            val padding = AppWidgetHostView.getDefaultPaddingForWidget(context, null, null)
            for (item in items) {
                val (x, y, w, h) =
                    if (landscape) listOf(item.y, item.x, item.h, item.w)
                    else listOf(item.x, item.y, item.w, item.h)
                val width = w * side + (w - 1) * gap
                val height = h * side + (h - 1) * gap
                val view: AppWidgetHostView? =
                    try {
                        manager.getAppWidgetInfo(item.id)?.let { info ->
                            host.createView(context, item.id, info)
                        }
                    } catch (e: RuntimeException) {
                        Log.w(TAG, "Couldn't preview widget ${item.id}", e)
                        null
                    }
                if (view == null) continue
                view.setPadding(0, 0, 0, 0)
                view.updateAppWidgetSize(
                    Bundle(),
                    listOf(
                        SizeF(
                            (width + padding.left + padding.right) / density,
                            (height + padding.top + padding.bottom) / density,
                        )
                    ),
                )
                val lp = FrameLayout.LayoutParams(width, height)
                lp.leftMargin = x * (side + gap)
                lp.topMargin = y * (side + gap)
                area.addView(view, lp)
            }
            if (area.childCount == 0) return
            val gridSize = SomethingSquareGrid.COLUMNS * side + (SomethingSquareGrid.COLUMNS - 1) * gap
            val depth = SomethingSquareGrid.AREA_CELLS * side + (SomethingSquareGrid.AREA_CELLS - 1) * gap
            val toGrid = SomethingSquareGrid.AREA_GAP * gap
            root.addView(
                area,
                InsettableFrameLayout.LayoutParams(
                        if (landscape) depth else gridSize,
                        if (landscape) gridSize else depth,
                    )
                    .apply {
                        gravity = Gravity.TOP or Gravity.START
                        // Placed from the page, which already has the insets
                        ignoreInsets = true
                    },
            )
            // Placed from the page's cells, as the real area is (place())
            fun position() {
                var left = grid.paddingLeft
                var top = grid.paddingTop
                var v: View? = grid
                while (v != null && v !== root) {
                    left += v.left
                    top += v.top
                    v = v.parent as? View
                }
                area.translationX = (if (landscape) left - toGrid - depth else left).toFloat()
                area.translationY = (if (landscape) top else top - toGrid - depth).toFloat()
            }
            position()
            grid.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> position() }
        }

        private const val TAG = "SomethingWidgetArea"
        private const val PREFS = "somethingos_widget_area"
        private const val KEY_ITEMS = "items"
        /** Not the launcher's (1024) or SystemUI's lock screen host. */
        private const val HOST_ID = 0x534F48
        const val REQUEST_PICK = 0x5301
        const val REQUEST_CONFIGURE = 0x5302
        const val REQUEST_RECONFIGURE = 0x5303
        const val REQUEST_BIND = 0x5304
        /** How much a long-pressed widget grows. */
        private const val LIFT = 1.04f
    }
}
