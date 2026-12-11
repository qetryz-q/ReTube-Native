package com.retube.nativeapp

import android.os.Build
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class ReTubeSkin(
    val id: String, val label: String,
    val bgPage: Color, val bgBox: Color, val bgAlt: Color,
    val accent: Color, val accent2: Color, val border: Color,
    val bevelLight: Color, val bevelDark: Color,
    val textMain: Color, val textSub: Color, val navBg: Color,
    val bannerColors: List<Color>, val winBarColors: List<Color>, val winBarText: Color,
    val btnColors: List<Color>, val btnText: Color,
    val cornerDp: Dp = 4.dp, val borderDp: Dp = 2.dp,
    val isDark: Boolean = false, val gloss: Boolean = false, val mono: Boolean = false
)

val LocalReTubeSkin = staticCompositionLocalOf { retubeSkinFor("aero", null) }

val ALL_THEME_IDS = listOf(
    "aero" to "Frutiger Aero", "classic2007" to "Classic 2007", "winamp" to "Winamp Matrix",
    "xp" to "XP Luna", "emo" to "Y2K Emo", "fmetro" to "Frutiger Metro",
    "squiddle" to "Squiddlechum", "roblox" to "Roblox 2008", "monet" to "Material You"
)

fun retubeSkinFor(id: String, monet: ColorScheme?): ReTubeSkin = when (id) {
    "classic2007" -> ReTubeSkin(
        "classic2007", "Classic 2007", Color(0xFFFFFFFF), Color(0xFFFFFFFF), Color(0xFFF2F6FA),
        Color(0xFF003399), Color(0xFF4B79B8), Color(0xFF6E99C9), Color(0xFFFFFFFF), Color(0xFF888888),
        Color(0xFF000000), Color(0xFF444444), Color(0xFF6E99C9),
        listOf(Color(0xFF4B79B8), Color(0xFF6E99C9), Color(0xFF3E6BA8)),
        listOf(Color(0xFF6E99C9), Color(0xFF4B79B8)), Color.White,
        listOf(Color(0xFFF8FBFF), Color(0xFFD6E4F5)), Color(0xFF003399), 2.dp, 2.dp, false
    )
    "winamp" -> ReTubeSkin(
        "winamp", "Winamp Matrix", Color(0xFF14171C), Color(0xFF1E222A), Color(0xFF252B36),
        Color(0xFF66FF66), Color(0xFF22AA44), Color(0xFF4A5568), Color(0xFF4A5568), Color(0xFF0A0D12),
        Color(0xFFE2E8F0), Color(0xFFA0AEC0), Color(0xFF1F2937),
        listOf(Color(0xFF374151), Color(0xFF1F2937), Color(0xFF111827)),
        listOf(Color(0xFF374151), Color(0xFF1A202C)), Color(0xFF66FF66),
        listOf(Color(0xFF2D3748), Color(0xFF1A202C)), Color(0xFF66FF66), 2.dp, 2.dp, true, false, true
    )
    "xp" -> ReTubeSkin(
        "xp", "XP Luna", Color(0xFFECE9D8), Color(0xFFFFFFFF), Color(0xFFF7F5EA),
        Color(0xFF0054E3), Color(0xFF2F72E4), Color(0xFF0054E3), Color(0xFFFFFFFF), Color(0xFF7F9DB9),
        Color(0xFF000000), Color(0xFF444444), Color(0xFF225AD7),
        listOf(Color(0xFF0A246A), Color(0xFF2F72E4), Color(0xFF0055EA), Color(0xFF0046C7)),
        listOf(Color(0xFF2F72E4), Color(0xFF0055EA), Color(0xFF0046C7)), Color.White,
        listOf(Color(0xFFFFFFFF), Color(0xFFE3DFD1)), Color(0xFF000000), 5.dp, 2.dp, false, true
    )
    "squiddle" -> ReTubeSkin(
        "squiddle", "Squiddlechum", Color(0xFFE8B8E5), Color(0xFFF5DEFA), Color(0xFFEDD5F5),
        Color(0xFF00838F), Color(0xFFB478CC), Color(0xFFB9D7FF), Color(0xFFFFFFFF), Color(0xFF7A4FA0),
        Color(0xFF1A0028), Color(0xFF5A3A6A), Color(0xFFC89AD8),
        listOf(Color(0xFFDDB8E8), Color(0xFFC89AD8), Color(0xFFB478CC)),
        listOf(Color(0xFFC89AD8), Color(0xFFB478CC)), Color(0xFFFFE655),
        listOf(Color(0xFFFFF5FF), Color(0xFFE6C8F2)), Color(0xFF1A0028), 4.dp, 2.dp, false
    )
    "aero" -> ReTubeSkin(
        "aero", "Frutiger Aero", Color(0xFFDCF4FE), Color(0xFFFFFFFF), Color(0xFFEDF9FF),
        Color(0xFF0077B6), Color(0xFF30C8EE), Color(0xFF38B8E8), Color(0xFFFFFFFF), Color(0xFF7ED6F8),
        Color(0xFF06263B), Color(0xFF40687E), Color(0xFF29ADE3),
        listOf(Color(0xFFA8EDFF), Color(0xFF30C8EE), Color(0xFF0099DD), Color(0xFF14B4E8)),
        listOf(Color(0xFF8EE5FF), Color(0xFF1FB5E8), Color(0xFF0088CC)), Color.White,
        listOf(Color(0xFFE6FAFF), Color(0xFF9DE4FF), Color(0xFF56CCF2)), Color(0xFF003859), 12.dp, 1.5.dp, false, true
    )
    "emo" -> ReTubeSkin(
        "emo", "Y2K Emo", Color(0xFF0E0B10), Color(0xFF1A1218), Color(0xFF261622),
        Color(0xFFFF007F), Color(0xFF00FFFF), Color(0xFFFF007F), Color(0xFFFF66B2), Color(0xFF660033),
        Color(0xFFFCE4EC), Color(0xFFFFA6D2), Color(0xFF200517),
        listOf(Color(0xFF2D0820), Color(0xFFFF007F), Color(0xFF99004C)),
        listOf(Color(0xFF3D0C2A), Color(0xFFB30059)), Color(0xFF00FFFF),
        listOf(Color(0xFF33112A), Color(0xFF1A0816)), Color(0xFFFF66B2), 3.dp, 2.dp, true
    )
    "fmetro" -> ReTubeSkin(
        "fmetro", "Frutiger Metro", Color(0xFF071006), Color(0xFF0D1D0B), Color(0xFF163012),
        Color(0xFF8CE600), Color(0xFFA6FF1F), Color(0xFF8CE600), Color(0xFFA6FF1F), Color(0xFF000000),
        Color(0xFFF4FFEB), Color(0xFFB8E699), Color(0xFF0A1A08),
        listOf(Color(0xFF16360C), Color(0xFF255912), Color(0xFF071006)),
        listOf(Color(0xFF234D14), Color(0xFF0F2608)), Color(0xFFA6FF1F),
        listOf(Color(0xFF2A5E16), Color(0xFF15330B)), Color(0xFFF4FFEB), 5.dp, 2.dp, true, true
    )
    "roblox" -> ReTubeSkin(
        "roblox", "Roblox 2008", Color(0xFFB7CEF0), Color(0xFFFFFFFF), Color(0xFFDDE8F6),
        Color(0xFF003399), Color(0xFF389E4D), Color(0xFF003399), Color(0xFFFFFFFF), Color(0xFF6E99C9),
        Color(0xFF111111), Color(0xFF444444), Color(0xFF4B79B8),
        listOf(Color(0xFF1E3A5F), Color(0xFF2660A4), Color(0xFF0044B8)),
        listOf(Color(0xFF6E99C9), Color(0xFF4B79B8)), Color.White,
        listOf(Color(0xFF56C26D), Color(0xFF2B8A3E)), Color.White, 2.dp, 2.dp, false
    )
    else -> ReTubeSkin(
        "monet", "Material You",
        monet?.background ?: Color(0xFF121016), monet?.surface ?: Color(0xFF1E1A24), monet?.surfaceVariant ?: Color(0xFF2B2433),
        monet?.primary ?: Color(0xFFF7B5CE), monet?.tertiary ?: Color(0xFFC5B4FF), monet?.outline ?: Color(0xFF4A4056),
        Color.White.copy(alpha = 0.08f), Color.Black.copy(alpha = 0.3f),
        monet?.onBackground ?: Color(0xFFFCEEF3), monet?.onSurfaceVariant ?: Color(0xFFC9B8C4), monet?.surface ?: Color(0xFF1E1A24),
        listOf(monet?.primaryContainer ?: Color(0xFF3F2431), monet?.surface ?: Color(0xFF1F0F17)),
        listOf(monet?.surfaceVariant ?: Color(0xFF2F2333), monet?.surface ?: Color(0xFF1F1624)), monet?.primary ?: Color(0xFFF7B5CE),
        listOf(monet?.primary ?: Color(0xFFF7B5CE), monet?.primary ?: Color(0xFFF7B5CE)), Color(0xFF1F0F17), 18.dp, 1.dp, true
    )
}

@Composable
fun ReTubeTheme(mode: String, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val monet = if (mode == "monet" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) dynamicDarkColorScheme(ctx) else null
    val skin = remember(mode, monet) { retubeSkinFor(mode, monet) }
    val cs = if (skin.isDark) darkColorScheme(
        primary = skin.accent, secondary = skin.accent2, background = skin.bgPage, surface = skin.bgBox,
        surfaceVariant = skin.bgAlt, onBackground = skin.textMain, onSurface = skin.textMain, onSurfaceVariant = skin.textSub, outline = skin.border
    ) else lightColorScheme(
        primary = skin.accent, secondary = skin.accent2, background = skin.bgPage, surface = skin.bgBox,
        surfaceVariant = skin.bgAlt, onBackground = skin.textMain, onSurface = skin.textMain, onSurfaceVariant = skin.textSub, outline = skin.border
    )
    val t = MaterialTheme.typography
    val typo = if (skin.mono) t.copy(
        bodyLarge = t.bodyLarge.copy(fontFamily = FontFamily.Monospace),
        bodyMedium = t.bodyMedium.copy(fontFamily = FontFamily.Monospace),
        bodySmall = t.bodySmall.copy(fontFamily = FontFamily.Monospace),
        titleMedium = t.titleMedium.copy(fontFamily = FontFamily.Monospace),
        labelMedium = t.labelMedium.copy(fontFamily = FontFamily.Monospace)
    ) else t
    CompositionLocalProvider(LocalReTubeSkin provides skin) { MaterialTheme(colorScheme = cs, typography = typo, content = content) }
}

@Composable
fun RetroWindowBox(
    title: String? = null,
    modifier: Modifier = Modifier,
    rightContent: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    val skin = LocalReTubeSkin.current
    val shape = RoundedCornerShape(skin.cornerDp)
    Column(
        modifier = modifier.fillMaxWidth().clip(shape).background(skin.bgBox)
            .border(BorderStroke(skin.borderDp, skin.border), shape)
            .drawBehind {
                drawLine(skin.bevelLight, Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = 2f)
                drawLine(skin.bevelDark, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 3f)
            }
    ) {
        if (title != null) {
            Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(skin.winBarColors))) {
                if (skin.gloss) Box(Modifier.fillMaxWidth().height(14.dp).background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.35f), Color.Transparent))))
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, color = skin.winBarText, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    rightContent()
                }
            }
            HorizontalDivider(thickness = 1.dp, color = skin.border)
        }
        Column(Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
fun RetroButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = false, compact: Boolean = false) {
    val skin = LocalReTubeSkin.current
    val shape = RoundedCornerShape(skin.cornerDp.coerceAtMost(10.dp))
    val bg = if (primary) skin.winBarColors else skin.btnColors
    val fg = if (primary) skin.winBarText else skin.btnText
    Box(
        modifier = modifier.clip(shape).background(Brush.verticalGradient(bg))
            .border(BorderStroke(1.5.dp, skin.border), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = if (compact) 8.dp else 12.dp, vertical = if (compact) 5.dp else 8.dp),
        contentAlignment = Alignment.Center
    ) {
        if (skin.gloss) Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.28f), Color.Transparent, Color.Transparent))))
        Text(text, color = fg, fontWeight = FontWeight.Bold, fontSize = if (compact) 11.sp else 12.sp, maxLines = 1)
    }
}

@Composable
fun RetroInput(
    value: String, onValueChange: (String) -> Unit, placeholder: String,
    modifier: Modifier = Modifier, singleLine: Boolean = true, onImeAction: (() -> Unit)? = null
) {
    val skin = LocalReTubeSkin.current
    val shape = RoundedCornerShape(skin.cornerDp.coerceAtMost(8.dp))
    Box(
        modifier = modifier.clip(shape).background(if (skin.isDark) Color(0xFF0B0D11) else Color.White)
            .border(BorderStroke(1.5.dp, skin.bevelDark), shape).padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        if (value.isEmpty()) Text(placeholder, color = skin.textSub, fontSize = 13.sp)
        BasicTextField(
            value = value, onValueChange = onValueChange, singleLine = singleLine,
            textStyle = TextStyle(color = skin.textMain, fontSize = 13.sp, fontFamily = if (skin.mono) FontFamily.Monospace else FontFamily.Default),
            cursorBrush = SolidColor(skin.accent), modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(imeAction = if (onImeAction != null) ImeAction.Search else ImeAction.Default),
            keyboardActions = KeyboardActions(onSearch = { onImeAction?.invoke() })
        )
    }
}
