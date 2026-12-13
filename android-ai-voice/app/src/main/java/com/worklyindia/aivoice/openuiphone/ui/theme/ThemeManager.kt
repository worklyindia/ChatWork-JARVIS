package com.worklyindia.aivoice.openuiphone.ui.theme

import android.content.Context
import androidx.compose.runtime.compositionLocalOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AppThemeMode(val title: String, val subtitle: String) {
  OPEN_UI(
    title = "OpenUI Project Style",
    subtitle = "Фирменный стиль One UI с плавающим островком и тёмным оформлением"
  ),
  MATERIAL_3_EXPRESSIVE(
    title = "Material 3 Expressive",
    subtitle = "Динамическая тема Material You: палитра автоматически подстраивается под обои (Monet)"
  )
}

object ThemeManager {
  private const val PREFS_NAME = "openui_theme_prefs"
  private const val KEY_THEME_MODE = "app_theme_mode"

  private val _themeMode = MutableStateFlow(AppThemeMode.OPEN_UI)
  val themeMode = _themeMode.asStateFlow()

  fun init(context: Context) {
    try {
      val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      val saved = prefs.getString(KEY_THEME_MODE, AppThemeMode.OPEN_UI.name)
      val mode = try {
        AppThemeMode.valueOf(saved ?: AppThemeMode.OPEN_UI.name)
      } catch (_: Exception) {
        AppThemeMode.OPEN_UI
      }
      _themeMode.value = mode
    } catch (_: Exception) {}
  }

  fun setThemeMode(context: Context, mode: AppThemeMode) {
    _themeMode.value = mode
    try {
      val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      prefs.edit().putString(KEY_THEME_MODE, mode.name).apply()
    } catch (_: Exception) {}
  }
}

val LocalAppThemeMode = compositionLocalOf { AppThemeMode.OPEN_UI }
