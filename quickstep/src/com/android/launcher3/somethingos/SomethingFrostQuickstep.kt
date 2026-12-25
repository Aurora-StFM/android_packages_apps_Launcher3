/*
 * SPDX-FileCopyrightText: 2026 The SomethingOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.launcher3.somethingos

import com.android.internal.graphics.drawable.BackgroundBlurDrawable

/**
 * Gives [SomethingFrost] the system's cross-window blur (BackgroundBlurDrawable, a platform API
 * only Quickstep may use), as QuickstepBackgroundBlurHelper does for folders.
 */
object SomethingFrostQuickstep {
    @JvmStatic
    fun install() {
        SomethingFrost.maker = { view ->
            view.viewRootImpl?.createBackgroundBlurDrawable()?.apply {
                setBlurRadius(SomethingStyle.blurRadius(view.context))
            }
        }
        SomethingFrost.cornerRadiusSetter = { drawable, radius ->
            (drawable as? BackgroundBlurDrawable)?.setCornerRadius(radius)
        }
    }
}
