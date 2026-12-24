/*
 * SPDX-FileCopyrightText: 2026 The SomethingOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.launcher3.somethingos

import com.android.launcher3.taskbar.TaskbarActivityContext

/**
 * No taskbar inside apps (docs/design/recents.md in the vendor repo): with gesture navigation on
 * tablets Launcher3's taskbar is "transient", hidden behind the gesture handle in apps and shown
 * by a short swipe up. SomethingOS keeps only the handle, like on phones, so a short swipe up goes
 * home instead. The dock on the home screen is unchanged.
 *
 * A taskbar that's always shown (pinned, or with three-button navigation) is left alone.
 */
object SomethingTaskbar {

    /** Whether the taskbar stays hidden in apps: no swipe or hover to show it, no tutorial. */
    @JvmStatic
    fun hiddenInApps(context: TaskbarActivityContext): Boolean = context.isTransientTaskbar
}
