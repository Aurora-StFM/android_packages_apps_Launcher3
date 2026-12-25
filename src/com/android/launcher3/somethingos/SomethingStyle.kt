/*
 * SPDX-FileCopyrightText: 2026 The SomethingOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.launcher3.somethingos

import android.content.Context
import android.content.res.Configuration
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The SomethingOS style picked in Wallpaper & style > Theme & Style
 * (docs/design/theme-and-style.md), for the launcher's own surfaces: the dock box, the drawer
 * card, folder icons and open folders.
 * - Classic: solid, NothingOS's near-black (or near-white in light theme).
 * - Translucent: the same colours, see-through, over a blur of the wallpaper ([SomethingFrost]).
 * - Dynamic: Android's wallpaper colours.
 *
 * SomethingWidgets colours its widgets itself; the launcher only adds the blur behind them in
 * Translucent ([SomethingWidgetFrost]).
 */
object SomethingStyle {

    enum class Style {
        CLASSIC,
        TRANSLUCENT,
        DYNAMIC,
    }

    /** Secure settings written by the theme picker (SomethingThemeStyleViewModel). */
    private const val STYLE_SETTING = "somethingos_theme_style"

    /**
     * Translucent: a black (white in light theme) wash over the lightly blurred wallpaper, about
     * 43%, matched to NothingOS (Phone (4a) Pro) with the same wallpaper.
     */
    private const val TRANSLUCENT_ALPHA = 0x6E
    private const val TRANSLUCENT_DARK = 0x000000
    private const val TRANSLUCENT_LIGHT = 0xFFFFFF

    /** Classic: NothingOS's near-black (near-white in light theme), solid. */
    private const val DARK_SURFACE = 0x1C1C1C
    private const val LIGHT_SURFACE = 0xF2F2F2

    /** SomethingWidgets' package: its widgets get the blur behind them. */
    const val WIDGETS_PACKAGE = "org.somethingos.widgets"

    @Volatile private var cached: Style? = null
    private val listeners = CopyOnWriteArrayList<Runnable>()
    private var observing = false

    @JvmStatic
    fun style(context: Context): Style {
        cached?.let {
            return it
        }
        observe(context)
        val style =
            when (Settings.Secure.getString(context.contentResolver, STYLE_SETTING)) {
                "translucent" -> Style.TRANSLUCENT
                "dynamic" -> Style.DYNAMIC
                else -> Style.CLASSIC
            }
        cached = style
        return style
    }

    /** Whether surfaces get a blur of the wallpaper behind them: Translucent, blur available. */
    @JvmStatic
    fun frosted(context: Context): Boolean =
        style(context) == Style.TRANSLUCENT &&
            context.getSystemService(WindowManager::class.java)?.isCrossWindowBlurEnabled == true

    private fun night(context: Context) =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    /** The colour of the dock box, the drawer card and folders. */
    @JvmStatic
    fun surfaceColour(context: Context): Int {
        val night = night(context)
        val grey = if (night) DARK_SURFACE else LIGHT_SURFACE
        val wash = if (night) TRANSLUCENT_DARK else TRANSLUCENT_LIGHT
        return when (style(context)) {
            Style.CLASSIC -> 0xFF000000.toInt() or grey
            Style.TRANSLUCENT -> (TRANSLUCENT_ALPHA shl 24) or wash
            Style.DYNAMIC ->
                context.getColor(
                    if (night) android.R.color.system_neutral2_900
                    else android.R.color.system_neutral2_50
                )
        }
    }

    /** Blur radius for frosted surfaces, in pixels. */
    @JvmStatic
    fun blurRadius(context: Context): Int = (BLUR_RADIUS_DP * context.resources.displayMetrics.density).toInt()

    /** Light, as on NothingOS: the wallpaper's shapes stay recognisable behind surfaces. */
    private const val BLUR_RADIUS_DP = 10

    /** Runs [listener] (main thread) whenever the style changes, until removed. */
    @JvmStatic
    fun addListener(context: Context, listener: Runnable) {
        observe(context)
        listeners.add(listener)
    }

    @JvmStatic
    fun removeListener(listener: Runnable) {
        listeners.remove(listener)
    }

    @Synchronized
    private fun observe(context: Context) {
        if (observing) return
        observing = true
        context.applicationContext.contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(STYLE_SETTING),
            false,
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    cached = null
                    for (listener in listeners) listener.run()
                }
            },
        )
    }

    /** Redraws [view] and everything in it (after a style change). */
    @JvmStatic
    fun invalidateAll(view: View) {
        view.invalidate()
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) invalidateAll(view.getChildAt(i))
        }
    }
}
