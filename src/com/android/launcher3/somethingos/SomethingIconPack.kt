/*
 * SPDX-FileCopyrightText: 2026 The SomethingOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.launcher3.somethingos

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.provider.Settings
import android.util.Log
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

/**
 * Icon packs in the common format most launchers read (ADW, Nova, Lawnchair…): an app with an
 * activity for one of [ACTIONS], and an `appfilter.xml` (in res/xml or assets) mapping
 * components to drawables:
 * ```
 * <item component="ComponentInfo{com.example/com.example.MainActivity}" drawable="example" />
 * ```
 * The pack is chosen in Wallpaper & style's Theme & Style sheet (the ThemePicker fork), saved in
 * the secure setting [SETTING] as the pack's package name. Apps the pack has no icon for keep
 * their own. LauncherIconProviderImpl asks [iconFor] for each activity's icon and reloads the
 * icon cache when the setting changes.
 */
object SomethingIconPack {

    /** The chosen pack's package name; unset or empty for the apps' own icons. */
    const val SETTING = "somethingos_icon_pack"

    /** Activity actions icon packs declare (the same list as the picker's). */
    @JvmField
    val ACTIONS =
        listOf(
            "org.adw.launcher.THEMES",
            "com.novalauncher.THEME",
            "com.teslacoilsw.launcher.THEME",
            "com.anddoes.launcher.THEME",
            "com.gau.go.launcherex.theme",
            "com.dlto.atom.launcher.THEME",
        )

    private const val TAG = "SomethingIconPack"

    private class Pack(val pkg: String, val res: Resources, val icons: Map<String, String>)

    /** The loaded pack, or null; [loadedFor] says which setting value it was loaded for. */
    @Volatile private var pack: Pack? = null
    @Volatile private var loadedFor: String? = null

    /** The chosen pack's package name, or "" for none. */
    @JvmStatic
    fun currentPackage(context: Context): String =
        Settings.Secure.getString(context.contentResolver, SETTING)?.trim().orEmpty()

    /** Loads the chosen pack again (call after the setting changes). */
    @JvmStatic
    @Synchronized
    fun reload(context: Context) {
        val pkg = currentPackage(context)
        pack = if (pkg.isEmpty()) null else load(context, pkg)
        loadedFor = pkg
    }

    /** Set while loading icons that shouldn't use the pack (recents with home screen only). */
    private val suppressed = ThreadLocal<Boolean>()

    /** Runs [block] with the pack switched off for this thread when [skip] is true. */
    @JvmStatic
    fun <T> withoutPack(skip: Boolean, block: () -> T): T {
        if (!skip) return block()
        suppressed.set(true)
        try {
            return block()
        } finally {
            suppressed.remove()
        }
    }

    /** Whether the chosen pack has an icon for [component]. */
    @JvmStatic
    fun hasIcon(context: Context, component: ComponentName): Boolean {
        if (loadedFor == null) reload(context)
        return pack?.icons?.containsKey(component.flattenToString()) == true
    }

    /** The pack's icon for [component], or null to use the app's own. */
    @JvmStatic
    fun iconFor(context: Context, component: ComponentName, density: Int): Drawable? {
        if (suppressed.get() == true) return null
        if (loadedFor == null) reload(context)
        val p = pack ?: return null
        val name = p.icons[component.flattenToString()] ?: return null
        return try {
            val id = p.res.getIdentifier(name, "drawable", p.pkg)
            if (id == 0) null else p.res.getDrawableForDensity(id, density, null)?.let(::fit)
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't load $name from ${p.pkg}", e)
            null
        }
    }

    /**
     * Pack icons are usually plain images. Launcher3 would shrink those into a coloured shape, so
     * they're made adaptive here instead: the image fills the part of the icon that's shown (the
     * middle two thirds of an adaptive icon's layers), on a transparent background.
     */
    private fun fit(icon: Drawable): Drawable =
        if (icon is AdaptiveIconDrawable) {
            icon
        } else {
            AdaptiveIconDrawable(ColorDrawable(Color.TRANSPARENT), InsetDrawable(icon, 1f / 6f))
        }

    private fun load(context: Context, pkg: String): Pack? =
        try {
            val res = context.packageManager.getResourcesForApplication(pkg)
            Pack(pkg, res, readAppFilter(res, pkg))
        } catch (e: PackageManager.NameNotFoundException) {
            Log.w(TAG, "Icon pack $pkg isn't installed")
            null
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't read icon pack $pkg", e)
            null
        }

    /** component (flattened) -> drawable name, from res/xml/appfilter.xml or assets. */
    private fun readAppFilter(res: Resources, pkg: String): Map<String, String> {
        val parser: XmlPullParser =
            res.getIdentifier("appfilter", "xml", pkg).takeIf { it != 0 }?.let { res.getXml(it) }
                ?: XmlPullParserFactory.newInstance().newPullParser().apply {
                    setInput(res.assets.open("appfilter.xml"), "UTF-8")
                }
        val icons = HashMap<String, String>()
        var type = parser.eventType
        while (type != XmlPullParser.END_DOCUMENT) {
            if (type == XmlPullParser.START_TAG && parser.name == "item") {
                val component = parser.getAttributeValue(null, "component")
                val drawable = parser.getAttributeValue(null, "drawable")
                val key =
                    component
                        ?.removePrefix("ComponentInfo{")
                        ?.removeSuffix("}")
                        ?.let { ComponentName.unflattenFromString(it) }
                        ?.flattenToString()
                if (key != null && !drawable.isNullOrBlank()) icons.putIfAbsent(key, drawable)
            }
            type = parser.next()
        }
        Log.i(TAG, "Loaded ${icons.size} icons from $pkg")
        return icons
    }
}
