package com.retube.nativeapp

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlin.math.roundToInt

val BANNER_STYLES = listOf(
    "squiddle" to "Squiddlechum", "aero" to "Frutiger Aero", "fmetro" to "Metro Punk",
    "metro" to "Metro Aurora", "emo" to "Scene / Emo", "myou" to "Material You",
    "roblox" to "Roblox 2008", "classic" to "Classic 2007"
)

val FRAME_STYLES = listOf(
    "squiddle" to "Squiddle", "aero" to "Aero Glass", "fmetro" to "Metro Ring",
    "metro" to "Vector", "emo" to "Emo 2007", "msn" to "MSN Green",
    "myou" to "Squircle", "roblox" to "Roblox Brick", "none" to "Classic"
)

val MOOD_LIST = listOf(
    "Chummy" to "chummy.png", "Insolent" to "insolent.png", "Smooth" to "smooth.png",
    "Pranky" to "pranky.png", "Mystified" to "mystified.png", "Rancorous" to "rancorous.png",
    "Ecstatic" to "ecstatic.png", "Relaxed" to "relaxed.png", "Amazed" to "amazed.png",
    "Bemused" to "bemused.png", "Distraught" to "distraught.png", "Frutiger Aero" to null
)

fun resolveAssetUrl(raw: String): String = when {
    raw.startsWith("/assets/") -> "file:///android_asset/${raw.removePrefix("/assets/")}"
    raw.startsWith("assets/") -> "file:///android_asset/${raw.removePrefix("assets/")}"
    else -> raw
}

private data class BannerVisual(
    val bg: List<Color>, val border: Color, val text: Color, val accent: Color,
    val bioBg: Color, val bioBorder: Color, val bioText: Color, val cornerDp: Float = 4f,
    val isRoblox: Boolean = false, val isMetroLeft: Boolean = false, val isFmetroSvg: Boolean = false, val gloss: Boolean = false
)

private fun bannerVisualFor(id: String): BannerVisual = when (id) {
    "aero" -> BannerVisual(listOf(Color(0xFFD9F7FF), Color(0xFF8CE0FF), Color(0xFFB8F2E6), Color(0xFFE6FFFA)), Color(0xFF0099CC), Color(0xFF002B44), Color(0xFF004477), Color.White.copy(0.75f), Color(0xFF0099CC), Color(0xFF002B44), 6f, gloss = true)
    "metro" -> BannerVisual(listOf(Color(0xFFE8F8E8), Color(0xFFD0F0FD), Color(0xFFFFF5D6)), Color(0xFF00A4EF), Color(0xFF111111), Color(0xFF006699), Color.White.copy(0.75f), Color(0xFF00A4EF), Color(0xFF111111), 4f, isMetroLeft = true)
    "fmetro" -> BannerVisual(listOf(Color(0xFF071006), Color(0xFF071006)), Color(0xFF8CE600), Color(0xFFF4FFEB), Color(0xFFA6FF1F), Color(0xD4050A05), Color(0xFF8CE600), Color(0xFFEEFFD8), 5f, isFmetroSvg = true)
    "emo" -> BannerVisual(listOf(Color(0xFF1A1118), Color(0xFF2B1224)), Color(0xFFFF007F), Color(0xFFFCE4EC), Color(0xFFFF66B2), Color(0x99000000), Color(0xFFFF007F), Color(0xFFFFD1E8), 3f)
    "squiddle" -> BannerVisual(listOf(Color(0xFFEDD5F5), Color(0xFFDDB8E8), Color(0xFFCCE4FF)), Color(0xFFB9D7FF), Color(0xFF1A0028), Color(0xFF00838F), Color.White.copy(0.78f), Color(0xFFB9D7FF), Color(0xFF1A0028), 4f)
    "roblox" -> BannerVisual(listOf(Color(0xFF8FC8F2), Color(0xFFCFE9FC)), Color(0xFF003399), Color(0xFF111111), Color(0xFF003399), Color.White.copy(0.88f), Color(0xFF003399), Color(0xFF111111), 2f, isRoblox = true)
    "myou" -> BannerVisual(listOf(Color(0xFF3F2431), Color(0xFF1F0F17)), Color(0xFFF7B5CE), Color(0xFFFCEEF3), Color(0xFFF7B5CE), Color.White.copy(0.12f), Color.Transparent, Color(0xFFFCEEF3), 18f)
    else -> BannerVisual(listOf(Color(0xFFF2F6FA), Color(0xFFE3ECF6)), Color(0xFF6E99C9), Color(0xFF000000), Color(0xFF003399), Color.White.copy(0.78f), Color(0xFF6E99C9), Color(0xFF111111), 3f)
}

@Composable
fun FramedAvatar(avatarUrl: String, frame: String, sizePx: Float, scale: Float) {
    val s = (sizePx * scale).dp
    val pad = (4f * scale).dp
    val shape: Shape = when (frame) {
        "fmetro" -> CircleShape
        "aero" -> RoundedCornerShape((10f * scale).dp)
        "myou" -> RoundedCornerShape((18f * scale).dp)
        "msn" -> RoundedCornerShape((8f * scale).dp)
        else -> RoundedCornerShape((4f * scale).dp)
    }
    val bgBrush = when (frame) {
        "aero" -> Brush.linearGradient(listOf(Color(0xFFA8F9FF), Color(0xFF00B4DB), Color(0xFF0083B0), Color(0xFF72EDF2)))
        "fmetro" -> Brush.radialGradient(listOf(Color(0xFF050805), Color(0xFFA6FF1F), Color(0xFF050805), Color(0xFFC8DBC2)))
        "squiddle" -> Brush.linearGradient(listOf(Color(0xFFFFD0FA), Color(0xFFDDB8E8), Color(0xFF00B2C6)))
        "roblox" -> Brush.linearGradient(listOf(Color(0xFFF5CD30), Color(0xFF0D69AC), Color(0xFF4B974B)))
        "emo" -> Brush.linearGradient(listOf(Color(0xFFFF007F), Color(0xFF111111), Color(0xFFFF007F)))
        "msn" -> Brush.linearGradient(listOf(Color(0xFF9DF25D), Color(0xFF38B000)))
        "myou" -> Brush.linearGradient(listOf(Color(0xFFF7B5CE), Color(0xFF8B4F6A)))
        else -> Brush.linearGradient(listOf(Color(0xFFE6EFF9), Color(0xFF6E99C9)))
    }
    val borderColor = when (frame) {
        "aero", "fmetro" -> Color.White
        "squiddle" -> Color(0xFFB9D7FF)
        "emo" -> Color(0xFFFF007F)
        "roblox" -> Color(0xFF111111)
        "msn" -> Color(0xFF1E7A00)
        else -> Color(0xFF6E99C9)
    }
    Box(Modifier.size(s + pad * 2).clip(shape).background(bgBrush).border(BorderStroke((2f * scale).dp, borderColor), shape).padding(pad)) {
        if (avatarUrl.isNotBlank()) {
            AsyncImage(model = resolveAssetUrl(avatarUrl), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().clip(shape).border(1.dp, Color.Black.copy(0.25f), shape))
        }
    }
}

@Composable
fun ProfileBannerCard(
    name: String, tag: String, uid: String, avatarUrl: String, status: String, bio: String,
    mood: String, banner: String, frame: String, stickers: List<BannerSticker>,
    playsCount: Int = 0, nowPlaying: String = "", nowPlayingTrack: Track? = null,
    top5: List<Track> = emptyList(), fixedHeight: Boolean = false,
    editMode: Boolean = false, selectedStickerId: String? = null,
    onSelectSticker: (String) -> Unit = {}, onMoveSticker: (String, Float, Float) -> Unit = { _, _, _ -> },
    onPlayTrack: (Track) -> Unit = {}, onRemoveFriend: (() -> Unit)? = null
) {
    val vis = remember(banner) { bannerVisualFor(banner) }
    val moodFile = remember(mood) { MOOD_LIST.firstOrNull { it.first.equals(mood, true) }?.second }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stageW = maxWidth.coerceAtMost(480.dp)
        val scale = (stageW.value / 480f).coerceIn(0.45f, 1f)
        val minH = (230f * scale).dp
        val density = LocalDensity.current
        var stagePx by remember { mutableStateOf(IntSize.Zero) }
        val shape = RoundedCornerShape((vis.cornerDp * scale).dp)
        val sizeMod = if (fixedHeight) Modifier.width(stageW).height(minH) else Modifier.width(stageW).defaultMinSize(minHeight = minH)

        Box(
            sizeMod.clip(shape).background(Brush.verticalGradient(vis.bg))
                .border(BorderStroke((2f * scale).dp, vis.border), shape)
                .onGloballyPositioned { stagePx = it.size }
        ) {
            if (vis.isFmetroSvg) {
                AsyncImage(model = "file:///android_asset/banners/fmetro.svg", contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
            }
            if (vis.isRoblox) Box(Modifier.matchParentSize()) { Box(Modifier.fillMaxWidth().fillMaxHeight(0.45f).align(Alignment.BottomCenter).background(Brush.verticalGradient(listOf(Color(0xFF389E4D), Color(0xFF277838))))) }
            if (vis.isMetroLeft) Box(Modifier.matchParentSize()) { Box(Modifier.width((6f * scale).dp).fillMaxHeight().align(Alignment.CenterStart).background(Color(0xFF76B900))) }
            if (vis.gloss) Box(Modifier.fillMaxWidth().height((28f * scale).dp).background(Brush.verticalGradient(listOf(Color.White.copy(0.42f), Color.Transparent))))

            // LAYER 1 (z=2): Stickers on exact 480px logical stage
            if (stagePx.width > 0 && stagePx.height > 0) {
                stickers.sortedBy { it.z }.forEach { st ->
                    val sizeDp = (st.size * scale).dp
                    val sizePx = with(density) { sizeDp.toPx() }
                    val cx = (st.x / 100f) * stagePx.width
                    val cy = (st.y / 100f) * stagePx.height
                    val sel = editMode && st.id == selectedStickerId
                    val dragMod = if (editMode) {
                        Modifier.pointerInput(st.id, stagePx) { detectTapGestures { onSelectSticker(st.id) } }
                            .pointerInput(st.id, stagePx) {
                                detectDragGestures(onDragStart = { onSelectSticker(st.id) }) { ch, amt ->
                                    ch.consume()
                                    onMoveSticker(st.id, (amt.x / stagePx.width) * 100f, (amt.y / stagePx.height) * 100f)
                                }
                            }
                    } else Modifier
                    AsyncImage(
                        model = resolveAssetUrl(st.src), contentDescription = null, contentScale = ContentScale.Fit,
                        modifier = Modifier.offset { IntOffset((cx - sizePx / 2f).roundToInt(), (cy - sizePx / 2f).roundToInt()) }
                            .size(sizeDp).graphicsLayer { rotationZ = st.rot }
                            .then(if (sel) Modifier.border(1.5.dp, Color.Yellow).background(Color.White.copy(0.2f)) else Modifier)
                            .then(dragMod)
                    )
                }
            }

            // LAYER 2 (z=10): Exact foreground matching index.html
            Column(Modifier.fillMaxWidth().padding((10f * scale).dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FramedAvatar(avatarUrl, frame, 64f, scale)
                    Spacer(Modifier.width((12f * scale).dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            buildAnnotatedString {
                                withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = (15f * scale).sp, color = vis.accent)) { append(name) }
                                withStyle(SpanStyle(fontWeight = FontWeight.Normal, fontSize = (11f * scale).sp, color = vis.text.copy(0.88f))) {
                                    append(" (" + (if (tag.isNotBlank()) "#$tag" else "RTM:$uid") + ")")
                                }
                            }, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        if (status.isNotBlank()) {
                            Text("\"$status\"", color = vis.text, fontStyle = FontStyle.Italic, fontSize = (11.5f * scale).sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = (2f * scale).dp))
                        }
                        Row(Modifier.padding(top = (4f * scale).dp), horizontalArrangement = Arrangement.spacedBy((4f * scale).dp), verticalAlignment = Alignment.CenterVertically) {
                            if (mood.isNotBlank()) {
                                Row(
                                    Modifier.clip(RoundedCornerShape((10f * scale).dp)).background(Color(0xFF2F6EE5)).border(1.dp, Color.White.copy(0.75f), RoundedCornerShape((10f * scale).dp)).padding(horizontal = (7f * scale).dp, vertical = (2f * scale).dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (moodFile != null) {
                                        AsyncImage(model = "file:///android_asset/squiddle/$moodFile", contentDescription = null, modifier = Modifier.size((13f * scale).dp))
                                        Spacer(Modifier.width((3f * scale).dp))
                                    }
                                    Text(mood, color = Color.White, fontWeight = FontWeight.Bold, fontSize = (10f * scale).sp)
                                }
                            }
                            Box(Modifier.clip(RoundedCornerShape((10f * scale).dp)).background(Color(0xFF2F6EE5)).border(1.dp, Color.White.copy(0.75f), RoundedCornerShape((10f * scale).dp)).padding(horizontal = (7f * scale).dp, vertical = (2f * scale).dp)) {
                                Text("Plays: $playsCount", color = Color.White, fontWeight = FontWeight.Bold, fontSize = (10f * scale).sp)
                            }
                        }
                    }
                    if (onRemoveFriend != null) {
                        Box(
                            Modifier.align(Alignment.Top).size((24f * scale).dp).clip(RoundedCornerShape((3f * scale).dp))
                                .background(Color.White.copy(0.9f)).border(1.dp, Color(0xFF444444), RoundedCornerShape((3f * scale).dp))
                                .clickable(onClick = onRemoveFriend), contentAlignment = Alignment.Center
                        ) { Text("×", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = (13f * scale).sp) }
                    }
                }
                if (bio.isNotBlank()) {
                    Box(
                        Modifier.padding(top = (6f * scale).dp).widthIn(max = stageW - (20f * scale).dp)
                            .clip(RoundedCornerShape((3f * scale).dp)).background(vis.bioBg)
                            .border(BorderStroke(1.dp, vis.bioBorder), RoundedCornerShape((3f * scale).dp))
                            .padding(horizontal = (7f * scale).dp, vertical = (4f * scale).dp)
                    ) { Text(bio, color = vis.bioText, fontSize = (10.5f * scale).sp, lineHeight = (13.5f * scale).sp) }
                }
                if (nowPlaying.isNotBlank()) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = (6f * scale).dp).clip(RoundedCornerShape((3f * scale).dp))
                            .background(Color(0xFF0F1F0F)).border(1.dp, Color(0xFF5C7A5C), RoundedCornerShape((3f * scale).dp))
                            .padding(horizontal = (8f * scale).dp, vertical = (5f * scale).dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("♫ NOW: $nowPlaying", color = Color(0xFF66FF66), fontFamily = FontFamily.Monospace, fontSize = (10.5f * scale).sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        if (nowPlayingTrack != null) {
                            Box(
                                Modifier.size((24f * scale).dp).background(Color.White).border(1.dp, Color(0xFF333333)).clickable { onPlayTrack(nowPlayingTrack) },
                                contentAlignment = Alignment.Center
                            ) { Text("▶", color = Color.Black, fontSize = (10f * scale).sp) }
                        }
                    }
                } else {
                    Text("Idle / Waiting for playback", color = vis.text.copy(0.78f), fontSize = (10f * scale).sp, modifier = Modifier.padding(top = (5f * scale).dp))
                }
                if (top5.isNotEmpty()) {
                    Text("Top 5 Tracks:", color = vis.text, fontWeight = FontWeight.Bold, fontSize = (10.5f * scale).sp, modifier = Modifier.padding(top = (6f * scale).dp, bottom = (3f * scale).dp))
                    top5.take(5).forEachIndexed { idx, t ->
                        Row(Modifier.fillMaxWidth().padding(vertical = (2f * scale).dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${idx + 1}. ${t.title} (${t.artist})", color = vis.text, fontSize = (10f * scale).sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Box(
                                Modifier.size((22f * scale).dp).background(Color.White.copy(0.9f)).border(1.dp, Color(0xFF555555)).clickable { onPlayTrack(t) },
                                contentAlignment = Alignment.Center
                            ) { Text("▶", color = Color.Black, fontSize = (9f * scale).sp) }
                        }
                        if (idx < top5.take(5).lastIndex) HorizontalDivider(thickness = 0.7.dp, color = vis.border.copy(0.35f))
                    }
                }
            }
        }
    }
}
