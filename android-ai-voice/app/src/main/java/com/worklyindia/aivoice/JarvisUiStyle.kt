package com.worklyindia.aivoice

import android.content.Context
import android.view.Gravity
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.CompoundButton
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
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
        val dark = (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val accent = if (dark) 0xFFFF7043.toInt() else 0xFFE4572E.toInt()
        val shape = GradientDrawable().apply {
            setColor(if (button.isEnabled) accent else if (dark) 0xFF493027.toInt() else 0xFFF2D8D0.toInt())
            cornerRadius = dp(context, 14).toFloat()
        }
        button.backgroundTintList = null
        button.background = RippleDrawable(
            ColorStateList.valueOf(if (dark) 0x44FFFFFF else 0x33000000),
            shape,
            null
        )
        button.setTextColor(if (button.isEnabled) 0xFFFFFFFF.toInt() else if (dark) 0xFFB9A39C.toInt() else 0xFF80645C.toInt())
        button.alpha = 1f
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

    /** Apply a consistent touch target and accent treatment to legacy native screens. */
    fun applyReferenceControls(activity: android.app.Activity) {
        val excluded = setOf(
            "MainActivity",
            "OfflineAiChatActivity",
            "SettingsActivity",
            "JarvisApiManagerActivity"
        )
        if (activity.javaClass.simpleName in excluded) return
        val root = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        fun visit(parent: ViewGroup) {
            for (index in 0 until parent.childCount) {
                val child = parent.getChildAt(index)
                when (child) {
                    is Button -> styleButton(activity, child)
                    is CompoundButton -> {
                        val dark = ChatWorkTheme.isDark(activity)
                        val accent = if (dark) 0xFFFF7043.toInt() else 0xFFE4572E.toInt()
                        val inactiveTrack = if (dark) 0xFF48515D.toInt() else 0xFFB8BEC7.toInt()
                        child.buttonTintList = ColorStateList.valueOf(if (dark) 0xFFECEEF2.toInt() else 0xFF252A31.toInt())
                        if (child is android.widget.Switch) {
                            child.thumbTintList = ColorStateList.valueOf(accent)
                            child.trackTintList = ColorStateList.valueOf(inactiveTrack)
                        }
                        child.minWidth = maxOf(child.minWidth, dp(activity, 52))
                        child.minHeight = maxOf(child.minHeight, dp(activity, 44))
                    }
                    is android.widget.EditText -> {
                        child.backgroundTintList = ColorStateList.valueOf(0xFFE4572E.toInt())
                        child.minHeight = maxOf(child.minHeight, dp(activity, 48))
                    }
                    is TextView -> if (child.text?.toString()?.trim() in setOf("‹", "←")) {
                        val dark = ChatWorkTheme.isDark(activity)
                        child.gravity = Gravity.CENTER
                        child.textSize = 24f
                        child.includeFontPadding = false
                        child.minWidth = dp(activity, 44)
                        child.minHeight = dp(activity, 44)
                        child.setPadding(0, 0, 0, 0)
                        (child.layoutParams as? ViewGroup.MarginLayoutParams)?.let { params ->
                            params.width = dp(activity, 44)
                            params.height = dp(activity, 44)
                            params.marginEnd = dp(activity, 8)
                            child.layoutParams = params
                        }
                        child.setTextColor(if (dark) 0xFFECEEF2.toInt() else 0xFF171816.toInt())
                        child.contentDescription = child.contentDescription ?: "Back"
                        child.background = GradientDrawable().apply {
                            setColor(if (dark) 0xFF171A1F.toInt() else android.graphics.Color.WHITE)
                            setStroke(dp(activity, 1), if (dark) 0xFF343A43.toInt() else 0xFFE3E3DE.toInt())
                            shape = GradientDrawable.OVAL
                        }
                    }
                }
                if (child is ViewGroup) visit(child)
            }
        }
        visit(root)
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
