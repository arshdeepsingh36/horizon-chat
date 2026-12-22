package com.chatapp.horizon.utils

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.Window
import androidx.appcompat.app.AppCompatDelegate

data class PastelTheme(
    val key: String,
    val name: String,
    val subtitle: String,
    val isDark: Boolean,
    val canvasStart: Int,
    val canvasEnd: Int,
    val surface: Int,
    val surfaceElevated: Int,
    val border: Int,
    val textPrimary: Int,
    val textMuted: Int,
    val outgoingStart: Int,
    val outgoingEnd: Int,
    val outgoingText: Int,
    val incomingStart: Int,
    val incomingEnd: Int,
    val incomingText: Int,
    val accentBg: Int,
    val accentText: Int
)

data class PastelPalettePair(
    val key: String,
    val name: String,
    val subtitle: String,
    val light: PastelTheme,
    val dark: PastelTheme
)

object AppThemeHelper {

    private const val PREFS_NAME = "horizon_prefs"
    private const val KEY_PASTEL_THEME = "pastel_theme"
    private const val KEY_THEME_MODE = "theme_mode"

    val PALETTES: List<PastelPalettePair> = listOf(
        PastelPalettePair(
            key = "slate_mist",
            name = "Slate Mist",
            subtitle = "Soft periwinkle & mist",
            light = PastelTheme(
                key = "slate_mist", name = "Slate Mist", subtitle = "Soft periwinkle & mist", isDark = false,
                canvasStart = Color.parseColor("#F8F9FC"), canvasEnd = Color.parseColor("#EDF0F7"),
                surface = Color.parseColor("#FFFFFF"), surfaceElevated = Color.parseColor("#F1F3F9"),
                border = Color.parseColor("#E2E6F0"), textPrimary = Color.parseColor("#1D2230"), textMuted = Color.parseColor("#6E768A"),
                outgoingStart = Color.parseColor("#8A97C2"), outgoingEnd = Color.parseColor("#7583B0"), outgoingText = Color.WHITE,
                incomingStart = Color.parseColor("#EAEDF6"), incomingEnd = Color.parseColor("#E0E4F0"), incomingText = Color.parseColor("#1D2230"),
                accentBg = Color.parseColor("#C5CEEA"), accentText = Color.parseColor("#1D2230")
            ),
            dark = PastelTheme(
                key = "slate_mist", name = "Slate Mist", subtitle = "Soft periwinkle & mist", isDark = true,
                canvasStart = Color.parseColor("#12141C"), canvasEnd = Color.parseColor("#1A1E2B"),
                surface = Color.parseColor("#191C26"), surfaceElevated = Color.parseColor("#232736"),
                border = Color.parseColor("#2E3447"), textPrimary = Color.parseColor("#ECEEF4"), textMuted = Color.parseColor("#98A0B5"),
                outgoingStart = Color.parseColor("#4B577D"), outgoingEnd = Color.parseColor("#3B4566"), outgoingText = Color.parseColor("#F4F5FA"),
                incomingStart = Color.parseColor("#242838"), incomingEnd = Color.parseColor("#1D212E"), incomingText = Color.parseColor("#ECEEF4"),
                accentBg = Color.parseColor("#AEB9DB"), accentText = Color.parseColor("#12141C")
            )
        ),
        PastelPalettePair(
            key = "blush_rose",
            name = "Blush Rose",
            subtitle = "Muted dusty rose",
            light = PastelTheme(
                key = "blush_rose", name = "Blush Rose", subtitle = "Muted dusty rose", isDark = false,
                canvasStart = Color.parseColor("#FCF8FA"), canvasEnd = Color.parseColor("#F6EAF0"),
                surface = Color.parseColor("#FFFFFF"), surfaceElevated = Color.parseColor("#FAF0F5"),
                border = Color.parseColor("#EEDCE4"), textPrimary = Color.parseColor("#281E23"), textMuted = Color.parseColor("#7D6B74"),
                outgoingStart = Color.parseColor("#C996AC"), outgoingEnd = Color.parseColor("#B58097"), outgoingText = Color.WHITE,
                incomingStart = Color.parseColor("#F6E6EE"), incomingEnd = Color.parseColor("#EFE0E8"), incomingText = Color.parseColor("#281E23"),
                accentBg = Color.parseColor("#E8C5D4"), accentText = Color.parseColor("#281E23")
            ),
            dark = PastelTheme(
                key = "blush_rose", name = "Blush Rose", subtitle = "Muted dusty rose", isDark = true,
                canvasStart = Color.parseColor("#171215"), canvasEnd = Color.parseColor("#221A1F"),
                surface = Color.parseColor("#1E171B"), surfaceElevated = Color.parseColor("#2A2026"),
                border = Color.parseColor("#3A2D35"), textPrimary = Color.parseColor("#F3ECEF"), textMuted = Color.parseColor("#A896A0"),
                outgoingStart = Color.parseColor("#6E4B5C"), outgoingEnd = Color.parseColor("#573A48"), outgoingText = Color.parseColor("#FAF5F7"),
                incomingStart = Color.parseColor("#2B2127"), incomingEnd = Color.parseColor("#221A1F"), incomingText = Color.parseColor("#F3ECEF"),
                accentBg = Color.parseColor("#D8B2C4"), accentText = Color.parseColor("#171215")
            )
        ),
        PastelPalettePair(
            key = "mint_sage",
            name = "Mint Sage",
            subtitle = "Calm eucalyptus sage",
            light = PastelTheme(
                key = "mint_sage", name = "Mint Sage", subtitle = "Calm eucalyptus sage", isDark = false,
                canvasStart = Color.parseColor("#F6FAF8"), canvasEnd = Color.parseColor("#E8F3ED"),
                surface = Color.parseColor("#FFFFFF"), surfaceElevated = Color.parseColor("#EDF6F1"),
                border = Color.parseColor("#D7E8DF"), textPrimary = Color.parseColor("#18241E"), textMuted = Color.parseColor("#63756B"),
                outgoingStart = Color.parseColor("#84B09B"), outgoingEnd = Color.parseColor("#6F9B86"), outgoingText = Color.WHITE,
                incomingStart = Color.parseColor("#E6F2EC"), incomingEnd = Color.parseColor("#DCECE4"), incomingText = Color.parseColor("#18241E"),
                accentBg = Color.parseColor("#BDDAC9"), accentText = Color.parseColor("#18241E")
            ),
            dark = PastelTheme(
                key = "mint_sage", name = "Mint Sage", subtitle = "Calm eucalyptus sage", isDark = true,
                canvasStart = Color.parseColor("#111714"), canvasEnd = Color.parseColor("#19221D"),
                surface = Color.parseColor("#161F1B"), surfaceElevated = Color.parseColor("#202B25"),
                border = Color.parseColor("#2B3B33"), textPrimary = Color.parseColor("#EBF2EE"), textMuted = Color.parseColor("#92A69B"),
                outgoingStart = Color.parseColor("#406352"), outgoingEnd = Color.parseColor("#314E40"), outgoingText = Color.parseColor("#F2F7F4"),
                incomingStart = Color.parseColor("#202C26"), incomingEnd = Color.parseColor("#18221D"), incomingText = Color.parseColor("#EBF2EE"),
                accentBg = Color.parseColor("#A7CCB8"), accentText = Color.parseColor("#111714")
            )
        ),
        PastelPalettePair(
            key = "lavender_mist",
            name = "Lavender Mist",
            subtitle = "Soft muted lilac",
            light = PastelTheme(
                key = "lavender_mist", name = "Lavender Mist", subtitle = "Soft muted lilac", isDark = false,
                canvasStart = Color.parseColor("#F9F7FC"), canvasEnd = Color.parseColor("#EFEBF7"),
                surface = Color.parseColor("#FFFFFF"), surfaceElevated = Color.parseColor("#F3F0FA"),
                border = Color.parseColor("#E2DCF0"), textPrimary = Color.parseColor("#201B2D"), textMuted = Color.parseColor("#706982"),
                outgoingStart = Color.parseColor("#9D8EC4"), outgoingEnd = Color.parseColor("#8879B0"), outgoingText = Color.WHITE,
                incomingStart = Color.parseColor("#EDE8F7"), incomingEnd = Color.parseColor("#E4DDF2"), incomingText = Color.parseColor("#201B2D"),
                accentBg = Color.parseColor("#CEC4E8"), accentText = Color.parseColor("#201B2D")
            ),
            dark = PastelTheme(
                key = "lavender_mist", name = "Lavender Mist", subtitle = "Soft muted lilac", isDark = true,
                canvasStart = Color.parseColor("#14121B"), canvasEnd = Color.parseColor("#1D1A28"),
                surface = Color.parseColor("#1B1824"), surfaceElevated = Color.parseColor("#262233"),
                border = Color.parseColor("#353046"), textPrimary = Color.parseColor("#EFECF5"), textMuted = Color.parseColor("#9D96B0"),
                outgoingStart = Color.parseColor("#544A75"), outgoingEnd = Color.parseColor("#42395E"), outgoingText = Color.parseColor("#F5F3FA"),
                incomingStart = Color.parseColor("#262233"), incomingEnd = Color.parseColor("#1E1A29"), incomingText = Color.parseColor("#EFECF5"),
                accentBg = Color.parseColor("#BEB3DE"), accentText = Color.parseColor("#14121B")
            )
        ),
        PastelPalettePair(
            key = "peach_cream",
            name = "Peach Cream",
            subtitle = "Warm muted oat & peach",
            light = PastelTheme(
                key = "peach_cream", name = "Peach Cream", subtitle = "Warm muted oat & peach", isDark = false,
                canvasStart = Color.parseColor("#FCF9F5"), canvasEnd = Color.parseColor("#F6EDE2"),
                surface = Color.parseColor("#FFFFFF"), surfaceElevated = Color.parseColor("#F9F2E9"),
                border = Color.parseColor("#EADFD1"), textPrimary = Color.parseColor("#29211A"), textMuted = Color.parseColor("#7D7064"),
                outgoingStart = Color.parseColor("#C99B7A"), outgoingEnd = Color.parseColor("#B68665"), outgoingText = Color.WHITE,
                incomingStart = Color.parseColor("#F5ECE1"), incomingEnd = Color.parseColor("#EDE2D4"), incomingText = Color.parseColor("#29211A"),
                accentBg = Color.parseColor("#E6CBB5"), accentText = Color.parseColor("#29211A")
            ),
            dark = PastelTheme(
                key = "peach_cream", name = "Peach Cream", subtitle = "Warm muted oat & peach", isDark = true,
                canvasStart = Color.parseColor("#171411"), canvasEnd = Color.parseColor("#221D18"),
                surface = Color.parseColor("#1E1A16"), surfaceElevated = Color.parseColor("#2A241E"),
                border = Color.parseColor("#3B332B"), textPrimary = Color.parseColor("#F3EFEA"), textMuted = Color.parseColor("#A89D92"),
                outgoingStart = Color.parseColor("#6E513C"), outgoingEnd = Color.parseColor("#573F2E"), outgoingText = Color.parseColor("#FAF6F2"),
                incomingStart = Color.parseColor("#2A241E"), incomingEnd = Color.parseColor("#211C17"), incomingText = Color.parseColor("#F3EFEA"),
                accentBg = Color.parseColor("#D8BAA2"), accentText = Color.parseColor("#171411")
            )
        ),
        PastelPalettePair(
            key = "sky_breeze",
            name = "Sky Breeze",
            subtitle = "Soft powder blue",
            light = PastelTheme(
                key = "sky_breeze", name = "Sky Breeze", subtitle = "Soft powder blue", isDark = false,
                canvasStart = Color.parseColor("#F5F9FC"), canvasEnd = Color.parseColor("#E8F0F8"),
                surface = Color.parseColor("#FFFFFF"), surfaceElevated = Color.parseColor("#EEF4FA"),
                border = Color.parseColor("#D9E5F2"), textPrimary = Color.parseColor("#17202B"), textMuted = Color.parseColor("#657485"),
                outgoingStart = Color.parseColor("#83A6C9"), outgoingEnd = Color.parseColor("#6E91B5"), outgoingText = Color.WHITE,
                incomingStart = Color.parseColor("#E6EFF8"), incomingEnd = Color.parseColor("#DCE8F4"), incomingText = Color.parseColor("#17202B"),
                accentBg = Color.parseColor("#BCD3EA"), accentText = Color.parseColor("#17202B")
            ),
            dark = PastelTheme(
                key = "sky_breeze", name = "Sky Breeze", subtitle = "Soft powder blue", isDark = true,
                canvasStart = Color.parseColor("#10151B"), canvasEnd = Color.parseColor("#182029"),
                surface = Color.parseColor("#151C24"), surfaceElevated = Color.parseColor("#1F2833"),
                border = Color.parseColor("#2B3745"), textPrimary = Color.parseColor("#ECF1F6"), textMuted = Color.parseColor("#92A1B2"),
                outgoingStart = Color.parseColor("#3E5873"), outgoingEnd = Color.parseColor("#2F445B"), outgoingText = Color.parseColor("#F2F6FA"),
                incomingStart = Color.parseColor("#1F2833"), incomingEnd = Color.parseColor("#182029"), incomingText = Color.parseColor("#ECF1F6"),
                accentBg = Color.parseColor("#A7C1DC"), accentText = Color.parseColor("#10151B")
            )
        )
    )

    fun isDarkMode(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return (prefs.getString(KEY_THEME_MODE, "dark") ?: "dark") != "light"
    }

    fun getTheme(context: Context): PastelTheme {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val key = prefs.getString(KEY_PASTEL_THEME, "slate_mist") ?: "slate_mist"
        val isDark = isDarkMode(context)
        val pair = PALETTES.firstOrNull { it.key == key } ?: PALETTES[0]
        return if (isDark) pair.dark else pair.light
    }

    fun saveTheme(context: Context, key: String, isDark: Boolean) {
        val pair = PALETTES.firstOrNull { it.key == key } ?: PALETTES[0]
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PASTEL_THEME, pair.key)
            .putString(KEY_THEME_MODE, if (isDark) "dark" else "light")
            .apply()

        AppCompatDelegate.setDefaultNightMode(
            if (isDark) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
        )
    }

    fun syncNightMode(context: Context) {
        val isDark = isDarkMode(context)
        AppCompatDelegate.setDefaultNightMode(
            if (isDark) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
        )
    }

    fun makeCanvasDrawable(theme: PastelTheme): GradientDrawable {
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(theme.canvasStart, theme.canvasEnd)
        )
    }

    fun makeOutgoingBubbleDrawable(theme: PastelTheme, density: Float): GradientDrawable {
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(theme.outgoingStart, theme.outgoingEnd)
        ).apply {
            cornerRadius = 18f * density
        }
    }

    fun makeIncomingBubbleDrawable(theme: PastelTheme, density: Float): GradientDrawable {
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(theme.incomingStart, theme.incomingEnd)
        ).apply {
            cornerRadius = 18f * density
        }
    }

    fun makeCardDrawable(theme: PastelTheme, density: Float, radiusDp: Float = 14f): GradientDrawable {
        return GradientDrawable().apply {
            setColor(theme.surface)
            cornerRadius = radiusDp * density
            setStroke((1f * density).toInt().coerceAtLeast(1), theme.border)
        }
    }

    fun applyWindowBars(window: Window, theme: PastelTheme) {
        window.statusBarColor = theme.canvasStart
        window.navigationBarColor = theme.canvasEnd
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
            var flags = window.decorView.systemUiVisibility
            flags = if (theme.isDark) {
                flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
            } else {
                flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            }
            window.decorView.systemUiVisibility = flags
        }
    }

    fun applyBackground(root: View, theme: PastelTheme) {
        root.background = makeCanvasDrawable(theme)
    }

    fun applyPillTint(view: View, color: Int) {
        view.backgroundTintList = ColorStateList.valueOf(color)
    }
}
