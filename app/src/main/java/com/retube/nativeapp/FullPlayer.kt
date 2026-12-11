package com.retube.nativeapp

import android.content.Context
import android.media.AudioManager
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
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
    val shape = RoundedCornerShape(skin.cornerDp.coerceAtMost(5.dp))
    Row(
        Modifier.fillMaxWidth().background(skin.bgBox).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(model = track.thumb, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(46.dp).clip(shape).border(1.5.dp, skin.border, shape))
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
    val pill = RoundedCornerShape(10.dp)
    Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(pill).background(Brush.verticalGradient(skin.bannerColors))
                .border(BorderStroke(2.dp, skin.border), pill).clickable(onClick = onOpen)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            AsyncImage(model = track.thumb, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(42.dp).clip(RoundedCornerShape(4.dp)).border(1.5.dp, Color.White.copy(0.8f), RoundedCornerShape(4.dp)))
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(4.dp)).background(Color(0xFF0E1E42))
                    .border(1.5.dp, Color(0xFF5A84C8), RoundedCornerShape(4.dp)).padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(track.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.artist, color = Color(0xFF9AC2FF), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(
                Modifier.size(36.dp).clip(CircleShape)
                    .background(Brush.verticalGradient(listOf(Color(0xFF7BE85B), Color(0xFF28961D), Color(0xFF1A6E12))))
                    .border(2.dp, Color.White, CircleShape).clickable(onClick = onToggle),
                contentAlignment = Alignment.Center
            ) {
                if (isBuffering) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                else Text(if (isPlaying) "⏸" else "▶", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
            }
            RetroButton(">|", onNext, compact = true)
            RetroButton("▲", onOpen, compact = true)
        }
    }
}

@Composable
fun FullPlayerDialog(vm: MusicViewModel, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val skin = LocalReTubeSkin.current
    val track by vm.currentTrack.collectAsState()
    val liked by vm.likedTracks.collectAsState()
    val queue by vm.queue.collectAsState()
    val isPlaying by vm.isPlaying.collectAsState()
    val isBuffering by vm.isBuffering.collectAsState()
    val pos by vm.positionMs.collectAsState()
    val dur by vm.durationMs.collectAsState()
    var ptab by remember { mutableIntStateOf(0) } // 0=Cover, 1=Lyrics, 2=Queue
    val tr = track ?: return

    val audioMgr = remember { ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val maxVol = remember { audioMgr.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    var vol by remember { mutableFloatStateOf(audioMgr.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVol) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color(0xCC0F1E37)).statusBarsPadding().navigationBarsPadding().padding(8.dp)) {
            Column(
                Modifier.fillMaxSize().clip(RoundedCornerShape(skin.cornerDp.coerceAtMost(8.dp)))
                    .background(skin.bgPage).border(BorderStroke(3.dp, skin.border), RoundedCornerShape(skin.cornerDp.coerceAtMost(8.dp)))
            ) {
                // Retro Window Titlebar (♫ ReTube — Now Playing | ▼ Min | X)
                Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(skin.bannerColors))) {
                    if (skin.gloss) Box(Modifier.fillMaxWidth().height(18.dp).background(Brush.verticalGradient(listOf(Color.White.copy(0.35f), Color.Transparent))))
                    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("♫ ReTube — Now Playing", color = skin.winBarText, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        RetroButton("▼ Min", onDismiss, compact = true)
                        Spacer(Modifier.width(5.dp))
                        Box(
                            Modifier.clip(RoundedCornerShape(3.dp)).background(Color(0xFFE04343)).border(1.5.dp, Color.White, RoundedCornerShape(3.dp))
                                .clickable(onClick = onDismiss).padding(horizontal = 8.dp, vertical = 4.dp)
                        ) { Text("X", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 11.sp) }
                    }
                }
                HorizontalDivider(thickness = 2.dp, color = skin.border)

                // Tabs: [Cover Art] [Lyrics] [Queue]
                Row(Modifier.fillMaxWidth().padding(top = 10.dp, start = 12.dp, end = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
                    RetroButton("[Cover Art]", { ptab = 0 }, primary = ptab == 0, compact = true)
                    RetroButton("[Lyrics]", { ptab = 1 }, primary = ptab == 1, compact = true)
                    RetroButton("[Queue (${queue.size})]", { ptab = 2 }, primary = ptab == 2, compact = true)
                }

                if (ptab == 2) {
                    LazyColumn(Modifier.weight(1f).padding(10.dp)) {
                        items(queue, key = { it.id }) { q -> TrackRow(q, liked.any { it.id == q.id }, { vm.playTrack(q) }, { vm.toggleLike(q) }) }
                    }
                } else {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (ptab == 0) {
                            Box(
                                Modifier.size(235.dp).background(skin.bgBox).border(BorderStroke(2.5.dp, skin.border)).padding(3.dp)
                            ) { AsyncImage(model = tr.thumb, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                        } else {
                            Box(Modifier.fillMaxWidth().height(235.dp).background(skin.bgBox).border(2.dp, skin.border).padding(12.dp), contentAlignment = Alignment.Center) {
                                Text("Lyrics coming soon for: ${tr.title} — ${tr.artist}", color = skin.textSub, fontSize = 12.sp)
                            }
                        }
                        Spacer(Modifier.height(14.dp))

                        // Dark LCD Display
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(5.dp))
                                .background(if (skin.id == "winamp") Color(0xFF0F1F0F) else Color(0xFF0E1E42))
                                .border(2.dp, if (skin.id == "winamp") Color(0xFF5C7A5C) else Color(0xFF4A73B8), RoundedCornerShape(5.dp))
                                .padding(horizontal = 12.dp, vertical = 9.dp)
                        ) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    if (isBuffering) "BUFFERING..." else if (isPlaying) "PLAYING" else "PAUSED",
                                    color = if (skin.id == "winamp") Color(0xFF88CC88) else Color(0xFF88B8FF),
                                    fontFamily = FontFamily.Monospace, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    repeat(10) { i ->
                                        val h = if (isPlaying) (4 + ((pos / 120L + i * 3L) % 8L).toInt()).dp else 3.dp
                                        Box(Modifier.width(4.dp).height(h).background(if (skin.id == "winamp") Color(0xFF66FF66) else Color(0xFF66D9FF)))
                                    }
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(tr.title, color = if (skin.id == "winamp") Color(0xFF66FF66) else Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(tr.artist, color = if (skin.id == "winamp") Color(0xFFAADDAA) else Color(0xFFA4C4F4), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }

                        Spacer(Modifier.height(10.dp))

                        // Custom Retro Seekbar (XP green fill)
                        val safeDur = dur.coerceAtLeast(1L)
                        val frac = (pos.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f)
                        var barW by remember { mutableIntStateOf(1) }
                        Box(
                            Modifier.fillMaxWidth().height(16.dp).clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFFDCE2EC)).border(1.5.dp, Color(0xFF6E8BB8), RoundedCornerShape(8.dp))
                                .onSizeChanged { barW = it.width.coerceAtLeast(1) }
                                .pointerInput(safeDur) { detectTapGestures { o -> vm.seekTo(((o.x / barW).coerceIn(0f, 1f) * safeDur).toLong()) } }
                                .pointerInput(safeDur) { detectHorizontalDragGestures { ch, _ -> ch.consume(); vm.seekTo(((ch.position.x / barW).coerceIn(0f, 1f) * safeDur).toLong()) } }
                        ) {
                            Box(Modifier.fillMaxHeight().fillMaxWidth(frac).background(Brush.verticalGradient(listOf(Color(0xFF8EF068), Color(0xFF39B524), Color(0xFF238A14)))))
                        }
                        Row(Modifier.fillMaxWidth().padding(top = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(fmtMs(pos), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = skin.accent)
                            Text(fmtMs(dur), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = skin.accent)
                        }

                        Spacer(Modifier.height(12.dp))

                        // Main Transport Row (green glossy PLAY button)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                            RetroButton("|<", { vm.playPrev() })
                            Box(
                                Modifier.clip(RoundedCornerShape(6.dp))
                                    .background(Brush.verticalGradient(listOf(Color(0xFF7BE85B), Color(0xFF2FA320), Color(0xFF1D7A12))))
                                    .border(2.dp, Color(0xFFB5A628), RoundedCornerShape(6.dp))
                                    .clickable { vm.togglePlay() }.padding(horizontal = 18.dp, vertical = 8.dp)
                            ) {
                                Text(if (isPlaying) "⏸ PAUSE" else "▶ PLAY", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
                            }
                            RetroButton(">|", { vm.playNext() })
                        }

                        Spacer(Modifier.height(12.dp))
                        HorizontalDivider(thickness = 1.dp, color = skin.border.copy(0.35f))
                        Spacer(Modifier.height(10.dp))

                        // Action Buttons Row
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
                            val isLiked = liked.any { it.id == tr.id }
                            RetroButton(if (isLiked) "♥ Liked" else "♡ Like", { vm.toggleLike(tr) }, primary = isLiked, compact = true)
                            RetroButton("◎ Radio", { vm.startMyWave() }, compact = true)
                            RetroButton("☰ Queue", { ptab = 2 }, compact = true)
                        }

                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("VOL:", fontWeight = FontWeight.Bold, fontSize = 11.sp, color = skin.accent)
                            Spacer(Modifier.width(8.dp))
                            Slider(
                                value = vol,
                                onValueChange = { v -> vol = v; audioMgr.setStreamVolume(AudioManager.STREAM_MUSIC, (v * maxVol).toInt(), 0) },
                                modifier = Modifier.weight(1f),
                                colors = SliderDefaults.colors(thumbColor = skin.accent, activeTrackColor = skin.accent)
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun fmtMs(ms: Long): String { val s = (ms / 1000).coerceAtLeast(0); return "%02d:%02d".format(s / 60, s % 60) }
