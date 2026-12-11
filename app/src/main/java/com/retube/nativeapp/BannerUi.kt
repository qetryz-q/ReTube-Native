package com.retube.nativeapp

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
    "Ecstatic" to "ecstatic.png", "Relaxed" to "relaxed.png", "Amazed" to "amazed.png", "Bemused" to "bemused.png"
)

fun resolveAssetUrl(raw: String): String = when {
    raw.startsWith("/assets/") -> "file:///android_asset/${raw.removePrefix("/assets/")}"
    raw.startsWith("assets/") -> "file:///android_asset/${raw.removePrefix("assets/")}"
    else -> raw
}

private data class BannerVisual(
    val bg: List<Color>, val border: Color, val text: Color, val accent: Color,
    val bioBg: Color, val bioBorder: Color, val cornerDp: Float = 4f,
    val isRoblox: Boolean = false, val isMetroLeft: Boolean = false, val gloss: Boolean = false
)

private fun bannerVisualFor(id: String): BannerVisual = when (id) {
    "aero" -> BannerVisual(listOf(Color(0xFFD9F7FF), Color(0xFF8CE0FF), Color(0xFFB8F2E6), Color(0xFFE6FFFA)), Color(0xFF0099CC), Color(0xFF002B44), Color(0xFF004477), Color.White.copy(0.75f), Color(0xFF0099CC), 8f, gloss = true)
    "metro" -> BannerVisual(listOf(Color(0xFFE8F8E8), Color(0xFFD0F0FD), Color(0xFFFFF5D6)), Color(0xFF00A4EF), Color(0xFF111111), Color(0xFF006699), Color.White.copy(0.75f), Color(0xFF00A4EF), 4f, isMetroLeft = true)
    "fmetro" -> BannerVisual(listOf(Color(0xFF071006), Color(0xFF16360C), Color(0xFF050805)), Color(0xFF8CE600), Color(0xFFF4FFEB), Color(0xFFA6FF1F), Color(0xCC050A05), Color(0xFF8CE600), 5f)
    "emo" -> BannerVisual(listOf(Color(0xFF1A1118), Color(0xFF2B1224)), Color(0xFFFF007F), Color(0xFFFCE4EC), Color(0xFFFF66B2), Color(0x99000000), Color(0xFFFF007F), 3f)
    "squiddle" -> BannerVisual(listOf(Color(0xFFEDD5F5), Color(0xFFDDB8E8), Color(0xFFCCE4FF)), Color(0xFFB9D7FF), Color(0xFF1A0028), Color(0xFF00838F), Color.White.copy(0.75f), Color(0xFFB9D7FF), 4f)
    "roblox" -> BannerVisual(listOf(Color(0xFF8FC8F2), Color(0xFFCFE9FC)), Color(0xFF003399), Color(0xFF111111), Color(0xFF003399), Color.White.copy(0.88f), Color(0xFF003399), 2f, isRoblox = true)
    "myou" -> BannerVisual(listOf(Color(0xFF3F2431), Color(0xFF1F0F17)), Color(0xFFF7B5CE), Color(0xFFFCEEF3), Color(0xFFF7B5CE), Color.White.copy(0.12f), Color.Transparent, 20f)
    else -> BannerVisual(listOf(Color(0xFFF2F6FA), Color(0xFFE3ECF6)), Color(0xFF6E99C9), Color(0xFF000000), Color(0xFF003399), Color.White.copy(0.8f), Color(0xFF6E99C9), 3f)
}

private fun frameBorderColor(frame: String): Pair<Color, Float> = when (frame) {
    "aero" -> Color(0xFF00B4D8) to 10f
    "fmetro" -> Color(0xFF8CE600) to 4f
    "metro" -> Color(0xFF00A4EF) to 4f
    "emo" -> Color(0xFFFF007F) to 3f
    "squiddle" -> Color(0xFFB9D7FF) to 6f
    "msn" -> Color(0xFF38B000) to 8f
    "myou" -> Color(0xFFF7B5CE) to 18f
    "roblox" -> Color(0xFFFFD000) to 2f
    else -> Color(0xFF6E99C9) to 3f
}

@Composable
fun ProfileBannerCard(
    name: String, tag: String, uid: String, avatarUrl: String, status: String, bio: String,
    mood: String, banner: String, frame: String, stickers: List<BannerSticker>,
    nowPlaying: String = "", editMode: Boolean = false, selectedStickerId: String? = null,
    onSelectSticker: (String) -> Unit = {}, onMoveSticker: (String, Float, Float) -> Unit = { _, _, _ -> }
) {
    val vis = remember(banner) { bannerVisualFor(banner) }
    val (fColor, fCorner) = remember(frame) { frameBorderColor(frame) }
    val moodFile = remember(mood) { MOOD_LIST.firstOrNull { it.first.equals(mood, true) }?.second }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stageW = maxWidth.coerceAtMost(480.dp)
        val scale = (stageW.value / 480f).coerceIn(0.45f, 1f)
        val density = LocalDensity.current
        var stagePx by remember { mutableStateOf(IntSize.Zero) }
        val shape = RoundedCornerShape((vis.cornerDp * scale).dp)

        Box(
            Modifier.width(stageW).clip(shape)
                .background(Brush.verticalGradient(vis.bg))
                .border(BorderStroke((2f * scale).dp, vis.border), shape)
                .onGloballyPositioned { stagePx = it.size }
        ) {
            if (vis.isRoblox) {
                Box(Modifier.matchParentSize()) {
                    Box(Modifier.fillMaxWidth().fillMaxHeight(0.45f).align(Alignment.BottomCenter).background(Brush.verticalGradient(listOf(Color(0xFF389E4D), Color(0xFF277838)))))
                }
            }
            if (vis.isMetroLeft) Box(Modifier.width((6f * scale).dp).matchParentSize().align(Alignment.CenterStart).background(Color(0xFF76B900)))
            if (vis.gloss) Box(Modifier.fillMaxWidth().height((28f * scale).dp).background(Brush.verticalGradient(listOf(Color.White.copy(0.45f), Color.Transparent))))

            // Stickers layer (exact 480px logical stage coordinates)
            if (stagePx.width > 0 && stagePx.height > 0) {
                stickers.sortedBy { it.z }.forEach { st ->
                    val sizeDp = (st.size * scale).dp
                    val sizePx = with(density) { sizeDp.toPx() }
                    val cx = (st.x / 100f) * stagePx.width
                    val cy = (st.y / 100f) * stagePx.height
                    val sel = editMode && st.id == selectedStickerId
                    val dragMod = if (editMode) {
                        Modifier.pointerInput(st.id, stagePx) {
                            detectTapGestures { onSelectSticker(st.id) }
                        }.pointerInput(st.id, stagePx) {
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

            // Foreground profile info scaled identically to 480px stage
            Column(Modifier.fillMaxWidth().padding((10f * scale).dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val avShape = RoundedCornerShape((fCorner * scale).dp)
                    Box(
                        Modifier.size((66f * scale).dp).clip(avShape).background(Color.Black.copy(0.12f))
                            .border(BorderStroke((3f * scale).dp, fColor), avShape)
                    ) {
                        if (avatarUrl.isNotBlank()) AsyncImage(model = resolveAssetUrl(avatarUrl), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    }
                    Spacer(Modifier.width((10f * scale).dp))
                    Column(Modifier.weight(1f)) {
                        Text(name, color = vis.accent, fontWeight = FontWeight.ExtraBold, fontSize = (16f * scale).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (tag.isNotBlank()) "#$tag  •  RTM:$uid" else "RTM:$uid", color = vis.text.copy(0.85f), fontSize = (11f * scale).sp, maxLines = 1)
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = (3f * scale).dp)) {
                            if (moodFile != null) {
                                AsyncImage(model = "file:///android_asset/squiddle/$moodFile", contentDescription = null, modifier = Modifier.size((15f * scale).dp))
                                Spacer(Modifier.width((4f * scale).dp))
                            }
                            if (mood.isNotBlank()) Text("Mood: $mood", color = vis.text, fontSize = (11f * scale).sp, fontWeight = FontWeight.Bold)
                        }
                        if (status.isNotBlank()) Text(status, color = vis.text, fontSize = (11.5f * scale).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (bio.isNotBlank()) {
                    Box(
                        Modifier.fillMaxWidth().padding(top = (8f * scale).dp)
                            .clip(RoundedCornerShape((4f * scale).dp)).background(vis.bioBg)
                            .border(BorderStroke(1.dp, vis.bioBorder), RoundedCornerShape((4f * scale).dp))
                            .padding((6f * scale).dp)
                    ) { Text(bio, color = vis.text, fontSize = (11.5f * scale).sp, lineHeight = (14f * scale).sp) }
                }
                if (nowPlaying.isNotBlank()) {
                    Text("♫ $nowPlaying", color = vis.accent, fontWeight = FontWeight.Bold, fontSize = (11f * scale).sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = (5f * scale).dp))
                }
            }
        }
    }
}

@Composable
fun BannerEditorPanel(
    profile: CloudProfile,
    onSave: (String, String, String, String, String, String, String, List<BannerSticker>) -> Unit
) {
    val ctx = LocalContext.current
    val skin = LocalReTubeSkin.current
    var name by remember(profile.uid) { mutableStateOf(profile.customName) }
    var tag by remember(profile.uid) { mutableStateOf(profile.tag) }
    var status by remember(profile.uid) { mutableStateOf(profile.status) }
    var bio by remember(profile.uid) { mutableStateOf(profile.bio) }
    var mood by remember(profile.uid) { mutableStateOf(profile.mood) }
    var banner by remember(profile.uid) { mutableStateOf(profile.banner) }
    var frame by remember(profile.uid) { mutableStateOf(profile.frame) }
    var stickers by remember(profile.uid, profile.stickers) { mutableStateOf(profile.stickers) }
    var selId by remember { mutableStateOf<String?>(null) }
    var customUrl by remember { mutableStateOf("") }
    var showPalette by remember { mutableStateOf(false) }

    val assetStickers = remember {
        val list = mutableListOf<String>()
        runCatching { ctx.assets.list("stickers")?.sorted()?.forEach { list.add("/assets/stickers/$it") } }
        runCatching { ctx.assets.list("roblox")?.sorted()?.forEach { list.add("/assets/roblox/$it") } }
        list
    }

    RetroWindowBox("Banner & Profile Customizer") {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Drag stickers directly on your banner:", color = skin.textSub, fontSize = 11.sp)
            ProfileBannerCard(
                name = name.ifBlank { profile.name }, tag = tag, uid = profile.uid, avatarUrl = profile.avatarUrl,
                status = status, bio = bio, mood = mood, banner = banner, frame = frame, stickers = stickers,
                editMode = true, selectedStickerId = selId,
                onSelectSticker = { selId = it },
                onMoveSticker = { id, dx, dy ->
                    stickers = stickers.map { if (it.id == id) it.copy(x = (it.x + dx).coerceIn(0f, 100f), y = (it.y + dy).coerceIn(0f, 100f)) else it }
                }
            )
            selId?.let { id ->
                val cur = stickers.firstOrNull { it.id == id }
                if (cur != null) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        RetroButton("Size -", { stickers = stickers.map { if (it.id == id) it.copy(size = (it.size - 8f).coerceAtLeast(18f)) else it } }, compact = true)
                        RetroButton("Size +", { stickers = stickers.map { if (it.id == id) it.copy(size = (it.size + 8f).coerceAtMost(180f)) else it } }, compact = true)
                        RetroButton("Rot -", { stickers = stickers.map { if (it.id == id) it.copy(rot = it.rot - 15f) else it } }, compact = true)
                        RetroButton("Rot +", { stickers = stickers.map { if (it.id == id) it.copy(rot = it.rot + 15f) else it } }, compact = true)
                        RetroButton("Z+", { stickers = stickers.map { if (it.id == id) it.copy(z = it.z + 1) else it } }, compact = true)
                        RetroButton("Del", { stickers = stickers.filterNot { it.id == id }; selId = null }, compact = true)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                RetroButton(if (showPalette) "Hide Stickers" else "+ Sticker Palette (${assetStickers.size})", { showPalette = !showPalette }, compact = true)
                RetroInput(customUrl, { customUrl = it }, "PNG/GIF URL...", Modifier.weight(1f))
                RetroButton("+ URL", {
                    val u = customUrl.trim()
                    if (u.startsWith("http")) {
                        val nid = "stk_${System.currentTimeMillis() % 99999}"
                        stickers = stickers + BannerSticker(nid, u, 65f, 45f, 54f, 0f, (stickers.maxOfOrNull { it.z } ?: 0) + 1)
                        selId = nid; customUrl = ""
                    }
                }, compact = true)
            }
            if (showPalette) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).background(skin.bgAlt).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    assetStickers.forEach { path ->
                        Box(
                            Modifier.size(40.dp).background(Color.White).border(1.dp, skin.border).clickable {
                                val nid = "stk_${System.currentTimeMillis() % 99999}"
                                stickers = stickers + BannerSticker(nid, path, 68f, 45f, 54f, 0f, (stickers.maxOfOrNull { it.z } ?: 0) + 1)
                                selId = nid
                            }.padding(3.dp), contentAlignment = Alignment.Center
                        ) { AsyncImage(model = resolveAssetUrl(path), contentDescription = null, modifier = Modifier.fillMaxSize()) }
                    }
                }
            }
            Text("Banner Style:", color = skin.textMain, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                BANNER_STYLES.forEach { (id, lbl) -> RetroButton(lbl, { banner = id }, primary = banner == id, compact = true) }
            }
            Text("Avatar Frame:", color = skin.textMain, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                FRAME_STYLES.forEach { (id, lbl) -> RetroButton(lbl, { frame = id }, primary = frame == id, compact = true) }
            }
            Text("Mood:", color = skin.textMain, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                MOOD_LIST.forEach { (m, _) -> RetroButton(m, { mood = m }, primary = mood.equals(m, true), compact = true) }
            }
            RetroInput(name, { name = it }, "Display Nickname")
            RetroInput(tag, { tag = it }, "#Tag (without #)")
            RetroInput(status, { status = it }, "Short Status")
            RetroInput(bio, { bio = it }, "About / Bio", singleLine = false)
            RetroButton("Save & Sync Banner to Cloud", { onSave(name, tag, status, bio, mood, banner, frame, stickers) }, Modifier.fillMaxWidth(), primary = true)
        }
    }
}
