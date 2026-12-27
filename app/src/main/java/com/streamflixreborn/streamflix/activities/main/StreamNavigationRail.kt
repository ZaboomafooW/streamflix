package com.streamflixreborn.streamflix.activities.main

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.streamflixreborn.streamflix.R

internal enum class Destination(val id: Int, val caption: Int) {
    SEARCH(R.id.search, R.string.main_menu_search),
    HOME(R.id.home, R.string.main_menu_home),
    SHOWS(R.id.tv_shows, R.string.main_menu_tv_shows),
    MOVIES(R.id.movies, R.string.main_menu_movies),
    FAVORITES(R.id.favorites, R.string.main_menu_favorites),
    SETTINGS(R.id.settings, R.string.main_menu_settings)
}

internal class StreamNavigationRail(
    context: Context,
    private val destinations: MutableMap<Destination, View>,
    select: (Destination) -> Unit,
    leave: () -> Unit
) : LinearLayout(context) {
    companion object {
        const val WIDTH = 56
        const val EXPANDED_WIDTH = 164
    }

    private val ink = Color.rgb(18, 33, 54)
    private val mint = Color.rgb(139, 240, 205)
    private val bounds = Rect()
    private var fraction = 0f
    private var animation: ValueAnimator? = null
    var expanded = false
        private set

    val scrim = View(context).apply {
        setBackgroundColor(Color.BLACK)
        alpha = 0f
        visibility = INVISIBLE
        isFocusable = false
        setOnClickListener { leave() }
    }

    private fun dp(value: Int) = (resources.displayMetrics.density * value + 0.5f).toInt()

    init {
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                val radius = dp(18) * fraction
                outline.setRoundRect(-radius.toInt(), 0, bounds.right, view.height, radius)
            }
        }
        clipToOutline = true
        orientation = VERTICAL
        setBackgroundColor(ink)
        setPadding(dp(6), dp(18), dp(6), dp(12))
        val focused = intArrayOf(android.R.attr.state_focused)
        val selected = intArrayOf(android.R.attr.state_selected)
        val colors = ColorStateList(arrayOf(focused, selected, intArrayOf()), intArrayOf(ink, mint, Color.WHITE))
        val entries = Destination.values()
        for (entry in entries) {
            if (entry == Destination.SETTINGS) addView(View(context), LayoutParams(1, 0, 1f))
            val icon = when (entry) {
                Destination.SEARCH -> R.drawable.ic_menu_search
                Destination.HOME -> R.drawable.ic_menu_home
                Destination.SHOWS -> R.drawable.ic_menu_tv
                Destination.MOVIES -> R.drawable.ic_menu_movie
                Destination.FAVORITES -> R.drawable.ic_favorite_enable
                Destination.SETTINGS -> R.drawable.ic_menu_settings
            }
            val item = TextView(context).apply {
                isFocusable = true
                gravity = Gravity.CENTER_VERTICAL
                contentDescription = context.getString(entry.caption)
                text = context.getString(entry.caption)
                textSize = 16f
                setSingleLine()
                setPadding(dp(10), 0, 0, 0)
                val drawable = context.getDrawable(icon)!!.mutate()
                drawable.setBounds(0, 0, dp(24), dp(24))
                drawable.setTintList(colors)
                setCompoundDrawables(drawable, null, null, null)
                compoundDrawablePadding = dp(20)
                setTextColor(colors)
                background = StateListDrawable().apply {
                    fun pill(color: Int) = GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(color) }
                    addState(focused, pill(mint))
                    addState(selected, pill(Color.rgb(34, 114, 109)))
                }
                setOnClickListener { select(entry) }
                setOnKeyListener { _, key, event ->
                    when (key) {
                        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (event.action == KeyEvent.ACTION_DOWN) {
                                val step = if (key == KeyEvent.KEYCODE_DPAD_DOWN) 1 else -1
                                entries.getOrNull(entry.ordinal + step)?.let { destinations[it]?.requestFocus() }
                            }
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            if (event.action == KeyEvent.ACTION_DOWN) leave()
                            true
                        }
                        else -> false
                    }
                }
            }
            destinations[entry] = item
            addView(item, LayoutParams(-1, dp(40)))
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        drawExpansion(fraction)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && event.x >= bounds.right) return false
        return super.dispatchTouchEvent(event)
    }

    fun expand(open: Boolean) {
        if (expanded == open) return
        expanded = open
        animation?.cancel()
        scrim.visibility = VISIBLE
        animation = ValueAnimator.ofFloat(fraction, if (open) 1f else 0f).apply {
            duration = 140L
            addUpdateListener { drawExpansion(it.animatedValue as Float) }
            start()
        }
    }

    private fun drawExpansion(value: Float) {
        fraction = value
        bounds.set(0, 0, dp(WIDTH) + ((width - dp(WIDTH)) * value).toInt(), height)
        clipBounds = bounds
        invalidateOutline()
        scrim.alpha = 0.52f * value
        if (!expanded && value == 0f) scrim.visibility = INVISIBLE
    }

    fun dispose() {
        animation?.cancel()
    }
}
