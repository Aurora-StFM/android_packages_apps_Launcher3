/*
 * SPDX-FileCopyrightText: 2026 The SomethingOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.launcher3.somethingos

import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable

/**
 * The box behind the square grid's dock (Hotseat, docs/design/home-screen.md): a rounded
 * rectangle with the same corners as widgets, so the dock reads as a block parallel to the widget
 * area on the other side of the grid. Dark grey in the dark theme, light grey in the light theme,
 * slightly see-through like NothingOS's home screen surfaces.
 */
class SomethingDockBackground(context: Context) : GradientDrawable() {
    init {
        val night =
            (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        setColor(if (night) DARK else LIGHT)
        cornerRadius =
            context.resources
                .getDimensionPixelSize(android.R.dimen.system_app_widget_background_radius)
                .toFloat()
    }

    private companion object {
        const val DARK = 0xFF1C1C1C.toInt()
        const val LIGHT = 0xFFF2F2F2.toInt()
    }
}
