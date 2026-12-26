/*
 * SPDX-FileCopyrightText: 2026 The SomethingOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.launcher3.somethingos

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.RemoteViews
import com.android.launcher3.Launcher
import com.android.launcher3.widget.LauncherAppWidgetProviderInfo

/**
 * The widgets the picker offers (docs/design/home-screen.md), grouped as NothingOS groups them:
 * SomethingOS's own widgets first, one tile per widget, each offering its sizes (SomethingWidgets'
 * `org.somethingos.widget.sizes` meta-data, the same the lock screen editor reads), as NothingOS's
 * own widgets come in fixed sizes instead of being resized; then one tile per other app, offering
 * each of its widgets at its default size.
 */
object SomethingWidgetCatalog {

    private const val TAG = "SomethingWidgetCatalog"
    private const val SIZES_META = "org.somethingos.widget.sizes"

    /** One way to add a widget: a provider at a size, in cells. */
    data class Option(
        val info: AppWidgetProviderInfo,
        val spanX: Int,
        val spanY: Int,
        val label: CharSequence,
        val description: CharSequence?,
    )

    /** A tile in the picker. */
    data class Entry(
        val title: CharSequence,
        val icon: Drawable?,
        val options: List<Option>,
        /** SomethingOS's own widget (one widget, several sizes) or an app (several widgets). */
        val own: Boolean,
        /** Text the search matches. */
        val searchText: String,
    )

    fun load(context: Context): List<Entry> {
        val manager = AppWidgetManager.getInstance(context) ?: return emptyList()
        val pm = context.packageManager
        val density = context.resources.displayMetrics.densityDpi
        val providers =
            try {
                manager.installedProviders.filter {
                    (it.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN) != 0
                }
            } catch (e: RuntimeException) {
                Log.w(TAG, "Couldn't list widgets", e)
                return emptyList()
            }

        // SomethingOS's own widgets, grouped into families as NothingOS groups them (Clock:
        // Analogue, Digital, World; Weather: ...), from SomethingWidgets' meta-data
        val own =
            providers
                .filter { it.provider.packageName == SomethingStyle.WIDGETS_PACKAGE }
                .map { info -> info to meta(context, info) }
                .groupBy { (info, meta) -> meta.family ?: info.loadLabel(pm).orEmpty() }
                .map { (family, members) ->
                    val sorted = members.sortedBy { it.second.order }
                    val options =
                        sorted.flatMap { (info, meta) ->
                            val label = meta.kind ?: info.loadLabel(pm) ?: family
                            val description = info.loadDescription(context)
                            (sizesOf(pm, info) ?: listOf(defaultSpan(context, info))).map { (w, h) ->
                                Option(info, w, h, label, description)
                            }
                        }
                    Entry(
                        title = family,
                        icon = safeIcon { sorted.first().first.loadIcon(context, density) },
                        options = options,
                        own = true,
                        searchText = (listOf(family) + options.map { it.label.toString() }).joinToString(" "),
                    )
                }
                .sortedBy { it.title.toString().lowercase() }

        val apps =
            providers
                .filter { it.provider.packageName != SomethingStyle.WIDGETS_PACKAGE }
                .groupBy { it.provider.packageName }
                .mapNotNull { (pkg, infos) ->
                    val appInfo =
                        try {
                            pm.getApplicationInfo(pkg, 0)
                        } catch (e: PackageManager.NameNotFoundException) {
                            return@mapNotNull null
                        }
                    val appLabel = pm.getApplicationLabel(appInfo)
                    val options =
                        infos
                            .sortedBy { it.loadLabel(pm)?.toString().orEmpty() }
                            .map { info ->
                                val (w, h) = defaultSpan(context, info)
                                Option(info, w, h, info.loadLabel(pm) ?: appLabel, info.loadDescription(context))
                            }
                    Entry(
                        title = appLabel,
                        icon = safeIcon { pm.getApplicationIcon(appInfo) },
                        options = options,
                        own = false,
                        searchText =
                            (listOf(appLabel.toString()) + options.map { it.label.toString() })
                                .joinToString(" "),
                    )
                }
                .sortedBy { it.title.toString().lowercase() }

        return own + apps
    }

    /**
     * A SomethingOS widget's sizes (one option each), or empty for other apps' widgets, which
     * are resized instead.
     */
    fun ownSizes(context: Context, info: AppWidgetProviderInfo): List<Option> {
        if (info.provider.packageName != SomethingStyle.WIDGETS_PACKAGE) return emptyList()
        val pm = context.packageManager
        val label = info.loadLabel(pm) ?: ""
        val description = info.loadDescription(context)
        return sizesOf(pm, info).orEmpty().map { (w, h) -> Option(info, w, h, label, description) }
    }

    /** The entries whose name (or one of their widgets' names) contains [query]. */
    fun filter(entries: List<Entry>, query: String): List<Entry> {
        val q = query.trim()
        if (q.isEmpty()) return entries
        return entries.filter { it.searchText.contains(q, ignoreCase = true) }
    }

    /** A SomethingWidgets widget's family, kind and order in its family (its meta-data). */
    private data class Meta(val family: String?, val kind: String?, val order: Int)

    private fun meta(context: Context, info: AppWidgetProviderInfo): Meta {
        val pm = context.packageManager
        return try {
            val data = pm.getReceiverInfo(info.provider, PackageManager.GET_META_DATA).metaData
                ?: return Meta(null, null, 0)
            val res = pm.getResourcesForApplication(info.provider.packageName)
            fun text(key: String): String? =
                data.getInt(key, 0).takeIf { it != 0 }?.let { res.getString(it) }
            Meta(text(FAMILY_META), text(KIND_META), data.getInt(ORDER_META, 0))
        } catch (e: Exception) {
            Meta(null, null, 0)
        }
    }

    private const val FAMILY_META = "org.somethingos.widget.family"
    private const val KIND_META = "org.somethingos.widget.kind"
    private const val ORDER_META = "org.somethingos.widget.order"

    private fun sizesOf(pm: PackageManager, info: AppWidgetProviderInfo): List<Pair<Int, Int>>? {
        val meta =
            try {
                pm.getReceiverInfo(info.provider, PackageManager.GET_META_DATA).metaData
            } catch (e: PackageManager.NameNotFoundException) {
                null
            }
        return meta
            ?.getString(SIZES_META)
            ?.split(',')
            ?.mapNotNull { size ->
                val parts = size.trim().split('x')
                val w = parts.getOrNull(0)?.toIntOrNull()
                val h = parts.getOrNull(1)?.toIntOrNull()
                if (w != null && h != null && w in 1..4 && h in 1..4) w to h else null
            }
            ?.takeIf { it.isNotEmpty() }
    }

    /** The widget's default size in cells, as Launcher3 works it out. */
    private fun defaultSpan(context: Context, info: AppWidgetProviderInfo): Pair<Int, Int> =
        try {
            val launcherInfo = LauncherAppWidgetProviderInfo.fromProviderInfo(context, info)
            launcherInfo.spanX.coerceAtLeast(1) to launcherInfo.spanY.coerceAtLeast(1)
        } catch (e: RuntimeException) {
            info.targetCellWidth.coerceAtLeast(1) to info.targetCellHeight.coerceAtLeast(1)
        }

    private inline fun safeIcon(load: () -> Drawable?): Drawable? =
        try {
            load()
        } catch (e: RuntimeException) {
            null
        }

    // ---- Previews ----------------------------------------------------------------------------

    /**
     * The preview the widget's app drew and handed to Android (AppWidgetManager's generated
     * previews; SomethingWidgets draws its code-drawn widgets this way), or null. Looked up by
     * name, as it's a newer, flagged API.
     */
    private fun generatedPreview(context: Context, info: AppWidgetProviderInfo): RemoteViews? =
        try {
            val manager = AppWidgetManager.getInstance(context)
            val method =
                AppWidgetManager::class.java.getMethod(
                    "getWidgetPreview",
                    android.content.ComponentName::class.java,
                    android.os.UserHandle::class.java,
                    Int::class.javaPrimitiveType,
                )
            method.invoke(manager, info.provider, info.profile, AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN)
                as? RemoteViews
        } catch (e: Exception) {
            null
        }

    /** The size in pixels of [spanX] x [spanY] cells on this home screen. */
    fun cellsToPixels(launcher: Launcher, spanX: Int, spanY: Int): Pair<Int, Int> {
        val profile = launcher.deviceProfile.workspaceProfile
        val cellW = profile.cellSize.x.coerceAtLeast(1)
        val cellH = profile.cellSize.y.coerceAtLeast(1)
        val gapX = profile.cellLayoutBorderSpacePx.x
        val gapY = profile.cellLayoutBorderSpacePx.y
        return (spanX * cellW + (spanX - 1) * gapX) to (spanY * cellH + (spanY - 1) * gapY)
    }

    /**
     * A preview of [option] at its real size on this home screen: the widget's preview layout,
     * live (as Launcher3's own picker shows it), else its preview image, else its icon. Scale the
     * returned view to fit.
     */
    fun preview(launcher: Launcher, option: Option, parent: ViewGroup): View {
        val (w, h) = cellsToPixels(launcher, option.spanX, option.spanY)
        val frame = FrameLayout(launcher)
        frame.layoutParams = ViewGroup.LayoutParams(w, h)
        val info = option.info
        val content: View? =
            // A generated preview is drawn at the widget's main size only
            (if (option.spanX == info.targetCellWidth && option.spanY == info.targetCellHeight) {
                generatedPreview(launcher, info)
            } else null)?.let { views ->
                try {
                    views.apply(launcher, frame)
                } catch (e: RuntimeException) {
                    null
                }
            } ?: if (info.previewLayout != 0) {
                try {
                    RemoteViews(info.provider.packageName, info.previewLayout).apply(launcher, frame)
                } catch (e: RuntimeException) {
                    Log.w(TAG, "Couldn't show the preview of ${info.provider}", e)
                    null
                }
            } else null
        if (content != null) {
            frame.addView(content, FrameLayout.LayoutParams(w, h))
        } else {
            val image =
                safeIcon {
                    info.loadPreviewImage(launcher, launcher.resources.displayMetrics.densityDpi)
                } ?: safeIcon { info.loadIcon(launcher, launcher.resources.displayMetrics.densityDpi) }
            val view = ImageView(launcher)
            view.setImageDrawable(image)
            view.scaleType = ImageView.ScaleType.FIT_CENTER
            frame.addView(view, FrameLayout.LayoutParams(w, h, Gravity.CENTER))
        }
        return frame
    }
}

/** Adds a widget chosen in [SomethingWidgetPicker] to the home screen. */
object SomethingWidgetAdd {
    /**
     * Puts [option] on the home screen at the chosen size, on the current page if there's room
     * (Launcher3's tap-to-add, which also opens the widget's set-up screen and binds it).
     */
    @JvmStatic
    fun toWorkspace(launcher: Launcher, option: SomethingWidgetCatalog.Option) {
        val providerInfo =
            com.android.launcher3.widget.LauncherAppWidgetProviderInfo.fromProviderInfo(
                launcher,
                option.info,
            )
        val pending =
            com.android.launcher3.widget.PendingAddWidgetInfo(
                providerInfo,
                com.android.launcher3.LauncherSettings.Favorites.CONTAINER_WIDGETS_TRAY,
            )
        // The size picked in the detail sheet (SomethingOS's widgets come in several sizes)
        pending.spanX = option.spanX
        pending.spanY = option.spanY
        pending.minSpanX = minOf(pending.minSpanX, option.spanX)
        pending.minSpanY = minOf(pending.minSpanY, option.spanY)
        launcher.accessibilityDelegate?.addToWorkspace(pending, false, null)
    }

    /** Opens the picker for the home screen. */
    @JvmStatic
    fun openPicker(launcher: Launcher) {
        SomethingWidgetPicker.show(launcher) { option -> toWorkspace(launcher, option) }
    }
}
