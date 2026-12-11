package com.retube.nativeapp

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

data class ReTubeSkin(
    val id: String, val label: String,
    val bgPage: Color, val bgBox: Color, val bgAlt: Color,
    val accent: Color, val accent2: Color, val border: Color,
    val textMain: Color, val textSub: Color, val navBg: Color,
    val bannerColors: List<Color>,
    val cornerDp: Dp = 12.dp, val borderDp: Dp = 1.dp,
    val isDark: Boolean = true, val gloss: Boolean = false, val mono: Boolean = false
)

val LocalReTubeSkin = staticCompositionLocalOf { retubeSkinFor("aero", null) }

val ALL_THEME_IDS = listOf(
    "aero" to "Frutiger Aero", "classic2007" to "Classic 2007", "winamp" to "Winamp Matrix",
    "xp" to "XP Luna", "emo" to "Y2K Emo", "fmetro" to "Frutiger Metro",
    "squiddle" to "Squiddlechum", "roblox" to "Roblox 2008", "monet" to "Material You"
)

fun retubeSkinFor(id: String, monet: ColorScheme?): ReTubeSkin = when (id) {
    "classic2007" -> ReTubeSkin(
        "classic2007", "Classic 2007", Color(0xFFFFFFFF), Color(0xFFF2F6FA), Color(0xFFB8CCE4),
        Color(0xFF003399), Color(0xFF4B79B8), Color(0xFF6E99C9), Color(0xFF000000), Color(0xFF444444),
        Color(0xFF6E99C9), listOf(Color(0xFF4B79B8), Color(0xFF6E99C9), Color(0xFF3E6BA8)), 3.dp, 1.5.dp, false
    )
    "winamp" -> ReTubeSkin(
        "winamp", "Winamp Matrix", Color(0xFF14171C), Color(0xFF1E222A), Color(0xFF252B36),
        Color(0xFF66FF66), Color(0xFF22AA44), Color(0xFF4A5568), Color(0xFFE2E8F0), Color(0xFFA0AEC0),
        Color(0xFF1F2937), listOf(Color(0xFF374151), Color(0xFF1F2937), Color(0xFF111827)), 2.dp, 1.5.dp, true, false, true
    )
    "xp" -> ReTubeSkin(
        "xp", "XP Luna", Color(0xFFECE9D8), Color(0xFFFFFFFF), Color(0xFFD8E4F8),
        Color(0xFF0054E3), Color(0xFF2F72E4), Color(0xFF7F9DB9), Color(0xFF000000), Color(0xFF444444),
        Color(0xFF225AD7), listOf(Color(0xFF0A246A), Color(0xFF2F72E4), Color(0xFF0055EA), Color(0xFF0046C7)), 4.dp, 1.5.dp, false, true
    )
    "squiddle" -> ReTubeSkin(
        "squiddle", "Squiddlechum", Color(0xFFE8B8E5), Color(0xFFF5DEFA), Color(0xFFDDB8E8),
        Color(0xFF00838F), Color(0xFFB478CC), Color(0xFFB9D7FF), Color(0xFF1A0028), Color(0xFF5A3A6A),
        Color(0xFFDDB8E8), listOf(Color(0xFFDDB8E8), Color(0xFFC89AD8), Color(0xFFB478CC)), 6.dp, 1.5.dp, false
    )
    "aero" -> ReTubeSkin(
        "aero", "Frutiger Aero", Color(0xFFDCF4FE), Color(0xFFFFFFFF), Color(0xFFC8EEFF),
        Color(0xFF0077B6), Color(0xFF30C8EE), Color(0xFF38B8E8), Color(0xFF06263B), Color(0xFF40687E),
        Color(0xFF29ADE3), listOf(Color(0xFFA8EDFF), Color(0xFF30C8EE), Color(0xFF0099DD), Color(0xFF14B4E8)), 16.dp, 1.5.dp, false, true
    )
    "emo" -> ReTubeSkin(
        "emo", "Y2K Emo", Color(0xFF0E0B10), Color(0xFF1A1218), Color(0xFF33112A),
        Color(0xFFFF007F), Color(0xFF00FFFF), Color(0xFFFF007F), Color(0xFFFCE4EC), Color(0xFFFFA6D2),
        Color(0xFF200517), listOf(Color(0xFF2D0820), Color(0xFFFF007F), Color(0xFF99004C)), 4.dp, 1.5.dp, true
    )
    "fmetro" -> ReTubeSkin(
        "fmetro", "Frutiger Metro", Color(0xFF062115), Color(0xFF0D2E1D), Color(0xFF154229),
        Color(0xFF8FF57A), Color(0xFF38B830), Color(0xFF2E6B47), Color(0xFFFFFFFF), Color(0xFFC2F0CC),
        Color(0xFF082214), listOf(Color(0xFF0E3620), Color(0xFF1A5E35), Color(0xFF071C11)), 10.dp, 1.dp, true, true
    )
    "roblox" -> ReTubeSkin(
        "roblox", "Roblox 2008", Color(0xFFB7CEF0), Color(0xFFFFFFFF), Color(0xFFDDE8F6),
        Color(0xFF003399), Color(0xFF2660A4), Color(0xFF6E99C9), Color(0xFF111111), Color(0xFF555555),
        Color(0xFF6E99C9), listOf(Color(0xFF1E3A5F), Color(0xFF2660A4), Color(0xFF0044B8)), 2.dp, 1.5.dp, false
    )
    else -> ReTubeSkin(
        "monet", "Material You",
        monet?.background ?: Color(0xFF0F0F12), monet?.surface ?: Color(0xFF18181D), monet?.surfaceVariant ?: Color(0xFF24242C),
        monet?.primary ?: Color(0xFFFF4E45), monet?.tertiary ?: Color(0xFF7B61FF), monet?.surfaceVariant ?: Color(0xFF2C2C36),
        monet?.onBackground ?: Color.White, monet?.onSurfaceVariant ?: Color(0xFFA0A0B0), monet?.surface ?: Color(0xFF18181D),
        listOf(monet?.primary ?: Color(0xFFFF4E45), monet?.tertiary ?: Color(0xFF7B61FF)), 18.dp, 0.dp, true
    )
}

@Composable
fun ReTubeTheme(mode: String, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val monet = if (mode == "monet" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) dynamicDarkColorScheme(ctx) else null
    val skin = remember(mode, monet) { retubeSkinFor(mode, monet) }
    val cs = if (skin.isDark) darkColorScheme(
        primary = skin.accent, secondary = skin.accent2, tertiary = skin.accent2,
        background = skin.bgPage, surface = skin.bgBox, surfaceVariant = skin.bgAlt,
        onBackground = skin.textMain, onSurface = skin.textMain, onSurfaceVariant = skin.textSub, outline = skin.border
    ) else lightColorScheme(
        primary = skin.accent, secondary = skin.accent2, tertiary = skin.accent2,
        background = skin.bgPage, surface = skin.bgBox, surfaceVariant = skin.bgAlt,
        onBackground = skin.textMain, onSurface = skin.textMain, onSurfaceVariant = skin.textSub, outline = skin.border
    )
    val t = MaterialTheme.typography
    val typo = if (skin.mono) t.copy(
        bodyLarge = t.bodyLarge.copy(fontFamily = FontFamily.Monospace),
        bodyMedium = t.bodyMedium.copy(fontFamily = FontFamily.Monospace),
        bodySmall = t.bodySmall.copy(fontFamily = FontFamily.Monospace),
        titleLarge = t.titleLarge.copy(fontFamily = FontFamily.Monospace),
        titleMedium = t.titleMedium.copy(fontFamily = FontFamily.Monospace),
        labelMedium = t.labelMedium.copy(fontFamily = FontFamily.Monospace)
    ) else t
    CompositionLocalProvider(LocalReTubeSkin provides skin) { MaterialTheme(colorScheme = cs, typography = typo, content = content) }
}

@Composable
fun SkinPanel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val skin = LocalReTubeSkin.current
    val shape = RoundedCornerShape(skin.cornerDp)
    val b = if (skin.borderDp > 0.dp) Modifier.border(BorderStroke(skin.borderDp, skin.border), shape) else Modifier
    Column(modifier = modifier.clip(shape).background(skin.bgBox).then(b), content = content)
}
