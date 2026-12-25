/*
 * SPDX-FileCopyrightText: 2026 The SomethingOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.launcher3.somethingos

import android.appwidget.AppWidgetHostView
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.View

/**
 * A blur of what's behind the launcher's window (the wallpaper) in one rounded rectangle, drawn
 * under a see-through surface for the Translucent style ([SomethingStyle]). The blur is done by
 * the system compositor (cross-window blur), as for Launcher3's own folder blur, so it costs no
 * extra drawing in the launcher.
 *
 * Draw it first, at the surface's bounds, then the surface's colour. It only exists while drawn:
 * when the view isn't drawn any more the blur goes too.
 */
class SomethingFrost private constructor(private val blur: Drawable, private val owner: View) {

    /** Blurs [left], [top], [right], [bottom] (in [canvas]'s, the owner's, coordinates). */
    fun draw(canvas: Canvas, left: Int, top: Int, right: Int, bottom: Int, cornerRadius: Float) {
        val frosted = SomethingStyle.frosted(owner.context)
        blur.setVisible(frosted, false)
        if (!frosted || right <= left || bottom <= top) return
        blur.setBounds(left, top, right, bottom)
        cornerRadiusSetter?.invoke(blur, cornerRadius)
        blur.draw(canvas)
    }

    companion object {
        /**
         * Makes the blur drawable for a view's window, or null. Set by Quickstep (the
         * system's BackgroundBlurDrawable is a platform API, which Launcher3's non-Quickstep
         * build can't use): `SomethingFrostQuickstep`.
         */
        @JvmStatic var maker: ((View) -> Drawable?)? = null

        /** Sets the blur's corner radius (BackgroundBlurDrawable.setCornerRadius). */
        @JvmStatic var cornerRadiusSetter: ((Drawable, Float) -> Unit)? = null

        /** A blur for [owner]'s window, or null (not attached yet, or no blur support). */
        @JvmStatic
        fun create(owner: View): SomethingFrost? {
            if (!owner.isAttachedToWindow) return null
            val blur = maker?.invoke(owner) ?: return null
            blur.setVisible(false, false)
            return SomethingFrost(blur, owner)
        }
    }
}

/**
 * The blur behind a SomethingWidgets widget, in Translucent: the widget draws its shape
 * (`@android:id/background`) see-through, and this blurs the wallpaper in the same shape. Drawn
 * by the view holding the widget, before the widget itself.
 */
class SomethingWidgetFrost(private val owner: View) {
    private var frost: SomethingFrost? = null

    /** Draws the blur behind [hostView]'s shape; [owner] is [hostView] or one of its parents. */
    fun draw(canvas: Canvas, hostView: AppWidgetHostView?) {
        val host = hostView ?: return
        if (!SomethingStyle.frosted(owner.context) ||
            host.appWidgetInfo?.provider?.packageName != SomethingStyle.WIDGETS_PACKAGE
        ) {
            frost?.draw(canvas, 0, 0, 0, 0, 0f) // hides it
            return
        }
        val shape = host.findViewById<View>(android.R.id.background) ?: return
        if (shape.width == 0 || shape.height == 0 || shape.visibility != View.VISIBLE) return
        // The shape's position in the owner
        var x = 0f
        var y = 0f
        var view: View = shape
        while (view !== owner) {
            x += view.left + view.translationX - view.scrollX
            y += view.top + view.translationY - view.scrollY
            view = view.parent as? View ?: return
        }
        val f = frost ?: SomethingFrost.create(owner)?.also { frost = it } ?: return
        val left = x.toInt()
        val top = y.toInt()
        f.draw(canvas, left, top, left + shape.width, top + shape.height, radius(shape))
    }

    /** The shape's corner radius: half the short side for circles and pills. */
    private fun radius(shape: View): Float {
        val half = minOf(shape.width, shape.height) / 2f
        val background = shape.background as? GradientDrawable ?: return half
        return if (background.shape == GradientDrawable.OVAL) half
        else minOf(background.cornerRadius, half)
    }
}
