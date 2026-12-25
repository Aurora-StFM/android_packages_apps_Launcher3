/*
 * SPDX-FileCopyrightText: 2026 The SomethingOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.launcher3.somethingos

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.Launcher
import com.android.launcher3.R
import com.android.launcher3.views.BaseDragLayer
import kotlin.math.roundToInt

/**
 * A sheet sliding up from the bottom over a dimmed home screen, in NothingOS's colours: the base of
 * the widget picker and its detail sheet. Back, a tap on the dimmed part or [close] closes it.
 */
abstract class SomethingSheet(protected val launcher: Launcher, private val fullHeight: Boolean) :
    AbstractFloatingView(launcher, null) {

    protected val density = resources.displayMetrics.density
    protected val night =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    /** Sheet, card (tiles, search field) and text colours. */
    protected val sheetColour = if (night) 0xFF1B1B1B.toInt() else 0xFFF2F2F2.toInt()
    protected val cardColour = if (night) 0xFF2B2B2B.toInt() else 0xFFFFFFFF.toInt()
    protected val textColour = if (night) 0xFFFFFFFF.toInt() else 0xFF1B1B1B.toInt()
    protected val secondaryTextColour = if (night) 0xFFB3B3B3.toInt() else 0xFF5C5C5C.toInt()

    /** The sheet itself; subclasses fill it. */
    protected val sheet = LinearLayout(launcher)

    init {
        orientation = VERTICAL
        setBackgroundColor(0x99000000.toInt())
        // A tap on the dimmed home screen closes it
        setOnClickListener { close(true) }
        sheet.orientation = VERTICAL
        sheet.isClickable = true // touches on the sheet stay on it
        sheet.background =
            GradientDrawable().apply {
                val r = 28 * density
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setColor(sheetColour)
            }
        val insets = launcher.deviceProfile.insets
        sheet.setPadding(0, if (fullHeight) dp(8) else dp(8), 0, insets.bottom + dp(12))
        // Pushed to the bottom: a spacer takes the rest (full height: just the status bar)
        val spacer = View(launcher)
        addView(
            spacer,
            LayoutParams(
                LayoutParams.MATCH_PARENT,
                if (fullHeight) insets.top + dp(8) else 0,
                if (fullHeight) 0f else 1f,
            ),
        )
        addView(
            sheet,
            LayoutParams(
                LayoutParams.MATCH_PARENT,
                if (fullHeight) 0 else LayoutParams.WRAP_CONTENT,
                if (fullHeight) 1f else 0f,
            ),
        )
        // The grab handle
        val handle = View(launcher)
        handle.background =
            GradientDrawable().apply {
                cornerRadius = 2 * density
                setColor(secondaryTextColour)
            }
        sheet.addView(
            handle,
            LinearLayout.LayoutParams(dp(32), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(12)
            },
        )
    }

    protected fun dp(value: Int) = (value * density).roundToInt()

    protected fun text(size: Float, colour: Int = textColour): TextView =
        TextView(launcher).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            setTextColor(colour)
        }

    /** Adds this to the launcher's drag layer and slides the sheet up. */
    fun open() {
        AbstractFloatingView.closeOpenViews(launcher, false, TYPE_ACTION_POPUP or TYPE_WIDGET_RESIZE_FRAME)
        val lp = BaseDragLayer.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        lp.ignoreInsets = true
        launcher.dragLayer.addView(this, lp)
        mIsOpen = true
        alpha = 0f
        sheet.translationY = resources.displayMetrics.heightPixels.toFloat()
        animate().alpha(1f).setDuration(DURATION).start()
        sheet.animate().translationY(0f).setDuration(DURATION).start()
    }

    override fun handleClose(animate: Boolean) {
        if (!mIsOpen) return
        mIsOpen = false
        hideKeyboard()
        if (!animate) {
            launcher.dragLayer.removeView(this)
            return
        }
        animate().alpha(0f).setDuration(DURATION).start()
        sheet
            .animate()
            .translationY(sheet.height.toFloat())
            .setDuration(DURATION)
            .withEndAction { launcher.dragLayer.removeView(this) }
            .start()
    }

    protected fun hideKeyboard() {
        launcher
            .getSystemService(InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(windowToken, 0)
    }

    override fun isOfType(type: Int): Boolean = (type and TYPE_WIDGETS_BOTTOM_SHEET) != 0

    // Touches go to the sheet's own views; nothing for the home screen behind it
    override fun onControllerInterceptTouchEvent(ev: MotionEvent): Boolean = false

    companion object {
        const val DURATION = 250L
    }
}

/**
 * The widget picker, NothingOS style (docs/design/home-screen.md): a full-height sheet titled
 * Widgets with a search field and a grid of tiles. Each tile shows a widget (SomethingOS's own) or
 * an app (its widgets) with a live preview peeking out of its corner; tapping it opens
 * [SomethingWidgetDetailSheet] to choose a size or widget and add it with [onAdd]. The home screen
 * and the tablet widget area both use it.
 */
class SomethingWidgetPicker
private constructor(
    launcher: Launcher,
    fits: ((SomethingWidgetCatalog.Option) -> Boolean)?,
    private val onAdd: (SomethingWidgetCatalog.Option) -> Unit,
) : SomethingSheet(launcher, fullHeight = true) {

    /** Everything, or (with [fits]) only the sizes and widgets that fit where it's going. */
    private val entries =
        SomethingWidgetCatalog.load(launcher).mapNotNull { entry ->
            if (fits == null) entry
            else entry.options.filter(fits).takeIf { it.isNotEmpty() }?.let { entry.copy(options = it) }
        }
    private val adapter = TileAdapter()

    init {
        val title = text(20f)
        title.setText(R.string.somethingos_widgets_title)
        title.gravity = Gravity.CENTER
        sheet.addView(
            title,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(16)
            },
        )
        sheet.addView(
            searchField(),
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(48)).apply {
                leftMargin = dp(20)
                rightMargin = dp(20)
                bottomMargin = dp(12)
            },
        )
        val list = RecyclerView(launcher)
        val columns = (resources.displayMetrics.widthPixels / density / TILE_MIN_WIDTH_DP).toInt().coerceAtLeast(2)
        list.layoutManager =
            GridLayoutManager(launcher, columns).apply {
                // App rows take the whole width
                spanSizeLookup =
                    object : GridLayoutManager.SpanSizeLookup() {
                        override fun getSpanSize(position: Int) =
                            if (adapter.isRow(position)) columns else 1
                    }
            }
        list.adapter = adapter
        list.clipToPadding = false
        list.setPadding(dp(14), 0, dp(14), dp(8))
        sheet.addView(list, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        adapter.show(entries)
    }

    private fun searchField(): View {
        val row = LinearLayout(launcher)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.background =
            GradientDrawable().apply {
                cornerRadius = 24 * density
                setColor(cardColour)
            }
        row.setPadding(dp(16), 0, dp(16), 0)
        val icon = ImageView(launcher)
        icon.setImageResource(R.drawable.ic_allapps_search)
        icon.imageTintList = ColorStateList.valueOf(textColour)
        row.addView(icon, LinearLayout.LayoutParams(dp(20), dp(20)))
        val field = EditText(launcher)
        field.background = null
        field.setHint(R.string.somethingos_widgets_search)
        field.setHintTextColor(secondaryTextColour)
        field.setTextColor(textColour)
        field.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        field.isSingleLine = true
        field.gravity = Gravity.CENTER
        field.addTextChangedListener(
            object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

                override fun afterTextChanged(s: Editable?) {
                    adapter.show(SomethingWidgetCatalog.filter(entries, s?.toString().orEmpty()))
                }
            }
        )
        row.addView(field, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = dp(20) })
        return row
    }

    private fun openEntry(entry: SomethingWidgetCatalog.Entry) {
        hideKeyboard()
        SomethingWidgetDetailSheet(launcher, entry.title, entry.options, startIndex = 0) { option ->
                // Close both sheets, then add (the widget may open its set-up screen)
                close(false)
                onAdd(option)
            }
            .open()
    }

    /** SomethingOS's own widgets as tiles, then other apps as full-width rows (as NothingOS). */
    private inner class TileAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private var shown: List<SomethingWidgetCatalog.Entry> = emptyList()

        fun show(list: List<SomethingWidgetCatalog.Entry>) {
            shown = list
            @Suppress("NotifyDataSetChanged") notifyDataSetChanged()
        }

        fun isRow(position: Int) = shown.getOrNull(position)?.own == false

        override fun getItemCount() = shown.size

        override fun getItemViewType(position: Int) = if (isRow(position)) TYPE_ROW else TYPE_TILE

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
            if (viewType == TYPE_ROW) RowHolder() else TileHolder()

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (holder) {
                is TileHolder -> holder.bind(shown[position])
                is RowHolder -> holder.bind(shown[position])
            }
        }
    }

    private inner class TileHolder : RecyclerView.ViewHolder(LinearLayout(launcher)) {
        private val card = PreviewCard(launcher, cardColour, peek = true)
        private val label = text(13f)

        init {
            val root = itemView as LinearLayout
            root.orientation = LinearLayout.VERTICAL
            root.layoutParams = RecyclerView.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            root.setPadding(dp(6), dp(6), dp(6), dp(10))
            root.addView(card, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            label.gravity = Gravity.CENTER
            label.maxLines = 1
            label.ellipsize = android.text.TextUtils.TruncateAt.END
            root.addView(
                label,
                LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(8)
                },
            )
        }

        fun bind(entry: SomethingWidgetCatalog.Entry) {
            label.text = entry.title
            card.show(entry.options.first(), entry.icon)
            card.setOnClickListener { openEntry(entry) }
        }
    }

    /** An app: its icon, name and how many widgets it has; opens the detail sheet. */
    private inner class RowHolder : RecyclerView.ViewHolder(LinearLayout(launcher)) {
        private val icon = ImageView(launcher)
        private val name = text(15f)
        private val count = text(12f, secondaryTextColour)

        init {
            val root = itemView as LinearLayout
            root.orientation = LinearLayout.HORIZONTAL
            root.gravity = Gravity.CENTER_VERTICAL
            root.layoutParams =
                RecyclerView.LayoutParams(LayoutParams.MATCH_PARENT, dp(64)).apply {
                    setMargins(dp(6), dp(2), dp(6), dp(2))
                }
            root.background =
                GradientDrawable().apply {
                    cornerRadius = 16 * density
                    setColor(cardColour)
                }
            root.setPadding(dp(16), 0, dp(16), 0)
            root.addView(icon, LinearLayout.LayoutParams(dp(32), dp(32)))
            val texts = LinearLayout(launcher)
            texts.orientation = LinearLayout.VERTICAL
            texts.addView(name)
            texts.addView(count)
            name.maxLines = 1
            name.ellipsize = android.text.TextUtils.TruncateAt.END
            root.addView(texts, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(14) })
        }

        fun bind(entry: SomethingWidgetCatalog.Entry) {
            icon.setImageDrawable(entry.icon)
            name.text = entry.title
            count.text =
                resources.getQuantityString(
                    R.plurals.somethingos_widgets_count,
                    entry.options.size,
                    entry.options.size,
                )
            itemView.setOnClickListener { openEntry(entry) }
        }
    }

    companion object {
        /** Tiles are at least this wide: two columns on phones, more on tablets. */
        private const val TILE_MIN_WIDTH_DP = 170
        private const val TYPE_TILE = 0
        private const val TYPE_ROW = 1

        /**
         * Opens the picker; [onAdd] gets the widget and size chosen. With [fits], only the sizes
         * it accepts are offered (the widget area offers only what fits it).
         */
        @JvmStatic
        @JvmOverloads
        fun show(
            launcher: Launcher,
            fits: ((SomethingWidgetCatalog.Option) -> Boolean)? = null,
            onAdd: (SomethingWidgetCatalog.Option) -> Unit,
        ) {
            SomethingWidgetPicker(launcher, fits, onAdd).open()
        }
    }
}

/**
 * A rounded card with a widget's preview. In the picker's tiles ([peek]) the preview sits in the
 * lower right, cut off by the card's corner, under the widget's (or app's) icon, as NothingOS
 * shows them; in the detail sheet it's the whole widget at its size, centred.
 */
class PreviewCard(private val launcher: Launcher, colour: Int, private val peek: Boolean) :
    FrameLayout(launcher) {
    private val density = resources.displayMetrics.density
    private val icon = ImageView(launcher)
    private var preview: View? = null
    private var option: SomethingWidgetCatalog.Option? = null

    init {
        background =
            GradientDrawable().apply {
                cornerRadius = 22 * density
                setColor(if (peek) colour else 0)
            }
        clipToOutline = true
        outlineProvider =
            object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, 22 * density)
                }
            }
        if (peek) {
            val size = (20 * density).roundToInt()
            val margin = (12 * density).roundToInt()
            addView(icon, LayoutParams(size, size).apply { setMargins(margin, margin, 0, 0) })
        } else {
            clipToOutline = false
        }
    }

    fun show(option: SomethingWidgetCatalog.Option, icon: android.graphics.drawable.Drawable?) {
        this.option = option
        this.icon.setImageDrawable(icon)
        preview?.let { removeView(it) }
        val view = SomethingWidgetCatalog.preview(launcher, option, this)
        // Not interactive here: taps go to the card
        view.isClickable = false
        view.isFocusable = false
        preview = view
        val lp = view.layoutParams
        addView(view, 0, LayoutParams(lp.width, lp.height))
        requestLayout()
    }

    // The preview is a picture here: taps go to the card, not the widget's views
    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = true

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height =
            if (peek) (width * TILE_ASPECT).roundToInt()
            else {
                // Fit the whole widget in the space given, at most its real size
                val p = preview?.layoutParams
                val maxHeight =
                    if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE
                    else MeasureSpec.getSize(heightMeasureSpec)
                if (p == null || p.width <= 0 || p.height <= 0) minOf(width, maxHeight)
                else {
                    val scale = minOf(1f, width / p.width.toFloat(), maxHeight / p.height.toFloat())
                    (p.height * scale).roundToInt()
                }
            }
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
        )
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val view = preview ?: return
        val option = option ?: return
        val w = width.toFloat()
        val h = height.toFloat()
        val pw = view.layoutParams.width.toFloat().coerceAtLeast(1f)
        val ph = view.layoutParams.height.toFloat().coerceAtLeast(1f)
        val scale: Float
        if (peek) {
            // One cell is about 45% of the tile: a 2 x 2 fills most of it and runs off the corner
            val cell = pw / option.spanX
            scale = w * PEEK_CELL / cell
            view.pivotX = 0f
            view.pivotY = 0f
            view.translationX = w * PEEK_LEFT
            view.translationY = h * PEEK_TOP
        } else {
            scale = minOf(1f, w / pw, h / ph)
            view.pivotX = 0f
            view.pivotY = 0f
            view.translationX = (w - pw * scale) / 2
            view.translationY = (h - ph * scale) / 2
        }
        view.scaleX = scale
        view.scaleY = scale
    }

    private companion object {
        const val TILE_ASPECT = 0.82f
        const val PEEK_CELL = 0.42f
        const val PEEK_LEFT = 0.3f
        const val PEEK_TOP = 0.28f
    }
}

/**
 * The sheet a picker tile or app row opens, as on NothingOS: the name and a close button, a
 * carousel of the widget's sizes (SomethingOS's own widgets) or the app's widgets, with the
 * neighbours peeking in from the sides, then the centred one's name, size and description and page
 * dots. Tapping the centred widget uses it ([onPick]); tapping a neighbour brings it to the centre.
 */
class SomethingWidgetDetailSheet(
    launcher: Launcher,
    title: CharSequence,
    private val options: List<SomethingWidgetCatalog.Option>,
    startIndex: Int,
    private val onPick: (SomethingWidgetCatalog.Option) -> Unit,
) : SomethingSheet(launcher, fullHeight = false) {

    private var page = startIndex.coerceIn(0, (options.size - 1).coerceAtLeast(0))
    private val dots = LinearLayout(launcher)
    private val name = text(15f)
    private val size = text(13f, secondaryTextColour)
    private val description = text(13f, secondaryTextColour)
    private val screenWidth = resources.displayMetrics.widthPixels
    /** A carousel page: about 40% of the screen, so both neighbours peek in. */
    private val pageWidth = minOf(dp(PAGE_MAX_DP), (screenWidth * PAGE_OF_SCREEN).roundToInt())
    private val pager = RecyclerView(launcher)
    private val snap = androidx.recyclerview.widget.LinearSnapHelper()

    init {
        // Title row: the name, centred, and a close button
        val header = FrameLayout(launcher)
        val heading = text(18f)
        heading.text = title
        heading.gravity = Gravity.CENTER
        header.addView(heading, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        val closeButton = ImageView(launcher)
        closeButton.setImageResource(R.drawable.somethingos_ic_close)
        closeButton.imageTintList = ColorStateList.valueOf(textColour)
        closeButton.contentDescription = launcher.getString(android.R.string.cancel)
        closeButton.setPadding(dp(12), dp(12), dp(12), dp(12))
        closeButton.setOnClickListener { close(true) }
        header.addView(closeButton, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = dp(8) })
        sheet.addView(header, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(16) })

        // The carousel: padded so the first and last pages can be centred
        pager.layoutManager = LinearLayoutManager(launcher, LinearLayoutManager.HORIZONTAL, false)
        pager.adapter = PageAdapter()
        pager.clipToPadding = false
        val side = ((screenWidth - pageWidth) / 2).coerceAtLeast(0)
        pager.setPadding(side, 0, side, 0)
        snap.attachToRecyclerView(pager)
        pager.addOnScrollListener(
            object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    val centre = snap.findSnapView(recyclerView.layoutManager) ?: return
                    val centred = recyclerView.getChildAdapterPosition(centre)
                    if (centred >= 0 && centred != page) {
                        page = centred
                        showCurrent()
                    }
                }
            }
        )
        sheet.addView(pager, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, pageWidth))
        (pager.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(page, 0)

        // The centred widget's name, size and description
        for (view in listOf(name, size, description)) {
            view.gravity = Gravity.CENTER
            sheet.addView(
                view,
                LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(2)
                    leftMargin = dp(24)
                    rightMargin = dp(24)
                },
            )
        }
        (name.layoutParams as LinearLayout.LayoutParams).topMargin = dp(24)

        // Page dots (only with more than one page)
        dots.orientation = LinearLayout.HORIZONTAL
        dots.gravity = Gravity.CENTER
        if (options.size > 1) {
            repeat(options.size) {
                dots.addView(View(launcher), LinearLayout.LayoutParams(dp(5), dp(5)).apply { setMargins(dp(3), 0, dp(3), 0) })
            }
        }
        sheet.addView(dots, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(20)).apply { topMargin = dp(16) })
        showCurrent()
    }

    private fun showCurrent() {
        val option = options.getOrNull(page) ?: return
        name.text = option.label
        size.text = launcher.getString(R.string.somethingos_widgets_size, option.spanX, option.spanY)
        description.text = option.description
        description.visibility = if (option.description.isNullOrBlank()) GONE else VISIBLE
        for (i in 0 until dots.childCount) {
            dots.getChildAt(i).background =
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (i == page) textColour else secondaryTextColour)
                }
        }
    }

    private fun tapped(position: Int) {
        if (position == page) {
            val option = options.getOrNull(position) ?: return
            close(false)
            onPick(option)
        } else {
            pager.smoothScrollToPosition(position)
        }
    }

    private inner class PageAdapter : RecyclerView.Adapter<PageHolder>() {
        override fun getItemCount() = options.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = PageHolder()

        override fun onBindViewHolder(holder: PageHolder, position: Int) =
            holder.bind(options[position], position)
    }

    private inner class PageHolder : RecyclerView.ViewHolder(FrameLayout(launcher)) {
        private val card = PreviewCard(launcher, cardColour, peek = false)

        init {
            val root = itemView as FrameLayout
            root.layoutParams = RecyclerView.LayoutParams(pageWidth, pageWidth)
            val inset = dp(10)
            root.setPadding(inset, inset, inset, inset)
            root.addView(card, FrameLayout.LayoutParams(pageWidth - 2 * inset, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }

        fun bind(option: SomethingWidgetCatalog.Option, position: Int) {
            card.show(option, null)
            card.setOnClickListener { tapped(position) }
        }
    }

    private companion object {
        const val PAGE_MAX_DP = 260
        const val PAGE_OF_SCREEN = 0.42f
    }
}
