/*
 * SPDX-FileCopyrightText: 2026 The SomethingOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.launcher3.somethingos

import android.graphics.Point
import android.graphics.Rect
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.deviceprofile.DeviceProperties
import com.android.launcher3.deviceprofile.WorkspaceProfile
import kotlin.math.max
import kotlin.math.min

/**
 * SomethingOS's square home grid for tablets (docs/design/home-screen.md in the vendor repo):
 * 5 x 5 square cells, the same size in both orientations, centred, with room for the widget
 * area ([SomethingWidgetArea]): two more rows of cells above the grid in portrait, two more
 * columns to its left in landscape.
 *
 * Launcher3 works out the workspace's padding and cell size from the grid option
 * (`somethingos_5_by_5` in res/xml/device_profiles.xml); this then grows the padding so the
 * space left for the cells is exactly square. CellLayout sizes its cells from that space.
 */
object SomethingSquareGrid {
    /** The grid option's database file, which identifies it. */
    const val DB_FILE = "launcher_somethingos_5_by_5.db"
    const val COLUMNS = 5
    const val ROWS = 5
    /** The widget area's depth in cells (5 x 2 in portrait, 2 x 5 in landscape). */
    const val AREA_CELLS = 2
    /** Gap between the widget area and the grid, in grid gaps. */
    const val AREA_GAP = 2

    fun applies(inv: InvariantDeviceProfile, properties: DeviceProperties): Boolean =
        inv.dbFile == DB_FILE &&
            properties.isLargeScreen &&
            !properties.isTwoPanels &&
            inv.numColumns == COLUMNS &&
            inv.numRows == ROWS

    /** [profile] with its padding grown so the cells are square, and the grid centred. */
    fun squareUp(profile: WorkspaceProfile, properties: DeviceProperties): WorkspaceProfile {
        val gap = max(profile.cellLayoutBorderSpacePx.x, profile.cellLayoutBorderSpacePx.y)
        val padding = profile.workspacePadding
        val cellPadding = profile.cellLayoutPaddingPx
        val availableWidth =
            properties.availableWidthPx - padding.left - padding.right - cellPadding.left -
                cellPadding.right
        val availableHeight =
            properties.availableHeightPx - padding.top - padding.bottom - cellPadding.top -
                cellPadding.bottom
        if (availableWidth <= 0 || availableHeight <= 0) return profile

        val landscape = properties.isLandscape
        // Sizes in cells and gaps: the grid is 5 cells and 4 gaps each way; the widget area adds
        // 2 cells, 1 gap inside it and AREA_GAP gaps before the grid, on one side
        val extraCells = AREA_CELLS
        val extraGaps = (AREA_CELLS - 1) + AREA_GAP
        val widthCells = COLUMNS + if (landscape) extraCells else 0
        val widthGaps = (COLUMNS - 1) + if (landscape) extraGaps else 0
        val heightCells = ROWS + if (landscape) 0 else extraCells
        val heightGaps = (ROWS - 1) + if (landscape) 0 else extraGaps
        val side =
            min(
                (availableWidth - widthGaps * gap) / widthCells,
                (availableHeight - heightGaps * gap) / heightCells,
            )
        if (side <= 0) return profile

        val gridSize = COLUMNS * side + (COLUMNS - 1) * gap
        val area = extraCells * side + extraGaps * gap
        val blockWidth = gridSize + if (landscape) area else 0
        val blockHeight = gridSize + if (landscape) 0 else area
        val spareX = availableWidth - blockWidth
        val spareY = availableHeight - blockHeight
        // The grid sits at the end of the block, the widget area before it
        val newPadding =
            Rect(
                padding.left + spareX / 2 + if (landscape) area else 0,
                padding.top + spareY / 2 + if (landscape) 0 else area,
                padding.right + (spareX - spareX / 2),
                padding.bottom + (spareY - spareY / 2),
            )
        return profile.copy(workspacePadding = newPadding, cellSize = Point(side, side))
    }
}
