package com.Shyam.xplayer.util

import android.app.Activity
import android.content.Context
import android.graphics.Color as AndroidColor
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.core.view.WindowCompat

enum class AppThemeMode(val id: Int, val label: String) {
    AMOLED_DARK(0, "Deep AMOLED Dark"),
    MATERIAL_DARK(1, "Material Dark"),
    LIGHT(2, "Light Mode");

    companion object {
        fun fromId(id: Int): AppThemeMode = entries.firstOrNull { it.id == id } ?: AMOLED_DARK
    }
}

data class XPlayerPalette(
    val mode: AppThemeMode,
    val isLight: Boolean,
    val backgroundInt: Int,
    val surfaceInt: Int,
    val cardInt: Int,
    val cardHighlightInt: Int,
    val textPrimaryInt: Int,
    val textSecondaryInt: Int,
    val accentInt: Int,
    val borderHighlightInt: Int,
    val background: Color,
    val surface: Color,
    val surfaceContainerHigh: Color,
    val card: Color,
    val cardHighlight: Color,
    val pillSurface: Color,
    val activePill: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color,
    val onAccent: Color,
    val sage: Color,
    val coral: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val outlineVariant: Color,
    val borderStrong: Color,
    val colorScheme: ColorScheme
)

object ThemeManager {
    private const val PREFS_NAME = "XPlayerSettings"
    private const val KEY_THEME_MODE = "app_theme_mode"

    fun getThemeMode(context: Context): AppThemeMode {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return AppThemeMode.fromId(prefs.getInt(KEY_THEME_MODE, 0))
    }

    fun setThemeMode(context: Context, mode: AppThemeMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_THEME_MODE, mode.id)
            .apply()
    }

    fun getPalette(context: Context): XPlayerPalette {
        return when (getThemeMode(context)) {
            AppThemeMode.AMOLED_DARK -> XPlayerPalette(
                mode = AppThemeMode.AMOLED_DARK,
                isLight = false,
                backgroundInt = AndroidColor.parseColor("#0B0B10"),
                surfaceInt = AndroidColor.parseColor("#14141D"),
                cardInt = AndroidColor.parseColor("#161620"),
                cardHighlightInt = AndroidColor.parseColor("#1C1C2A"),
                textPrimaryInt = AndroidColor.parseColor("#F2F3FA"),
                textSecondaryInt = AndroidColor.parseColor("#9497AD"),
                accentInt = AndroidColor.parseColor("#A8B4FF"),
                borderHighlightInt = AndroidColor.parseColor("#A8B4FF"),
                background = Color(0xFF0B0B10),
                surface = Color(0xFF14141D),
                surfaceContainerHigh = Color(0xFF1E1E2B),
                card = Color(0xFF161620),
                cardHighlight = Color(0xFF1C1C2A),
                pillSurface = Color(0xFF191924),
                activePill = Color(0xFF272738),
                textPrimary = Color(0xFFF2F3FA),
                textSecondary = Color(0xFF9497AD),
                accent = Color(0xFFA8B4FF),
                onAccent = Color(0xFF121633),
                sage = Color(0xFF84C99B),
                coral = Color(0xFFE57A7A),
                primaryContainer = Color(0xFF272738),
                onPrimaryContainer = Color(0xFFA8B4FF),
                outlineVariant = Color(0xFF262636),
                borderStrong = Color(0xFF34344A),
                colorScheme = darkColorScheme(
                    background = Color(0xFF0B0B10),
                    surface = Color(0xFF14141D),
                    surfaceContainerHigh = Color(0xFF1E1E2B),
                    primary = Color(0xFFA8B4FF),
                    onPrimary = Color(0xFF121633),
                    primaryContainer = Color(0xFF272738),
                    onPrimaryContainer = Color(0xFFA8B4FF),
                    onBackground = Color(0xFFF2F3FA),
                    onSurface = Color(0xFFF2F3FA),
                    onSurfaceVariant = Color(0xFF9497AD),
                    outlineVariant = Color(0xFF262636)
                )
            )

            AppThemeMode.MATERIAL_DARK -> XPlayerPalette(
                mode = AppThemeMode.MATERIAL_DARK,
                isLight = false,
                backgroundInt = AndroidColor.parseColor("#121318"),
                surfaceInt = AndroidColor.parseColor("#1A1B24"),
                cardInt = AndroidColor.parseColor("#1E202C"),
                cardHighlightInt = AndroidColor.parseColor("#252838"),
                textPrimaryInt = AndroidColor.parseColor("#F4F5FC"),
                textSecondaryInt = AndroidColor.parseColor("#9DA3BA"),
                accentInt = AndroidColor.parseColor("#A8B4FF"),
                borderHighlightInt = AndroidColor.parseColor("#A8B4FF"),
                background = Color(0xFF121318),
                surface = Color(0xFF1A1B24),
                surfaceContainerHigh = Color(0xFF242636),
                card = Color(0xFF1E202C),
                cardHighlight = Color(0xFF252838),
                pillSurface = Color(0xFF202230),
                activePill = Color(0xFF2E3146),
                textPrimary = Color(0xFFF4F5FC),
                textSecondary = Color(0xFF9DA3BA),
                accent = Color(0xFFA8B4FF),
                onAccent = Color(0xFF121633),
                sage = Color(0xFF84C99B),
                coral = Color(0xFFE57A7A),
                primaryContainer = Color(0xFF2E3146),
                onPrimaryContainer = Color(0xFFA8B4FF),
                outlineVariant = Color(0xFF2F3347),
                borderStrong = Color(0xFF3E425B),
                colorScheme = darkColorScheme(
                    background = Color(0xFF121318),
                    surface = Color(0xFF1A1B24),
                    surfaceContainerHigh = Color(0xFF242636),
                    primary = Color(0xFFA8B4FF),
                    onPrimary = Color(0xFF121633),
                    primaryContainer = Color(0xFF2E3146),
                    onPrimaryContainer = Color(0xFFA8B4FF),
                    onBackground = Color(0xFFF4F5FC),
                    onSurface = Color(0xFFF4F5FC),
                    onSurfaceVariant = Color(0xFF9DA3BA),
                    outlineVariant = Color(0xFF2F3347)
                )
            )

            AppThemeMode.LIGHT -> XPlayerPalette(
                mode = AppThemeMode.LIGHT,
                isLight = true,
                backgroundInt = AndroidColor.parseColor("#F5F7FB"),
                surfaceInt = AndroidColor.parseColor("#FFFFFF"),
                cardInt = AndroidColor.parseColor("#FFFFFF"),
                cardHighlightInt = AndroidColor.parseColor("#EEF2FF"),
                textPrimaryInt = AndroidColor.parseColor("#0F172A"),
                textSecondaryInt = AndroidColor.parseColor("#475569"),
                accentInt = AndroidColor.parseColor("#4F46E5"),
                borderHighlightInt = AndroidColor.parseColor("#4F46E5"),
                background = Color(0xFFF5F7FB),
                surface = Color(0xFFFFFFFF),
                surfaceContainerHigh = Color(0xFFEEF2F8),
                card = Color(0xFFFFFFFF),
                cardHighlight = Color(0xFFEEF2FF),
                pillSurface = Color(0xFFF8FAFC),
                activePill = Color(0xFFE0E7FF),
                textPrimary = Color(0xFF0F172A),
                textSecondary = Color(0xFF475569),
                accent = Color(0xFF4F46E5),
                onAccent = Color(0xFFFFFFFF),
                sage = Color(0xFF15803D),
                coral = Color(0xFFDC2626),
                primaryContainer = Color(0xFFE0E7FF),
                onPrimaryContainer = Color(0xFF1E1B4B),
                outlineVariant = Color(0xFFE2E8F0),
                borderStrong = Color(0xFFCBD5E1),
                colorScheme = lightColorScheme(
                    background = Color(0xFFF5F7FB),
                    surface = Color(0xFFFFFFFF),
                    surfaceContainerHigh = Color(0xFFEEF2F8),
                    primary = Color(0xFF4F46E5),
                    onPrimary = Color(0xFFFFFFFF),
                    primaryContainer = Color(0xFFE0E7FF),
                    onPrimaryContainer = Color(0xFF1E1B4B),
                    onBackground = Color(0xFF0F172A),
                    onSurface = Color(0xFF0F172A),
                    onSurfaceVariant = Color(0xFF475569),
                    outlineVariant = Color(0xFFE2E8F0)
                )
            )
        }
    }

    fun applySystemBars(activity: Activity) {
        val palette = getPalette(activity)
        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        controller.isAppearanceLightStatusBars = palette.isLight
        controller.isAppearanceLightNavigationBars = palette.isLight
    }
}
