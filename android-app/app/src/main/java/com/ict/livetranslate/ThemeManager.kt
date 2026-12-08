package com.ict.livetranslate

import android.graphics.Color
import android.graphics.drawable.GradientDrawable

/**
 * 60-30-10 Color Rule theme tokens:
 * - 60% Dominant: bg
 * - 30% Secondary: card, inputBg, navBg
 * - 10% Accent: accent (+ guaranteed-contrast onAccent), accentSoft
 */
data class NexsusTheme(
    val id: String,
    val label: String,
    val isDark: Boolean,
    val bg: Int,
    val card: Int,
    val cardBorder: Int,
    val inputBg: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val accent: Int,
    val onAccent: Int,
    val accentSoft: Int,
    val statusGood: Int,
    val danger: Int,
    val navBg: Int
)

object ThemeManager {
    val themes = listOf(
        // --- Dark Themes (60-30-10) ---
        NexsusTheme(
            id = "obsidian_gold",
            label = "Obsidian Gold",
            isDark = true,
            bg = Color.parseColor("#0B0D13"),
            card = Color.parseColor("#151923"),
            cardBorder = Color.parseColor("#2A3142"),
            inputBg = Color.parseColor("#0F121A"),
            textPrimary = Color.parseColor("#F8FAFC"),
            textSecondary = Color.parseColor("#A5B0C6"),
            accent = Color.parseColor("#F59E0B"),
            onAccent = Color.parseColor("#111318"),
            accentSoft = Color.parseColor("#2B2314"),
            statusGood = Color.parseColor("#34D399"),
            danger = Color.parseColor("#E11D48"),
            navBg = Color.parseColor("#121620")
        ),
        NexsusTheme(
            id = "pastel_violet",
            label = "Cosmic Violet",
            isDark = true,
            bg = Color.parseColor("#0F0C1D"),
            card = Color.parseColor("#1A1530"),
            cardBorder = Color.parseColor("#352B5C"),
            inputBg = Color.parseColor("#120E24"),
            textPrimary = Color.parseColor("#F5F3FF"),
            textSecondary = Color.parseColor("#B9ACE8"),
            accent = Color.parseColor("#A78BFA"),
            onAccent = Color.parseColor("#120D24"),
            accentSoft = Color.parseColor("#2A214A"),
            statusGood = Color.parseColor("#6EE7B7"),
            danger = Color.parseColor("#E11D48"),
            navBg = Color.parseColor("#161129")
        ),
        NexsusTheme(
            id = "midnight_mint",
            label = "Midnight Mint",
            isDark = true,
            bg = Color.parseColor("#081216"),
            card = Color.parseColor("#112128"),
            cardBorder = Color.parseColor("#223B46"),
            inputBg = Color.parseColor("#0C181D"),
            textPrimary = Color.parseColor("#ECFDF5"),
            textSecondary = Color.parseColor("#94CEC2"),
            accent = Color.parseColor("#2DD4BF"),
            onAccent = Color.parseColor("#06201D"),
            accentSoft = Color.parseColor("#153236"),
            statusGood = Color.parseColor("#6EE7B7"),
            danger = Color.parseColor("#E11D48"),
            navBg = Color.parseColor("#0E1B21")
        ),
        NexsusTheme(
            id = "ocean_cobalt",
            label = "Ocean Cobalt",
            isDark = true,
            bg = Color.parseColor("#09111F"),
            card = Color.parseColor("#121E33"),
            cardBorder = Color.parseColor("#25395C"),
            inputBg = Color.parseColor("#0D1729"),
            textPrimary = Color.parseColor("#F0F9FF"),
            textSecondary = Color.parseColor("#9BB8DA"),
            accent = Color.parseColor("#38BDF8"),
            onAccent = Color.parseColor("#081926"),
            accentSoft = Color.parseColor("#172C47"),
            statusGood = Color.parseColor("#34D399"),
            danger = Color.parseColor("#E11D48"),
            navBg = Color.parseColor("#0F192B")
        ),
        NexsusTheme(
            id = "crimson_noir",
            label = "Crimson Rose",
            isDark = true,
            bg = Color.parseColor("#140B10"),
            card = Color.parseColor("#22131B"),
            cardBorder = Color.parseColor("#472638"),
            inputBg = Color.parseColor("#1A0E15"),
            textPrimary = Color.parseColor("#FFF1F2"),
            textSecondary = Color.parseColor("#D6A5B8"),
            accent = Color.parseColor("#FB7185"),
            onAccent = Color.parseColor("#1E0910"),
            accentSoft = Color.parseColor("#3B1B28"),
            statusGood = Color.parseColor("#6EE7B7"),
            danger = Color.parseColor("#E11D48"),
            navBg = Color.parseColor("#1C1016")
        ),

        // --- Light Themes (60-30-10) ---
        NexsusTheme(
            id = "sakura_blush",
            label = "Sakura Blush",
            isDark = false,
            bg = Color.parseColor("#FFF5F7"),
            card = Color.parseColor("#FFFFFF"),
            cardBorder = Color.parseColor("#FBCFE8"),
            inputBg = Color.parseColor("#FFF9FA"),
            textPrimary = Color.parseColor("#3B0D1E"),
            textSecondary = Color.parseColor("#7D4258"),
            accent = Color.parseColor("#BE123C"),
            onAccent = Color.parseColor("#FFFFFF"),
            accentSoft = Color.parseColor("#FCE7F3"),
            statusGood = Color.parseColor("#047857"),
            danger = Color.parseColor("#BE123C"),
            navBg = Color.parseColor("#FFFFFF")
        ),
        NexsusTheme(
            id = "matcha_cream",
            label = "Matcha Cream",
            isDark = false,
            bg = Color.parseColor("#F2F6F1"),
            card = Color.parseColor("#FFFFFF"),
            cardBorder = Color.parseColor("#CFE0CC"),
            inputBg = Color.parseColor("#F8FAF7"),
            textPrimary = Color.parseColor("#14281D"),
            textSecondary = Color.parseColor("#496354"),
            accent = Color.parseColor("#15803D"),
            onAccent = Color.parseColor("#FFFFFF"),
            accentSoft = Color.parseColor("#DCFCE7"),
            statusGood = Color.parseColor("#15803D"),
            danger = Color.parseColor("#BE123C"),
            navBg = Color.parseColor("#FFFFFF")
        ),
        NexsusTheme(
            id = "sky_breeze",
            label = "Sky Breeze",
            isDark = false,
            bg = Color.parseColor("#F0F7FF"),
            card = Color.parseColor("#FFFFFF"),
            cardBorder = Color.parseColor("#BFDBFE"),
            inputBg = Color.parseColor("#F8FBFF"),
            textPrimary = Color.parseColor("#0F2544"),
            textSecondary = Color.parseColor("#476282"),
            accent = Color.parseColor("#0369A1"),
            onAccent = Color.parseColor("#FFFFFF"),
            accentSoft = Color.parseColor("#E0F2FE"),
            statusGood = Color.parseColor("#047857"),
            danger = Color.parseColor("#BE123C"),
            navBg = Color.parseColor("#FFFFFF")
        ),
        NexsusTheme(
            id = "lavender_light",
            label = "Soft Lavender",
            isDark = false,
            bg = Color.parseColor("#F5F3FF"),
            card = Color.parseColor("#FFFFFF"),
            cardBorder = Color.parseColor("#DDD6FE"),
            inputBg = Color.parseColor("#FAF8FF"),
            textPrimary = Color.parseColor("#1E1B4B"),
            textSecondary = Color.parseColor("#5B4D8A"),
            accent = Color.parseColor("#6D28D9"),
            onAccent = Color.parseColor("#FFFFFF"),
            accentSoft = Color.parseColor("#EDE9FE"),
            statusGood = Color.parseColor("#047857"),
            danger = Color.parseColor("#BE123C"),
            navBg = Color.parseColor("#FFFFFF")
        ),
        NexsusTheme(
            id = "warm_latte",
            label = "Warm Latte",
            isDark = false,
            bg = Color.parseColor("#FAF6F0"),
            card = Color.parseColor("#FFFFFF"),
            cardBorder = Color.parseColor("#E5D9C8"),
            inputBg = Color.parseColor("#FDFBF7"),
            textPrimary = Color.parseColor("#29211B"),
            textSecondary = Color.parseColor("#6E5D50"),
            accent = Color.parseColor("#C2410C"),
            onAccent = Color.parseColor("#FFFFFF"),
            accentSoft = Color.parseColor("#FFEDD5"),
            statusGood = Color.parseColor("#0F766E"),
            danger = Color.parseColor("#BE123C"),
            navBg = Color.parseColor("#FFFFFF")
        )
    )

    fun byId(id: String?): NexsusTheme {
        val resolved = if (id == "cloud_cream") "warm_latte" else id
        return themes.firstOrNull { it.id == resolved } ?: themes.first()
    }

    fun roundedBox(
        fillColor: Int,
        strokeColor: Int,
        radiusDp: Float,
        density: Float,
        strokeWidthDp: Float = 1f
    ): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * density
            setColor(fillColor)
            setStroke((strokeWidthDp * density).toInt().coerceAtLeast(1), strokeColor)
        }
    }
}
