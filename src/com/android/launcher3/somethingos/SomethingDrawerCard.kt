/*
 * SPDX-FileCopyrightText: 2026 The SomethingOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.launcher3.somethingos

import android.graphics.Rect
import com.android.launcher3.Launcher
import kotlin.math.max

/**
 * The app drawer as a card on the square tablet grid ([SomethingSquareGrid]): the drawer covers
 * exactly the 5 x 5 grid, so the dock and the widget area stay in view beside it.
 *
 * Used by ActivityAllAppsContainerView (the card's size, search bar at the bottom) and AllAppsState
 * (no workspace zoom or scrim while the drawer is open).
 */
object SomethingDrawerCard {

    /** Whether the drawer is a card: the home screen's drawer, on the square grid. */
    @JvmStatic
    fun applies(context: Any?): Boolean {
        val launcher = context as? Launcher ?: return false
        val dp = launcher.deviceProfile
        return SomethingSquareGrid.applies(dp.inv, dp.deviceProperties)
    }

    /**
     * Where the grid is in the drag layer (the parent of the workspace, the widget area and the
     * drawer), or null if it isn't laid out yet. From layout positions, so animations that move or
     * scale the workspace don't change it. The top comes from a grid page, as the workspace's
     * padding doesn't include everything that moves the pages down.
     */
    @JvmStatic
    fun gridInDragLayer(context: Any?): Rect? {
        if (!applies(context)) return null
        val launcher = context as Launcher
        val workspace = launcher.workspace ?: return null
        val page = workspace.getChildAt(0) ?: return null
        if (page.height <= 0) return null
        val profile = launcher.deviceProfile.workspaceProfile
        val side = profile.cellSize.x
        val gap = max(profile.cellLayoutBorderSpacePx.x, profile.cellLayoutBorderSpacePx.y)
        if (side <= 0) return null
        val size = SomethingSquareGrid.COLUMNS * side + (SomethingSquareGrid.COLUMNS - 1) * gap
        // A page's left depends on which page it is, so the left comes from the workspace
        val left = workspace.left + workspace.paddingLeft + profile.cellLayoutPaddingPx.left
        val top = workspace.top + page.top + page.paddingTop
        return Rect(left, top, left + size, top + size)
    }
}
