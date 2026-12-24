/*
 * SPDX-FileCopyrightText: 2026 The SomethingOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.launcher3.somethingos

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.os.UserHandle
import android.provider.Settings
import android.util.Log
import android.util.LruCache
import com.android.launcher3.BubbleTextView
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.icons.BaseIconFactory.IconOptions
import com.android.launcher3.icons.BitmapInfo
import com.android.launcher3.icons.FastBitmapDrawable
import com.android.launcher3.icons.LauncherIcons
import com.android.launcher3.model.data.ItemInfoWithIcon
import com.android.launcher3.util.Executors.MAIN_EXECUTOR
import com.android.launcher3.util.Executors.MODEL_EXECUTOR

/**
 * "Apply icons to Home screen only" (Theme & Style, on by default as on NothingOS): with an icon
 * pack chosen, the home screen uses the pack while the app drawer and recents keep the apps' own
 * icons. Off, the pack is used there too.
 *
 * The launcher has one icon cache for the home screen and the drawer, holding the pack's icons. So
 * drawer views ([newIcon], from BubbleTextView) load the app's own icon separately, once per app,
 * and swap it in when it's ready; recents asks the icon provider without the pack
 * (SomethingIconPack.withoutPack, in TaskIconCache).
 */
object SomethingDrawerIcons {

    /** 1 (default) for the pack on the home screen only, 0 for the drawer and recents too. */
    const val HOME_ONLY_SETTING = "somethingos_icon_pack_home_only"

    private const val TAG = "SomethingDrawerIcons"

    private val cache = LruCache<String, BitmapInfo>(300)

    @JvmStatic
    fun homeOnly(context: Context): Boolean =
        Settings.Secure.getInt(context.contentResolver, HOME_ONLY_SETTING, 1) == 1

    /** Forgets the icons loaded so far (the pack or the setting changed). */
    @JvmStatic
    fun clear() = cache.evictAll()

    private fun isDrawer(display: Int) =
        display == BubbleTextView.DISPLAY_ALL_APPS ||
            display == BubbleTextView.DISPLAY_SEARCH_RESULT ||
            display == BubbleTextView.DISPLAY_SEARCH_RESULT_SMALL ||
            display == BubbleTextView.DISPLAY_PREDICTION_ROW ||
            display == BubbleTextView.DISPLAY_SEARCH_RESULT_APP_ROW

    /**
     * The icon for [view] showing [info]: the cached one, unless it's a drawer view and the pack is
     * for the home screen only; then the app's own icon (loaded in the background the first time,
     * then applied to the view if it still shows [info]).
     */
    @JvmStatic
    fun newIcon(view: BubbleTextView, info: ItemInfoWithIcon, display: Int, flags: Int): FastBitmapDrawable {
        val context = view.context
        val component = info.targetComponent
        if (
            component == null ||
                !isDrawer(display) ||
                !SomethingIconPack.hasIcon(context, component) ||
                !homeOnly(context)
        ) {
            return info.newIcon(context, flags)
        }
        val key = key(component, info.user)
        cache.get(key)?.let { return it.newIcon(context, flags) }
        MODEL_EXECUTOR.execute {
            val own = loadOwnIcon(context, component, info.user) ?: return@execute
            cache.put(key, own)
            MAIN_EXECUTOR.execute { if (view.tag === info) view.applyIconAndLabel(info) }
        }
        return info.newIcon(context, flags)
    }

    private fun key(component: ComponentName, user: UserHandle?) =
        component.flattenToString() + "#" + (user?.hashCode() ?: 0)

    private fun loadOwnIcon(context: Context, component: ComponentName, user: UserHandle?): BitmapInfo? =
        try {
            val launcherApps = context.getSystemService(LauncherApps::class.java)
            val activity =
                launcherApps?.resolveActivity(
                    Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(component),
                    user ?: android.os.Process.myUserHandle(),
                )
            val density = InvariantDeviceProfile.INSTANCE.get(context).fillResIconDpi
            val drawable = activity?.getIcon(density)
            drawable?.let { d ->
                LauncherIcons.obtain(context).use { it.createBadgedIconBitmap(d, IconOptions().setUser(user)) }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't load the icon of $component", e)
            null
        }
}
