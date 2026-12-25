/*
 * SPDX-FileCopyrightText: 2026 The SomethingOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.launcher3.somethingos

import android.content.Context
import android.graphics.drawable.GradientDrawable

/**
 * The box behind the square grid's dock (Hotseat, docs/design/home-screen.md): a rounded
 * rectangle with the same corners as widgets, so the dock reads as a block parallel to the widget
 * area on the other side of the grid. Coloured for the SomethingOS style ([SomethingStyle]):
 * solid in Classic, see-through over a blur of the wallpaper in Translucent (the Hotseat draws
 * the blur), the wallpaper's colours in Dynamic.
 */
class SomethingDockBackground(private val context: Context) : GradientDrawable() {
    init {
        cornerRadius =
            context.resources
                .getDimensionPixelSize(android.R.dimen.system_app_widget_background_radius)
                .toFloat()
        refresh()
    }

    /** Takes the current style's colour (after a style change). */
    fun refresh() {
        setColor(SomethingStyle.surfaceColour(context))
    }
}
