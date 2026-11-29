package com.example.ui.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/** Global dark-mode switch; screens re-draw automatically when it changes. */
object ThemeState {
    var isDark by mutableStateOf(false)
}

val BluePrimary = Color(0xFF2563EB)
val BluePrimaryDark = Color(0xFF1D4ED8)

val TextPrimary: Color get() = if (ThemeState.isDark) Color(0xFFF1F5F9) else Color(0xFF0F172A)
val TextSecondary: Color get() = if (ThemeState.isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
val TextMuted: Color get() = if (ThemeState.isDark) Color(0xFF64748B) else Color(0xFF94A3B8)
val BackgroundLight: Color get() = if (ThemeState.isDark) Color(0xFF0F172A) else Color(0xFFF8FAFC)
val SurfaceLight: Color get() = if (ThemeState.isDark) Color(0xFF1E293B) else Color(0xFFFFFFFF)
val BorderLight: Color get() = if (ThemeState.isDark) Color(0xFF334155) else Color(0xFFE2E8F0)

val WarningRedSurface: Color get() = if (ThemeState.isDark) Color(0xFF3F1D1D) else Color(0xFFFEF2F2)
val WarningAmberSurface: Color get() = if (ThemeState.isDark) Color(0xFF3B2F12) else Color(0xFFFEF3C7)

val SuccessGreen = Color(0xFF059669)
val WarningAmber = Color(0xFFD97706)
val DangerRed = Color(0xFFDC2626)

val Blue80 = Color(0xFF93C5FD)
val BlueGrey80 = Color(0xFFCBD5E1)
val Coral80 = Color(0xFFFCA5A5)

val Blue40 = Color(0xFF2563EB)
val BlueGrey40 = Color(0xFF64748B)
val Coral40 = Color(0xFFEF4444)
val White = Color(0xFFFFFFFF)
val OffWhite = Color(0xFFF8FAFC)
val DarkSurface = Color(0xFF1E293B)
val DarkBackground = Color(0xFF0F172A)
