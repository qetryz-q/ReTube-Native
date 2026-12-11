package com.retube.nativeapp

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

@Composable
fun ProfileDecorScreen(vm: MusicViewModel, onOpenLogin: () -> Unit) {
    val ctx = LocalContext.current
    val skin = LocalReTubeSkin.current
    val token by vm.cloudToken.collectAsState()
    val profile by vm.profile.collectAsState()
    val cloudMsg by vm.cloudMsg.collectAsState()

    if (token.isBlank() || profile == null) {
        Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.Center) {
            RetroWindowBox("My Profile & Decor") {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Connect Google to load & edit your ReTube Profile Banner, Stickers & #Tag.", color = skin.textMain, fontSize = 13.sp)
                    cloudMsg?.let { Text(it, color = skin.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    if (InnerTube.authCookie.isNotBlank()) RetroButton("Sync My Account Now", { vm.syncGoogleToCloud() }, Modifier.fillMaxWidth(), primary = true)
                    RetroButton("Connect Google Account", onOpenLogin, Modifier.fillMaxWidth(), primary = InnerTube.authCookie.isBlank())
                }
            }
        }
        return
    }

    val prof = profile!!
    var editBanner by remember { mutableStateOf(false) }
    var name by remember(prof.uid, prof.customName) { mutableStateOf(prof.customName.ifBlank { prof.name }) }
    var tag by remember(prof.uid, prof.tag) { mutableStateOf(prof.tag) }
    var avatarUrl by remember(prof.uid, prof.avatarUrl) { mutableStateOf(prof.avatarUrl) }
    var status by remember(prof.uid, prof.status) { mutableStateOf(prof.status) }
    var bio by remember(prof.uid, prof.bio) { mutableStateOf(prof.bio) }
    var mood by remember(prof.uid, prof.mood) { mutableStateOf(prof.mood) }
    var banner by remember(prof.uid, prof.banner) { mutableStateOf(prof.banner) }
    var frame by remember(prof.uid, prof.frame) { mutableStateOf(prof.frame) }
    var stickers by remember(prof.uid, prof.stickers) { mutableStateOf(prof.stickers) }
    var selId by remember { mutableStateOf<String?>(null) }
    var customUrl by remember { mutableStateOf("") }

    val assetStickers = remember {
        val list = mutableListOf<String>()
        runCatching { ctx.assets.list("stickers")?.sorted()?.forEach { list.add("/assets/stickers/$it") } }
        runCatching { ctx.assets.list("roblox")?.sorted()?.forEach { list.add("/assets/roblox/$it") } }
        list
    }

    fun saveAll() = vm.saveProfileEdits(name, tag, status, bio, mood, banner, frame, stickers, avatarUrl.trim().ifBlank { null })

    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text("My Profile & Decor", fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = skin.textMain)
            HorizontalDivider(Modifier.padding(top = 4.dp), thickness = 1.5.dp, color = skin.border)
        }
        cloudMsg?.let { item { Text(it, color = skin.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold) } }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Profile Card Preview (Exact view for friends):", color = skin.textSub, fontSize = 11.sp, modifier = Modifier.weight(1f))
                RetroButton(if (editBanner) "[Done Editing]" else "[Edit Banner]", { editBanner = !editBanner }, primary = editBanner, compact = true)
            }
            Spacer(Modifier.height(6.dp))
            ProfileBannerCard(
                name = name.ifBlank { prof.name }, tag = tag, uid = prof.uid, avatarUrl = avatarUrl,
                status = status, bio = bio, mood = mood, banner = banner, frame = frame,
                stickers = stickers, playsCount = prof.playsCount, fixedHeight = true,
                editMode = editBanner, selectedStickerId = selId,
                onSelectSticker = { selId = it },
                onMoveSticker = { id, dx, dy ->
                    stickers = stickers.map { if (it.id == id) it.copy(x = (it.x + dx).coerceIn(0f, 100f), y = (it.y + dy).coerceIn(0f, 100f)) else it }
                }
            )
        }
        if (editBanner) {
            item {
                RetroWindowBox("Banner Sticker Studio") {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Drag stickers directly on your banner above.", color = skin.textSub, fontSize = 11.sp)
                        selId?.let { id ->
                            if (stickers.any { it.id == id }) {
                                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    RetroButton("Size -", { stickers = stickers.map { if (it.id == id) it.copy(size = (it.size - 8f).coerceAtLeast(18f)) else it } }, compact = true)
                                    RetroButton("Size +", { stickers = stickers.map { if (it.id == id) it.copy(size = (it.size + 8f).coerceAtMost(220f)) else it } }, compact = true)
                                    RetroButton("Rot -", { stickers = stickers.map { if (it.id == id) it.copy(rot = it.rot - 15f) else it } }, compact = true)
                                    RetroButton("Rot +", { stickers = stickers.map { if (it.id == id) it.copy(rot = it.rot + 15f) else it } }, compact = true)
                                    RetroButton("Z+", { stickers = stickers.map { if (it.id == id) it.copy(z = it.z + 1) else it } }, compact = true)
                                    RetroButton("Del", { stickers = stickers.filterNot { it.id == id }; selId = null }, compact = true)
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            RetroInput(customUrl, { customUrl = it }, "Direct PNG/GIF URL...", Modifier.weight(1f))
                            RetroButton("+ Add URL", {
                                val u = customUrl.trim()
                                if (u.startsWith("http")) {
                                    val nid = "stk_${System.currentTimeMillis() % 99999}"
                                    stickers = stickers + BannerSticker(nid, u, 65f, 45f, 54f, 0f, (stickers.maxOfOrNull { it.z } ?: 0) + 1)
                                    selId = nid; customUrl = ""
                                }
                            }, compact = true)
                        }
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).background(skin.bgAlt).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            assetStickers.forEach { path ->
                                Box(
                                    Modifier.size(38.dp).background(Color.White).border(1.dp, skin.border).clickable {
                                        val nid = "stk_${System.currentTimeMillis() % 99999}"
                                        stickers = stickers + BannerSticker(nid, path, 68f, 45f, 54f, 0f, (stickers.maxOfOrNull { it.z } ?: 0) + 1)
                                        selId = nid
                                    }.padding(3.dp), contentAlignment = Alignment.Center
                                ) { AsyncImage(model = resolveAssetUrl(path), contentDescription = null, modifier = Modifier.fillMaxSize()) }
                            }
                        }
                        RetroButton("Save Stickers to Cloud", { saveAll(); editBanner = false }, Modifier.fillMaxWidth(), primary = true)
                    }
                }
            }
        }
        item {
            RetroWindowBox("Nickname & Unique #Tag") {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Display Name (overrides Google name):", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = skin.textMain)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        RetroInput(name, { name = it }, "Nickname", Modifier.weight(1f))
                        RetroButton("Save Name", { saveAll() }, primary = true)
                    }
                    Text("Unique Friend #Tag:", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = skin.textMain)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("#", fontWeight = FontWeight.ExtraBold, color = skin.textMain)
                        RetroInput(tag, { tag = it }, "tag", Modifier.weight(1f))
                        RetroButton("Claim #Tag", { saveAll() }, primary = true)
                    }
                    Text("Active tag: ${if (tag.isNotBlank()) "#$tag" else "RTM:${prof.uid}"}", fontSize = 11.sp, color = skin.textSub)
                }
            }
        }
        item {
            RetroWindowBox("ReTube Avatar (Image / GIF URL)") {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Paste a direct PNG/JPG/WEBP/GIF URL (ReTube only):", fontSize = 11.sp, color = skin.textSub)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        RetroInput(avatarUrl, { avatarUrl = it }, "https://...", Modifier.weight(1f))
                        RetroButton("Save", { saveAll() }, primary = true)
                    }
                }
            }
        }
        item {
            RetroWindowBox("Banner Style, Frame, Mood & Bio") {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Banner Style:", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = skin.textMain)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        BANNER_STYLES.forEach { (id, lbl) -> RetroButton(lbl, { banner = id }, primary = banner == id, compact = true) }
                    }
                    Text("Avatar Frame:", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = skin.textMain)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        FRAME_STYLES.forEach { (id, lbl) -> RetroButton(lbl, { frame = id }, primary = frame == id, compact = true) }
                    }
                    Text("Mood:", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = skin.textMain)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        MOOD_LIST.forEach { (m, _) -> RetroButton(m, { mood = m }, primary = mood.equals(m, true), compact = true) }
                    }
                    RetroInput(status, { status = it }, "Short italic status...")
                    RetroInput(bio, { bio = it }, "Bio box text...", singleLine = false)
                    RetroButton("Save All Profile & Decor", { saveAll() }, Modifier.fillMaxWidth(), primary = true)
                }
            }
        }
    }
}
