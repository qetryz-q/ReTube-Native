package com.retube.nativeapp

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage

@Composable
fun TrackRow(track: Track, liked: Boolean, onClick: () -> Unit, onLike: () -> Unit) {
    val skin = LocalReTubeSkin.current
    val shape = RoundedCornerShape(skin.cornerDp.coerceAtMost(6.dp))
    Row(
        Modifier.fillMaxWidth().background(skin.bgBox).clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            model = track.thumb, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.size(46.dp).clip(shape).border(BorderStroke(1.5.dp, skin.border), shape)
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = skin.textMain)
            Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 11.sp, color = skin.textSub)
        }
        IconButton(onClick = onLike, modifier = Modifier.size(34.dp)) {
            Icon(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, "Like", tint = if (liked) skin.accent else skin.textSub, modifier = Modifier.size(20.dp))
        }
    }
    HorizontalDivider(thickness = 1.dp, color = skin.border.copy(alpha = 0.25f))
}

@Composable
fun MiniPlayer(track: Track, isPlaying: Boolean, isBuffering: Boolean, onToggle: () -> Unit, onNext: () -> Unit, onOpen: () -> Unit) {
    val skin = LocalReTubeSkin.current
    val shape = RoundedCornerShape(skin.cornerDp.coerceAtMost(6.dp))
    Row(
        Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(skin.bgBox, skin.bgAlt)))
            .border(BorderStroke(1.5.dp, skin.border)).clickable(onClick = onOpen)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(model = track.thumb, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(42.dp).clip(shape).border(1.dp, skin.border, shape))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = skin.textMain)
            Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 11.sp, color = skin.textSub)
        }
        if (isBuffering) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = skin.accent)
        else RetroButton(if (isPlaying) "⏸" else "▶", onToggle, primary = true, compact = true)
        Spacer(Modifier.width(6.dp))
        RetroButton("⏭", onNext, compact = true)
    }
}

@Composable
fun FullPlayerDialog(vm: MusicViewModel, onDismiss: () -> Unit) {
    val skin = LocalReTubeSkin.current
    val track by vm.currentTrack.collectAsState()
    val liked by vm.likedTracks.collectAsState()
    val queue by vm.queue.collectAsState()
    val isPlaying by vm.isPlaying.collectAsState()
    val isBuffering by vm.isBuffering.collectAsState()
    val pos by vm.positionMs.collectAsState()
    val dur by vm.durationMs.collectAsState()
    var showQueue by remember { mutableStateOf(false) }
    val tr = track ?: return

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(skin.bgPage).statusBarsPadding().navigationBarsPadding()) {
            // Retro Window Titlebar
            Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(skin.bannerColors))) {
                if (skin.gloss) Box(Modifier.fillMaxWidth().height(20.dp).background(Brush.verticalGradient(listOf(Color.White.copy(0.35f), Color.Transparent))))
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (showQueue) "Up Next Queue (${queue.size})" else "Now Playing — ReTube", color = skin.winBarText, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    RetroButton(if (showQueue) "Player" else "Queue (${queue.size})", { showQueue = !showQueue }, compact = true)
                    Spacer(Modifier.width(6.dp))
                    RetroButton("✕", onDismiss, compact = true)
                }
            }
            HorizontalDivider(thickness = 2.dp, color = skin.border)

            if (!showQueue) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    val coverShape = RoundedCornerShape(skin.cornerDp)
                    Box(
                        Modifier.size(270.dp).clip(coverShape).background(skin.bgBox)
                            .border(BorderStroke(3.dp, skin.border), coverShape).padding(4.dp)
                    ) {
                        AsyncImage(model = tr.thumb, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().clip(coverShape))
                    }
                    Spacer(Modifier.height(18.dp))
                    RetroWindowBox("Track Info") {
                        Column(Modifier.fillMaxWidth().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(tr.title, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, color = skin.textMain, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(4.dp))
                            Text(tr.artist, fontSize = 13.sp, color = skin.textSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(12.dp))
                            val safeDur = dur.coerceAtLeast(1L)
                            Slider(
                                value = (pos.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f),
                                onValueChange = { vm.seekTo((it * safeDur).toLong()) },
                                colors = SliderDefaults.colors(thumbColor = skin.accent, activeTrackColor = skin.accent, inactiveTrackColor = skin.bgAlt)
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(fmtMs(pos), fontSize = 11.sp, color = skin.textSub, fontWeight = FontWeight.Bold)
                                Text(fmtMs(dur), fontSize = 11.sp, color = skin.textSub, fontWeight = FontWeight.Bold)
                            }
                            Spacer(Modifier.height(14.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                                val isLiked = liked.any { it.id == tr.id }
                                RetroButton(if (isLiked) "♥" else "♡", { vm.toggleLike(tr) }, primary = isLiked)
                                RetroButton("⏮", { vm.playPrev() })
                                if (isBuffering) CircularProgressIndicator(Modifier.size(34.dp), color = skin.accent)
                                else RetroButton(if (isPlaying) "  ⏸ Pause  " else "  ▶ Play  ", { vm.togglePlay() }, primary = true)
                                RetroButton("⏭", { vm.playNext() })
                                RetroButton("☰", { showQueue = true })
                            }
                        }
                    }
                }
            } else {
                LazyColumn(Modifier.fillMaxSize().padding(10.dp)) {
                    items(queue, key = { it.id }) { qItem ->
                        TrackRow(qItem, liked.any { it.id == qItem.id }, { vm.playTrack(qItem) }, { vm.toggleLike(qItem) })
                    }
                }
            }
        }
    }
}

private fun fmtMs(ms: Long): String { val s = (ms / 1000).coerceAtLeast(0); return "%d:%02d".format(s / 60, s % 60) }
