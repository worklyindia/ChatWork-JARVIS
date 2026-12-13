package com.worklyindia.aivoice

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.util.WeakHashMap

/** Shared palette and edge-to-edge window handling for every native ChatWork screen. */
internal object ChatWorkTheme {
    private val basePadding = WeakHashMap<View, IntArray>()

    fun isDark(activity: Activity): Boolean =
        (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    fun color(activity: Activity, lightColor: Int): Int {
        if (!isDark(activity)) return lightColor
        return when (lightColor) {
            0xFFF2F2EF.toInt(), 0xFFF2F2F7.toInt(), 0xFFF8FAFC.toInt(),
            0xFFF4F7FB.toInt(), 0xFFF4F7FF.toInt(), 0xFFF5FBF6.toInt() -> 0xFF0E1013.toInt()
            0xFFFFFFFF.toInt() -> 0xFF171A1F.toInt()
            0xFF171816.toInt() -> 0xFFECEEF2.toInt()
            0xFF5F605A.toInt(), 0xFF777870.toInt() -> 0xFF9BA3AF.toInt()
            0xFFE3E3DE.toInt(), 0xFFDADAD4.toInt() -> 0xFF2A2F37.toInt()
            0xFFE5EAF1.toInt(), 0xFFE8EDF4.toInt(), 0xFFD8E0EA.toInt() -> 0xFF1B293B.toInt()
            0xFFEAF1FA.toInt() -> 0xFF2B3B52.toInt()
            0xFFF7F9FC.toInt() -> 0xFF202F43.toInt()
            0xFF142033.toInt(), 0xFF26364B.toInt() -> 0xFFE8EEF7.toInt()
            0xFF65748B.toInt(), 0xFF536276.toInt(), 0xFF8491A3.toInt() -> 0xFFB5C1D1.toInt()
            else -> lightColor
        }
    }

    private val statusBarScrims = WeakHashMap<View, android.graphics.drawable.GradientDrawable>()

    private fun installStatusBarScrim(activity: Activity) {
        val decor = activity.window.decorView
        val color = if (isDark(activity)) 0xFF0E1013.toInt() else 0xFFF2F2EF.toInt()
        fun shade(alpha: Int) = android.graphics.Color.argb(
            alpha,
            android.graphics.Color.red(color),
            android.graphics.Color.green(color),
            android.graphics.Color.blue(color)
        )
        val scrim = statusBarScrims[decor] ?: android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(shade(0x66), shade(0x33), android.graphics.Color.TRANSPARENT)
        ).also {
            statusBarScrims[decor] = it
            decor.overlay.add(it)
        }

        fun updateBounds(topInset: Int) {
            val height = topInset.coerceAtLeast((24 * activity.resources.displayMetrics.density).toInt())
            scrim.setBounds(0, 0, decor.width, height + (6 * activity.resources.displayMetrics.density).toInt())
            decor.invalidate()
        }

        decor.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            val insets = androidx.core.view.ViewCompat.getRootWindowInsets(view)
            val top = insets?.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars())?.top
                ?: (24 * activity.resources.displayMetrics.density).toInt()
            updateBounds(top)
        }
        decor.post {
            val top = androidx.core.view.ViewCompat.getRootWindowInsets(decor)
                ?.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars())?.top
                ?: (24 * activity.resources.displayMetrics.density).toInt()
            updateBounds(top)
        }
    }

    fun applyWindow(activity: Activity) {
        val dark = isDark(activity)
        val bar = if (dark) 0xFF0E1013.toInt() else 0xFFF2F2EF.toInt()
        WindowCompat.setDecorFitsSystemWindows(activity.window, false)
        activity.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)
        activity.window.statusBarColor = Color.TRANSPARENT
        activity.window.navigationBarColor = Color.TRANSPARENT
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            activity.window.isNavigationBarContrastEnforced = false
            activity.window.isStatusBarContrastEnforced = false
        }
        WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        activity.window.decorView.setBackgroundColor(bar)
        installStatusBarScrim(activity)
    }

    /**
     * Android 15+ enforces edge-to-edge for targetSdk 35+. Apply safe insets to
     * the Activity content host after setContentView, not before onCreate.
     * This keeps headers, text fields and buttons below system bars on every
     * current and future Activity while preserving the full-screen background.
     */
    fun applyContentInsets(activity: Activity) {
        val host = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        if (host.childCount == 0) return
        // Apply safe-area padding to the page root, not the transparent Android
        // content host. The root background then continues behind the transparent
        // status bar while its actual controls remain below the system icons.
        val content = host.getChildAt(0)
        // Apply the same safe-area inset to ComposeView and native roots.
        // This prevents Compose headers from sliding underneath the clock/network
        // icons. The decor background and subtle scrim remain visible in the bar.
        fun hideHorizontalScrollbars(view: View) {
            view.isHorizontalScrollBarEnabled = false
            if (view is ViewGroup) {
                for (index in 0 until view.childCount) hideHorizontalScrollbars(view.getChildAt(index))
            }
        }
        hideHorizontalScrollbars(content)
        if (!basePadding.containsKey(content)) {
            basePadding[content] = intArrayOf(
                content.paddingLeft, content.paddingTop,
                content.paddingRight, content.paddingBottom
            )
        }
        val initial = basePadding[content] ?: return
        ViewCompat.setOnApplyWindowInsetsListener(content) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            // Compose draws its page surface edge-to-edge. Do not inset the
            // ComposeView itself at the top: doing so leaves the decor's opaque
            // window background behind the status bar instead of the live page.
            // Compose screens inset their own toolbar/control rows instead.
            val topInset = if (content is androidx.compose.ui.platform.ComposeView) 0 else bars.top
            view.setPadding(
                initial[0] + bars.left,
                initial[1] + topInset,
                initial[2] + bars.right,
                initial[3] + bars.bottom
            )
            insets
        }
        ViewCompat.requestApplyInsets(content)
    }
}
