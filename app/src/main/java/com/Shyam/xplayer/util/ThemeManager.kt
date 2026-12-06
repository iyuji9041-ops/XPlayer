package com.Shyam.xplayer.util

import android.app.Activity
import android.content.Context
import android.graphics.Color as AndroidColor
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.core.view.WindowCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AppThemeMode(
    val id: Int,
    val label: String,
    val shortPill: String,
    val group: String,
    val swatchBgHex: Long,
    val swatchAccentHex: Long
) {
    AMOLED_PITCH(0, "AMOLED Pitch", "AMOLED", "Tonal Dark", 0xFF000000, 0xFFB4C5FF),
    CINEMA_OBSIDIAN(1, "Cinema Obsidian", "OBSIDIAN", "Tonal Dark", 0xFF0D0E12, 0xFFB8C4F5),
    CRISP_PORCELAIN(2, "Crisp Porcelain", "PORCELAIN", "Daylight Light", 0xFFF5F7FA, 0xFF355C8C),
    WARM_ESPRESSO(3, "Warm Espresso", "ESPRESSO", "Tonal Dark", 0xFF14100F, 0xFFF2B89D),
    MIDNIGHT_SLATE(4, "Midnight Slate", "SLATE", "Tonal Dark", 0xFF0E131B, 0xFF9EC5F8),
    FOREST_MOSS(5, "Forest Moss", "MOSS", "Tonal Dark", 0xFF0D1410, 0xFF96D4AA),
    ROYAL_PLUM(6, "Royal Plum", "PLUM", "Tonal Dark", 0xFF140E16, 0xFFD9B2E6),
    FROSTED_GLASS(7, "Frosted Glass", "GLASS", "Glass & Neumorph", 0xFF101318, 0xFFC4D4EC),
    NEUMORPH_DARK(8, "Neumorph Dark", "NEU DARK", "Glass & Neumorph", 0xFF1E2025, 0xFFDAB69C),
    NEUMORPH_LIGHT(9, "Neumorph Light", "NEU LIGHT", "Glass & Neumorph", 0xFFE6E9EF, 0xFF8C5A3C),
    WARM_IVORY(10, "Warm Ivory", "IVORY", "Daylight Light", 0xFFF7F2EE, 0xFF8C4F32),
    SAGE_MIST(11, "Sage Mist", "SAGE", "Daylight Light", 0xFFF1F6F2, 0xFF2F6B47);

    companion object {
        val orderedGroups: List<Pair<String, List<AppThemeMode>>> by lazy {
            listOf(
                "Tonal Dark" to listOf(
                    AMOLED_PITCH,
                    CINEMA_OBSIDIAN,
                    WARM_ESPRESSO,
                    MIDNIGHT_SLATE,
                    FOREST_MOSS,
                    ROYAL_PLUM
                ),
                "Glass & Neumorph" to listOf(
                    FROSTED_GLASS,
                    NEUMORPH_DARK,
                    NEUMORPH_LIGHT
                ),
                "Daylight Light" to listOf(
                    WARM_IVORY,
                    CRISP_PORCELAIN,
                    SAGE_MIST
                )
            )
        }

        fun fromId(id: Int): AppThemeMode = entries.firstOrNull { it.id == id } ?: AMOLED_PITCH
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

    private val _themeModeFlow = MutableStateFlow(AppThemeMode.AMOLED_PITCH)
    val themeModeFlow: StateFlow<AppThemeMode> = _themeModeFlow.asStateFlow()

    fun getThemeMode(context: Context): AppThemeMode {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val mode = AppThemeMode.fromId(prefs.getInt(KEY_THEME_MODE, 0))
        if (_themeModeFlow.value != mode) {
            _themeModeFlow.value = mode
        }
        return mode
    }

    fun setThemeMode(context: Context, mode: AppThemeMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_THEME_MODE, mode.id)
            .apply()
        _themeModeFlow.value = mode
    }

    fun getPalette(context: Context): XPlayerPalette = getPaletteForMode(getThemeMode(context))

    fun getPaletteForMode(mode: AppThemeMode): XPlayerPalette {
        return when (mode) {
            AppThemeMode.AMOLED_PITCH -> buildPalette(
                mode = mode,
                isLight = false,
                bg = "#000000",
                surface = "#0E0E11",
                surfaceHigh = "#1F1F26",
                card = "#0E0E11",
                cardHighlight = "#191922",
                pill = "#16161B",
                activePill = "#272738",
                textPrimary = "#F3F4FA",
                textSecondary = "#9396AD",
                accent = "#B4C5FF",
                onAccent = "#101936",
                sage = "#84C99B",
                coral = "#E57A7A",
                outlineVariant = "#23232C",
                borderStrong = "#333340"
            )

            AppThemeMode.CINEMA_OBSIDIAN -> buildPalette(
                mode = mode,
                isLight = false,
                bg = "#0D0E12",
                surface = "#161821",
                surfaceHigh = "#282C3B",
                card = "#161821",
                cardHighlight = "#1E212E",
                pill = "#1F222E",
                activePill = "#2E3346",
                textPrimary = "#F2F4FA",
                textSecondary = "#959AB0",
                accent = "#B8C4F5",
                onAccent = "#141A33",
                sage = "#84C99B",
                coral = "#E57A7A",
                outlineVariant = "#2A2E3D",
                borderStrong = "#3A4054"
            )

            AppThemeMode.WARM_ESPRESSO -> buildPalette(
                mode = mode,
                isLight = false,
                bg = "#14100F",
                surface = "#1D1715",
                surfaceHigh = "#302623",
                card = "#1D1715",
                cardHighlight = "#28201D",
                pill = "#261E1C",
                activePill = "#3D2E29",
                textPrimary = "#F5ECE9",
                textSecondary = "#A89892",
                accent = "#F2B89D",
                onAccent = "#2A1610",
                sage = "#7CC488",
                coral = "#E07A7A",
                outlineVariant = "#382D2A",
                borderStrong = "#4A3C38"
            )

            AppThemeMode.MIDNIGHT_SLATE -> buildPalette(
                mode = mode,
                isLight = false,
                bg = "#0E131B",
                surface = "#151C28",
                surfaceHigh = "#243044",
                card = "#151C28",
                cardHighlight = "#1E2839",
                pill = "#1B2433",
                activePill = "#2B3A52",
                textPrimary = "#EDF3FA",
                textSecondary = "#92A2B8",
                accent = "#9EC5F8",
                onAccent = "#102138",
                sage = "#78CFA0",
                coral = "#E58080",
                outlineVariant = "#2B384E",
                borderStrong = "#3B4D6B"
            )

            AppThemeMode.FOREST_MOSS -> buildPalette(
                mode = mode,
                isLight = false,
                bg = "#0D1410",
                surface = "#141D18",
                surfaceHigh = "#233329",
                card = "#141D18",
                cardHighlight = "#1B2821",
                pill = "#1A261F",
                activePill = "#283D30",
                textPrimary = "#ECF5EF",
                textSecondary = "#92A699",
                accent = "#96D4AA",
                onAccent = "#102919",
                sage = "#B4E0B2",
                coral = "#E38484",
                outlineVariant = "#293B31",
                borderStrong = "#385043"
            )

            AppThemeMode.ROYAL_PLUM -> buildPalette(
                mode = mode,
                isLight = false,
                bg = "#140E16",
                surface = "#201622",
                surfaceHigh = "#332437",
                card = "#201622",
                cardHighlight = "#2B1D2E",
                pill = "#281C2B",
                activePill = "#3D2A42",
                textPrimary = "#F6EFFA",
                textSecondary = "#A695AD",
                accent = "#D9B2E6",
                onAccent = "#281230",
                sage = "#84C99B",
                coral = "#E6858E",
                outlineVariant = "#3B2B40",
                borderStrong = "#4E3954"
            )

            AppThemeMode.FROSTED_GLASS -> buildPalette(
                mode = mode,
                isLight = false,
                bg = "#101318",
                surface = "#1A2029",
                surfaceHigh = "#2A3240",
                card = "#1B222C",
                cardHighlight = "#242D3A",
                pill = "#222934",
                activePill = "#313B4C",
                textPrimary = "#F8FAFC",
                textSecondary = "#9AA8BC",
                accent = "#C4D4EC",
                onAccent = "#101826",
                sage = "#86EFAC",
                coral = "#FCA5A5",
                outlineVariant = "#343E4D",
                borderStrong = "#4A5669"
            )

            AppThemeMode.NEUMORPH_DARK -> buildPalette(
                mode = mode,
                isLight = false,
                bg = "#1E2025",
                surface = "#1E2025",
                surfaceHigh = "#282B33",
                card = "#22242B",
                cardHighlight = "#292C35",
                pill = "#23262C",
                activePill = "#2F323C",
                textPrimary = "#F0F1F5",
                textSecondary = "#9398A6",
                accent = "#DAB69C",
                onAccent = "#261910",
                sage = "#84C99B",
                coral = "#E08282",
                outlineVariant = "#2E313A",
                borderStrong = "#3B3E48"
            )

            AppThemeMode.NEUMORPH_LIGHT -> buildPalette(
                mode = mode,
                isLight = true,
                bg = "#E6E9EF",
                surface = "#E6E9EF",
                surfaceHigh = "#DFE3EB",
                card = "#ECEFF4",
                cardHighlight = "#E1E5ED",
                pill = "#ECEFF4",
                activePill = "#D8DCE5",
                textPrimary = "#1E232E",
                textSecondary = "#5E6678",
                accent = "#8C5A3C",
                onAccent = "#FFFFFF",
                sage = "#2A7A4B",
                coral = "#B53838",
                outlineVariant = "#C5CAD4",
                borderStrong = "#AEB5C2"
            )

            AppThemeMode.WARM_IVORY -> buildPalette(
                mode = mode,
                isLight = true,
                bg = "#F7F2EE",
                surface = "#EFE7E1",
                surfaceHigh = "#E3D7CE",
                card = "#EFE7E1",
                cardHighlight = "#E8DDD4",
                pill = "#ECE2DB",
                activePill = "#DFCFC4",
                textPrimary = "#241B17",
                textSecondary = "#6B5D55",
                accent = "#8C4F32",
                onAccent = "#FFFFFF",
                sage = "#2E6F40",
                coral = "#B33A3A",
                outlineVariant = "#DDD1C7",
                borderStrong = "#CBBDB1"
            )

            AppThemeMode.CRISP_PORCELAIN -> buildPalette(
                mode = mode,
                isLight = true,
                bg = "#F5F7FA",
                surface = "#EBEEF5",
                surfaceHigh = "#DCE2ED",
                card = "#EBEEF5",
                cardHighlight = "#E2E8F2",
                pill = "#E6EAF2",
                activePill = "#D6E0EE",
                textPrimary = "#121826",
                textSecondary = "#556278",
                accent = "#355C8C",
                onAccent = "#FFFFFF",
                sage = "#1F7A46",
                coral = "#B91C1C",
                outlineVariant = "#D4DCE8",
                borderStrong = "#BEC9DA"
            )

            AppThemeMode.SAGE_MIST -> buildPalette(
                mode = mode,
                isLight = true,
                bg = "#F1F6F2",
                surface = "#E5EDE7",
                surfaceHigh = "#D4E2D7",
                card = "#E5EDE7",
                cardHighlight = "#DCE7DE",
                pill = "#E0EAE2",
                activePill = "#C9DCCD",
                textPrimary = "#15241B",
                textSecondary = "#506658",
                accent = "#2F6B47",
                onAccent = "#FFFFFF",
                sage = "#2F6B47",
                coral = "#A63A3A",
                outlineVariant = "#C7D6CB",
                borderStrong = "#B2C5B7"
            )
        }
    }

    private fun buildPalette(
        mode: AppThemeMode,
        isLight: Boolean,
        bg: String,
        surface: String,
        surfaceHigh: String,
        card: String,
        cardHighlight: String,
        pill: String,
        activePill: String,
        textPrimary: String,
        textSecondary: String,
        accent: String,
        onAccent: String,
        sage: String,
        coral: String,
        outlineVariant: String,
        borderStrong: String
    ): XPlayerPalette {
        val bgC = Color(AndroidColor.parseColor(bg))
        val surfaceC = Color(AndroidColor.parseColor(surface))
        val surfaceHighC = Color(AndroidColor.parseColor(surfaceHigh))
        val cardC = Color(AndroidColor.parseColor(card))
        val cardHighlightC = Color(AndroidColor.parseColor(cardHighlight))
        val pillC = Color(AndroidColor.parseColor(pill))
        val activePillC = Color(AndroidColor.parseColor(activePill))
        val textPriC = Color(AndroidColor.parseColor(textPrimary))
        val textSecC = Color(AndroidColor.parseColor(textSecondary))
        val accentC = Color(AndroidColor.parseColor(accent))
        val onAccentC = Color(AndroidColor.parseColor(onAccent))
        val sageC = Color(AndroidColor.parseColor(sage))
        val coralC = Color(AndroidColor.parseColor(coral))
        val outlineC = Color(AndroidColor.parseColor(outlineVariant))
        val borderStrongC = Color(AndroidColor.parseColor(borderStrong))

        val scheme = if (isLight) {
            lightColorScheme(
                background = bgC,
                surface = surfaceC,
                surfaceContainerHigh = surfaceHighC,
                primary = accentC,
                onPrimary = onAccentC,
                primaryContainer = activePillC,
                onPrimaryContainer = accentC,
                onBackground = textPriC,
                onSurface = textPriC,
                onSurfaceVariant = textSecC,
                outlineVariant = outlineC
            )
        } else {
            darkColorScheme(
                background = bgC,
                surface = surfaceC,
                surfaceContainerHigh = surfaceHighC,
                primary = accentC,
                onPrimary = onAccentC,
                primaryContainer = activePillC,
                onPrimaryContainer = accentC,
                onBackground = textPriC,
                onSurface = textPriC,
                onSurfaceVariant = textSecC,
                outlineVariant = outlineC
            )
        }

        return XPlayerPalette(
            mode = mode,
            isLight = isLight,
            backgroundInt = AndroidColor.parseColor(bg),
            surfaceInt = AndroidColor.parseColor(surface),
            cardInt = AndroidColor.parseColor(card),
            cardHighlightInt = AndroidColor.parseColor(cardHighlight),
            textPrimaryInt = AndroidColor.parseColor(textPrimary),
            textSecondaryInt = AndroidColor.parseColor(textSecondary),
            accentInt = AndroidColor.parseColor(accent),
            borderHighlightInt = AndroidColor.parseColor(accent),
            background = bgC,
            surface = surfaceC,
            surfaceContainerHigh = surfaceHighC,
            card = cardC,
            cardHighlight = cardHighlightC,
            pillSurface = pillC,
            activePill = activePillC,
            textPrimary = textPriC,
            textSecondary = textSecC,
            accent = accentC,
            onAccent = onAccentC,
            sage = sageC,
            coral = coralC,
            primaryContainer = activePillC,
            onPrimaryContainer = accentC,
            outlineVariant = outlineC,
            borderStrong = borderStrongC,
            colorScheme = scheme
        )
    }

    fun applySystemBars(activity: Activity) {
        val palette = getPalette(activity)
        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        controller.isAppearanceLightStatusBars = palette.isLight
        controller.isAppearanceLightNavigationBars = palette.isLight
    }
}
