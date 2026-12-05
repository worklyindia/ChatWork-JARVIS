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
        button.maxLines = 2
        button.ellipsize = android.text.TextUtils.TruncateAt.END
        button.includeFontPadding = false
        button.textSize = 14f
        button.minHeight = dp(context, 48)
        button.minWidth = 0
        button.gravity = Gravity.CENTER
        button.setPadding(dp(context, 14), dp(context, 8), dp(context, 14), dp(context, 8))
        val dark = (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val fill = if (dark) 0xFF222B36.toInt() else 0xFFE9EEF3.toInt()
        val stroke = if (dark) 0xFF465566.toInt() else 0xFFC9D3DD.toInt()
        val disabledFill = if (dark) 0xFF1B2027.toInt() else 0xFFE9EAEC.toInt()
        val shape = GradientDrawable().apply {
            setColor(if (button.isEnabled) fill else disabledFill)
            setStroke(dp(context, 1), if (button.isEnabled) stroke else if (dark) 0xFF343B44.toInt() else 0xFFD6DADF.toInt())
            cornerRadius = dp(context, 12).toFloat()
        }
        (button.layoutParams as? ViewGroup.MarginLayoutParams)?.let { params ->
            if (params.height > dp(context, 64)) params.height = ViewGroup.LayoutParams.WRAP_CONTENT
            params.topMargin = minOf(params.topMargin, dp(context, 6))
            params.bottomMargin = minOf(params.bottomMargin, dp(context, 6))
            button.layoutParams = params
        }
        button.backgroundTintList = null
        button.background = RippleDrawable(
            ColorStateList.valueOf(if (dark) 0x33FFFFFF else 0x22000000),
            shape,
            null
        )
        button.setTextColor(
            if (button.isEnabled) if (dark) 0xFFF1F4F7.toInt() else 0xFF1D2935.toInt()
            else if (dark) 0xFF77818D.toInt() else 0xFF8A929B.toInt()
        )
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
        val excluded = setOf("OfflineAiChatActivity")
        if (activity.javaClass.simpleName in excluded) return
        val root = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        fun visit(parent: ViewGroup) {
            for (index in 0 until parent.childCount) {
                val child = parent.getChildAt(index)
                when (child) {
                    is Button -> styleButton(activity, child)
                    is CompoundButton -> {
                        val dark = ChatWorkTheme.isDark(activity)
                        val accent = if (dark) 0xFF7DD3FC.toInt() else 0xFF1879B8.toInt()
                        val offThumb = if (dark) 0xFF9AA5B1.toInt() else 0xFF737E89.toInt()
                        val offTrack = if (dark) 0xFF3B4652.toInt() else 0xFFD1D8DF.toInt()
                        val disabledThumb = if (dark) 0xFF626B75.toInt() else 0xFFAEB5BC.toInt()
                        val disabledTrack = if (dark) 0xFF292F37.toInt() else 0xFFE2E5E8.toInt()
                        child.buttonTintList = ColorStateList.valueOf(if (dark) 0xFFECEEF2.toInt() else 0xFF252A31.toInt())
                        if (child is android.widget.Switch) {
                            // Keep only the native thumb + pill track; remove theme/OEM
                            // background containers that make the toggle look boxed.
                            child.background = null
                            child.backgroundTintList = null
                            child.elevation = 0f
                            child.showText = false
                            child.splitTrack = false
                            child.switchMinWidth = dp(activity, 42)
                            child.setPadding(0, 0, 0, 0)
                            child.thumbTintList = ColorStateList(
                                arrayOf(
                                    intArrayOf(-android.R.attr.state_enabled),
                                    intArrayOf(android.R.attr.state_checked),
                                    intArrayOf()
                                ),
                                intArrayOf(disabledThumb, accent, offThumb)
                            )
                            child.trackTintList = ColorStateList(
                                arrayOf(
                                    intArrayOf(-android.R.attr.state_enabled),
                                    intArrayOf(android.R.attr.state_checked),
                                    intArrayOf()
                                ),
                                intArrayOf(disabledTrack, if (dark) 0x667DD3FC else 0x661879B8, offTrack)
                            )
                            child.showText = false
                            child.minWidth = dp(activity, 48)
                        }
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
