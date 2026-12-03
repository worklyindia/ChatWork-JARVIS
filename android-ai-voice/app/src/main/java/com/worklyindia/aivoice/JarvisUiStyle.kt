package com.worklyindia.aivoice

import android.content.Context
import android.view.Gravity
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.view.View

/**
 * Shared, theme-aware sizing for the native JARVIS settings and control screens.
 * Text and widget colors are intentionally inherited from the active Android
 * DayNight theme; this helper only normalizes touch targets and spacing.
 */
internal object JarvisUiStyle {
    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()

    fun styleButton(context: Context, button: Button): Button {
        button.isAllCaps = false
        button.setSingleLine(false)
        button.maxLines = 3
        button.ellipsize = null
        button.includeFontPadding = true
        button.textSize = 14f
        button.minHeight = dp(context, 48)
        button.minWidth = 0
        button.gravity = Gravity.CENTER
        button.setPadding(dp(context, 16), dp(context, 10), dp(context, 16), dp(context, 10))
        button.layoutParams = buttonParams(context)
        return button
    }

    fun buttonParams(context: Context): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(context, 4)
            bottomMargin = dp(context, 4)
        }

    fun styleBody(context: Context, view: TextView): TextView {
        view.textSize = 14f
        view.includeFontPadding = true
        view.setLineSpacing(dp(context, 2).toFloat(), 1f)
        return view
    }

    fun applyCardBackground(context: Context, view: View) {
        val value = TypedValue()
        if (context.theme.resolveAttribute(android.R.attr.colorBackgroundFloating, value, true)) {
            if (value.resourceId != 0) view.setBackgroundResource(value.resourceId)
            else view.setBackgroundColor(value.data)
        }
        view.elevation = dp(context, 1).toFloat()
    }

    fun scrollView(context: Context, content: ViewGroup): ScrollView =
        ScrollView(context).apply {
            isFillViewport = true
            isSmoothScrollingEnabled = true
            clipToPadding = false
            addView(
                content,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
}
