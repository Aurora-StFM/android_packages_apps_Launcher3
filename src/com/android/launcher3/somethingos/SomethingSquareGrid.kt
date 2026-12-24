/*
 * SPDX-FileCopyrightText: 2026 The SomethingOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.launcher3.somethingos

import android.graphics.Point
import android.graphics.Rect
import com.android.launcher3.DeviceProfile
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.deviceprofile.DeviceProperties
import com.android.launcher3.deviceprofile.WorkspaceProfile
import kotlin.math.max
import kotlin.math.min

/**
 * SomethingOS's square home grid for tablets (docs/design/home-screen.md in the vendor repo):
 * 5 x 5 square cells, the same size in both orientations, centred, with room for the widget
 * area ([SomethingWidgetArea]): two more rows of cells above the grid in portrait, two more
 * columns to its left in landscape. In landscape the dock is a column on the right of the grid
 * ([verticalDock]), one cell wide, with its first icon at the bottom.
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
    /** Gap between the widget area and the grid, in grid gaps (also grid to dock). */
    const val AREA_GAP = 2
    /** The landscape dock's width in cells. */
    const val DOCK_CELLS = 1

    fun applies(inv: InvariantDeviceProfile, properties: DeviceProperties): Boolean =
        inv.dbFile == DB_FILE &&
            properties.isLargeScreen &&
            !properties.isTwoPanels &&
            inv.numColumns == COLUMNS &&
            inv.numRows == ROWS

    /**
     * The bottom dock's height without the room Launcher3 keeps above its icons for a search bar
     * (the square grid's dock has none): the icons and the space below them. Used for the grid's
     * maths and the dock's own height, in portrait.
     */
    @JvmStatic
    fun compactDockHeight(
        barSize: Int,
        qsbSpace: Int,
        qsbVisualHeight: Int,
        isQsbInline: Boolean,
    ): Int = if (isQsbInline) barSize else (barSize - qsbSpace - qsbVisualHeight).coerceAtLeast(0)

    /** Whether the dock is the compact bottom row: on the square grid, in portrait. */
    @JvmStatic
    fun compactDock(dp: DeviceProfile): Boolean =
        applies(dp.inv, dp.deviceProperties) && !dp.deviceProperties.isLandscape

    /**
     * Whether the dock is a column on the right: on the square grid, in landscape (both ways
     * round, unlike phones, where it moves to the left when upside down). The dock's own layout,
     * Launcher's cell mapping and the model callbacks all follow this.
     */
    @JvmStatic
    fun verticalDock(dp: DeviceProfile): Boolean =
        applies(dp.inv, dp.deviceProperties) && dp.deviceProperties.isLandscape

    /**
     * [profile] with its padding changed so the cells are square, the same size in both
     * orientations, and the grid centred.
     *
     * Launcher3's tablet side margins aren't kept (in portrait they're wide, which made the cells
     * smaller than in landscape): the block of grid and widget area is centred across the width
     * with at least one gap at each side. Launcher3's top and bottom padding aren't used either: on
     * tablets in portrait they hold all the spare height, which made the landscape estimate far
     * too small. Instead: the insets and a gap above; below, the dock's height ([hotseatBarSize])
     * and a gap in portrait, just a gap in landscape (the dock is a column on the right there).
     */
    fun squareUp(
        profile: WorkspaceProfile,
        properties: DeviceProperties,
        hotseatBarSize: Int,
    ): WorkspaceProfile {
        val gap = max(profile.cellLayoutBorderSpacePx.x, profile.cellLayoutBorderSpacePx.y)
        val cellPadding = profile.cellLayoutPaddingPx
        val landscape = properties.isLandscape

        // Width: everything but the insets (availableWidthPx), less a gap at each side
        val horizontalUsed = cellPadding.left + cellPadding.right + 2 * gap
        val availableWidth = properties.availableWidthPx - horizontalUsed
        // Height: the insets (status bar, gesture handle) and a gap above; below, the dock and a
        // gap in portrait, a gap in landscape. The same either way round, so the rotated estimate
        // below is good.
        val portraitBottom = hotseatBarSize + gap
        val landscapeBottom = gap
        val verticalAbove =
            properties.heightPx - properties.availableHeightPx + gap + cellPadding.top +
                cellPadding.bottom
        val portraitVerticalUsed = verticalAbove + portraitBottom
        val landscapeVerticalUsed = verticalAbove + landscapeBottom
        val verticalUsed = if (landscape) landscapeVerticalUsed else portraitVerticalUsed
        val availableHeight = properties.heightPx - verticalUsed
        if (availableWidth <= 0 || availableHeight <= 0) return profile

        // The same side in both orientations: the smaller of what fits now and what fits when
        // rotated (estimated by swapping the screen's sides)
        val rotatedWidth =
            properties.heightPx - (properties.widthPx - properties.availableWidthPx) - horizontalUsed
        val rotatedHeight =
            properties.widthPx - if (landscape) portraitVerticalUsed else landscapeVerticalUsed
        val side =
            min(
                fit(availableWidth, availableHeight, gap, landscape),
                fit(rotatedWidth, rotatedHeight, gap, !landscape),
            )
        if (side <= 0) return profile

        val gridSize = COLUMNS * side + (COLUMNS - 1) * gap
        val area = AREA_CELLS * side + (AREA_CELLS - 1 + AREA_GAP) * gap
        val dock = AREA_GAP * gap + DOCK_CELLS * side
        val blockWidth = gridSize + if (landscape) area + dock else 0
        val blockHeight = gridSize + if (landscape) 0 else area
        val spareX = availableWidth - blockWidth
        val spareY = availableHeight - blockHeight
        // Centred: widget area, grid, then (landscape) the dock's column
        val left = gap + spareX / 2 + if (landscape) area else 0
        val right = gap + (spareX - spareX / 2) + if (landscape) dock else 0
        val bottom = if (landscape) landscapeBottom else portraitBottom
        val newPadding =
            Rect(
                left,
                gap + spareY / 2 + if (landscape) 0 else area,
                right,
                bottom + (spareY - spareY / 2),
            )
        return profile.copy(workspacePadding = newPadding, cellSize = Point(side, side))
    }

    /** The biggest square cell for the grid and widget area in [width] x [height]. */
    private fun fit(width: Int, height: Int, gap: Int, landscape: Boolean): Int {
        if (width <= 0 || height <= 0) return 0
        // The grid is 5 cells and 4 gaps each way; the widget area adds 2 cells, 1 gap inside
        // it and AREA_GAP gaps before the grid, on one side
        val extraCells = AREA_CELLS
        val extraGaps = (AREA_CELLS - 1) + AREA_GAP
        // In landscape the dock's column follows the grid: AREA_GAP gaps and DOCK_CELLS cells
        val widthCells = COLUMNS + if (landscape) extraCells + DOCK_CELLS else 0
        val widthGaps = (COLUMNS - 1) + if (landscape) extraGaps + AREA_GAP else 0
        val heightCells = ROWS + if (landscape) 0 else extraCells
        val heightGaps = (ROWS - 1) + if (landscape) 0 else extraGaps
        return min((width - widthGaps * gap) / widthCells, (height - heightGaps * gap) / heightCells)
    }
}
