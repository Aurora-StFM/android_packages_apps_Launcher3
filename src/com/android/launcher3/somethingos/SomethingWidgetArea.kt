/*
 * SPDX-FileCopyrightText: 2026 The SomethingOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.launcher3.somethingos

import android.app.AlertDialog
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.util.AttributeSet
import android.util.Log
import android.util.SizeF
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.android.launcher3.CheckLongPressHelper
import com.android.launcher3.Insettable
import com.android.launcher3.Launcher
import com.android.launcher3.R

/**
 * The widget area beside SomethingOS's square home grid on tablets (docs/design/home-screen.md
 * in the vendor repo): 10 cells the size of the grid's, 5 x 2 above the grid in portrait and
 * 2 x 5 to its left in landscape, the same on every home screen page, for any app's widgets.
 *
 * - Long-press the empty area to add a widget (Android's widget picker); long-press a widget
 *   to remove it.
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
        val workspace = launcher.workspace ?: return
        val parent = parent as? View ?: return
        val profile = dp.workspaceProfile
        side = profile.cellSize.x
        gap = maxOf(profile.cellLayoutBorderSpacePx.x, profile.cellLayoutBorderSpacePx.y)
        landscape = dp.deviceProperties.isLandscape
        if (side <= 0) return

        // The grid's top left in the parent (the drag layer): the workspace's position, its
        // padding and the cell layout's padding
        val workspaceLocation = IntArray(2)
        val parentLocation = IntArray(2)
        workspace.getLocationInWindow(workspaceLocation)
        parent.getLocationInWindow(parentLocation)
        val gridLeft =
            workspaceLocation[0] - parentLocation[0] + workspace.paddingLeft +
                profile.cellLayoutPaddingPx.left
        // The top comes from a grid page itself: the workspace's padding doesn't include
        // everything that moves the pages down (the area sat a status bar too high). Its left
        // isn't used, as it moves while swiping between pages.
        val page = workspace.getChildAt(0)
        val gridTop =
            if (page != null && page.height > 0) {
                val pageLocation = IntArray(2)
                page.getLocationInWindow(pageLocation)
                pageLocation[1] - parentLocation[1] + page.paddingTop
            } else {
                workspaceLocation[1] - parentLocation[1] + workspace.paddingTop +
                    profile.cellLayoutPaddingPx.top
            }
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
        val container = WidgetContainer(context, view) { confirmRemove(item.id) }
        container.tag = item.id
        addView(container)
        return container
    }

    /** A widget with long-press to remove; taps still reach the widget. */
    private class WidgetContainer(
        context: Context,
        val hostView: AppWidgetHostView?,
        onLongPress: () -> Unit,
    ) : FrameLayout(context) {
        private val helper = CheckLongPressHelper(this) { onLongPress(); true }

        init {
            hostView?.let {
                addView(it, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            helper.onTouchEvent(ev)
            return helper.hasPerformedLongPress()
        }

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            helper.onTouchEvent(ev)
            return true
        }
    }

    // ---- Adding and removing ----------------------------------------------------------------

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        // Long-press on the empty area adds a widget
        longPress.onTouchEvent(ev)
        return true
    }

    private fun addWidget() {
        val launcher = launcher ?: return
        pendingId =
            try {
                host.allocateAppWidgetId()
            } catch (e: RuntimeException) {
                return
            }
        val pick =
            Intent(AppWidgetManager.ACTION_APPWIDGET_PICK)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pendingId)
        try {
            launcher.startActivityForResult(pick, REQUEST_PICK)
        } catch (e: RuntimeException) {
            Log.w(TAG, "No widget picker", e)
            host.deleteAppWidgetId(pendingId)
            pendingId = AppWidgetManager.INVALID_APPWIDGET_ID
        }
    }

    /** The launcher passes results here first; returns true if it was ours. */
    fun handleActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQUEST_PICK && requestCode != REQUEST_CONFIGURE) return false
        val launcher = launcher ?: return true
        val id =
            data?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pendingId) ?: pendingId
        if (resultCode != android.app.Activity.RESULT_OK || id == AppWidgetManager.INVALID_APPWIDGET_ID) {
            if (id != AppWidgetManager.INVALID_APPWIDGET_ID) host.deleteAppWidgetId(id)
            pendingId = AppWidgetManager.INVALID_APPWIDGET_ID
            return true
        }
        val info = manager?.getAppWidgetInfo(id)
        if (info == null) {
            host.deleteAppWidgetId(id)
            return true
        }
        if (requestCode == REQUEST_PICK && info.configure != null) {
            // Its set-up screen first
            try {
                host.startAppWidgetConfigureActivityForResult(launcher, id, 0, REQUEST_CONFIGURE, null)
                return true
            } catch (e: RuntimeException) {
                Log.w(TAG, "Couldn't open the widget's set-up screen", e)
            }
        }
        place(id, info.targetCellWidth.coerceIn(1, SomethingSquareGrid.COLUMNS), info.targetCellHeight.coerceIn(1, SomethingSquareGrid.AREA_CELLS))
        pendingId = AppWidgetManager.INVALID_APPWIDGET_ID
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

    private fun confirmRemove(id: Int) {
        AlertDialog.Builder(context)
            .setMessage(R.string.somethingos_remove_widget)
            .setPositiveButton(R.string.remove_drop_target_label) { _, _ ->
                items = items.filter { it.id != id }
                save()
                try {
                    host.deleteAppWidgetId(id)
                } catch (e: RuntimeException) {
                    // Already gone
                }
                place()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ---- Storage -----------------------------------------------------------------------------

    private fun load(): List<Item> =
        prefs.getString(KEY_ITEMS, "").orEmpty().split(';').mapNotNull { entry ->
            val parts = entry.split(',').map { it.toIntOrNull() }
            if (parts.size != 5 || parts.any { it == null }) null
            else Item(parts[0]!!, parts[1]!!, parts[2]!!, parts[3]!!, parts[4]!!)
        }

    private fun save() {
        prefs.edit()
            .putString(KEY_ITEMS, items.joinToString(";") { "${it.id},${it.x},${it.y},${it.w},${it.h}" })
            .apply()
    }

    companion object {
        private const val TAG = "SomethingWidgetArea"
        private const val PREFS = "somethingos_widget_area"
        private const val KEY_ITEMS = "items"
        /** Not the launcher's (1024) or SystemUI's lock screen host. */
        private const val HOST_ID = 0x534F48
        const val REQUEST_PICK = 0x5301
        const val REQUEST_CONFIGURE = 0x5302
    }
}
