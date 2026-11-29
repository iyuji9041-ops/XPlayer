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
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val outlineVariant: Color,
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
                backgroundInt = AndroidColor.parseColor("#050507"),
                surfaceInt = AndroidColor.parseColor("#11131A"),
                cardInt = AndroidColor.parseColor("#141720"),
                cardHighlightInt = AndroidColor.parseColor("#1B2138"),
                textPrimaryInt = AndroidColor.WHITE,
                textSecondaryInt = AndroidColor.parseColor("#94A3B8"),
                accentInt = AndroidColor.parseColor("#818CF8"),
                borderHighlightInt = AndroidColor.parseColor("#818CF8"),
                background = Color(0xFF050507),
                surface = Color(0xFF11131A),
                surfaceContainerHigh = Color(0xFF181B26),
                card = Color(0xFF141720),
                cardHighlight = Color(0xFF1B2138),
                textPrimary = Color(0xFFFFFFFF),
                textSecondary = Color(0xFF94A3B8),
                accent = Color(0xFF818CF8),
                primaryContainer = Color(0xFF312E81),
                onPrimaryContainer = Color(0xFFE0E7FF),
                outlineVariant = Color(0xFF2D3348),
                colorScheme = darkColorScheme(
                    background = Color(0xFF050507),
                    surface = Color(0xFF11131A),
                    surfaceContainerHigh = Color(0xFF181B26),
                    primary = Color(0xFF818CF8),
                    primaryContainer = Color(0xFF312E81),
                    onPrimaryContainer = Color(0xFFE0E7FF),
                    onBackground = Color.White,
                    onSurface = Color.White,
                    onSurfaceVariant = Color(0xFF94A3B8),
                    outlineVariant = Color(0xFF2D3348)
                )
            )

            AppThemeMode.MATERIAL_DARK -> XPlayerPalette(
                mode = AppThemeMode.MATERIAL_DARK,
                isLight = false,
                backgroundInt = AndroidColor.parseColor("#121318"),
                surfaceInt = AndroidColor.parseColor("#1B1D26"),
                cardInt = AndroidColor.parseColor("#212430"),
                cardHighlightInt = AndroidColor.parseColor("#282D44"),
                textPrimaryInt = AndroidColor.parseColor("#F8FAFC"),
                textSecondaryInt = AndroidColor.parseColor("#A1ACBE"),
                accentInt = AndroidColor.parseColor("#8B95FF"),
                borderHighlightInt = AndroidColor.parseColor("#8B95FF"),
                background = Color(0xFF121318),
                surface = Color(0xFF1B1D26),
                surfaceContainerHigh = Color(0xFF242836),
                card = Color(0xFF212430),
                cardHighlight = Color(0xFF282D44),
                textPrimary = Color(0xFFF8FAFC),
                textSecondary = Color(0xFFA1ACBE),
                accent = Color(0xFF8B95FF),
                primaryContainer = Color(0xFF3730A3),
                onPrimaryContainer = Color(0xFFE0E7FF),
                outlineVariant = Color(0xFF363C52),
                colorScheme = darkColorScheme(
                    background = Color(0xFF121318),
                    surface = Color(0xFF1B1D26),
                    surfaceContainerHigh = Color(0xFF242836),
                    primary = Color(0xFF8B95FF),
                    primaryContainer = Color(0xFF3730A3),
                    onPrimaryContainer = Color(0xFFE0E7FF),
                    onBackground = Color(0xFFF8FAFC),
                    onSurface = Color(0xFFF8FAFC),
                    onSurfaceVariant = Color(0xFFA1ACBE),
                    outlineVariant = Color(0xFF363C52)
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
                textPrimary = Color(0xFF0F172A),
                textSecondary = Color(0xFF475569),
                accent = Color(0xFF4F46E5),
                primaryContainer = Color(0xFFE0E7FF),
                onPrimaryContainer = Color(0xFF1E1B4B),
                outlineVariant = Color(0xFFCBD5E1),
                colorScheme = lightColorScheme(
                    background = Color(0xFFF5F7FB),
                    surface = Color(0xFFFFFFFF),
                    surfaceContainerHigh = Color(0xFFEEF2F8),
                    primary = Color(0xFF4F46E5),
                    primaryContainer = Color(0xFFE0E7FF),
                    onPrimaryContainer = Color(0xFF1E1B4B),
                    onBackground = Color(0xFF0F172A),
                    onSurface = Color(0xFF0F172A),
                    onSurfaceVariant = Color(0xFF475569),
                    outlineVariant = Color(0xFFCBD5E1)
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
