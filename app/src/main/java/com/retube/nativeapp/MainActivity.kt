package com.retube.nativeapp

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { ReTubeRoot() }
    }
}

@Composable
fun ReTubeTheme(mode: String, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val scheme = when (mode) {
        "matrix" -> darkColorScheme(primary = Color(0xFF00FF66), secondary = Color(0xFF00CC55), background = Color(0xFF0A0F0A), surface = Color(0xFF121A12))
        "classic2007" -> darkColorScheme(primary = Color(0xFF4DA3FF), secondary = Color(0xFF88C0FF), background = Color(0xFF101824), surface = Color(0xFF162233))
        else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) dynamicDarkColorScheme(ctx)
        else darkColorScheme(primary = Color(0xFFFF4E45), background = Color(0xFF0F0F12), surface = Color(0xFF18181D))
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReTubeRoot(vm: MusicViewModel = viewModel()) {
    val themeMode by vm.themeMode.collectAsState()
    val currentTrack by vm.currentTrack.collectAsState()
    val isPlaying by vm.isPlaying.collectAsState()
    val isBuffering by vm.isBuffering.collectAsState()
    var tab by remember { mutableIntStateOf(0) }
    var showFull by remember { mutableStateOf(false) }

    ReTubeTheme(themeMode) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("ReTube", fontWeight = FontWeight.Bold) },
                    actions = { IconButton(onClick = { vm.refreshHome() }) { Icon(Icons.Rounded.Refresh, "Refresh") } }
                )
            },
            bottomBar = {
                Column {
                    currentTrack?.let { tr ->
                        MiniPlayer(tr, isPlaying, isBuffering, { vm.togglePlay() }, { vm.playNext() }, { showFull = true })
                    }
                    NavigationBar {
                        listOf(
                            Triple("Home", Icons.Rounded.Home, 0),
                            Triple("Search", Icons.Rounded.Search, 1),
                            Triple("Library", Icons.Rounded.LibraryMusic, 2),
                            Triple("Settings", Icons.Rounded.Settings, 3)
                        ).forEach { (label, icon, idx) ->
                            NavigationBarItem(selected = tab == idx, onClick = { tab = idx }, icon = { Icon(icon, label) }, label = { Text(label) })
                        }
                    }
                }
            }
        ) { pad ->
            Box(Modifier.fillMaxSize().padding(pad)) {
                when (tab) { 0 -> HomeTab(vm); 1 -> SearchTab(vm); 2 -> LibraryTab(vm); 3 -> SettingsTab(vm) }
            }
        }
        if (showFull && currentTrack != null) {
            ModalBottomSheet(onDismissRequest = { showFull = false }) { FullPlayerContent(vm) }
        }
    }
}

@Composable
fun HomeTab(vm: MusicViewModel) {
    val tracks by vm.homeTracks.collectAsState()
    val liked by vm.likedTracks.collectAsState()
    val status by vm.statusMsg.collectAsState()
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Card(modifier = Modifier.fillMaxWidth().clickable { vm.startMyWave() }, shape = RoundedCornerShape(18.dp)) {
                Box(Modifier.fillMaxWidth().background(Brush.horizontalGradient(listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary))).padding(20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.GraphicEq, null, tint = Color.White, modifier = Modifier.size(36.dp))
                        Spacer(Modifier.width(14.dp))
                        Column {
                            Text("My Wave", style = MaterialTheme.typography.titleLarge, color = Color.White, fontWeight = FontWeight.Bold)
                            Text("Endless mix tailored to your music", style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.85f))
                        }
                    }
                }
            }
        }
        status?.let { item { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) } }
        if (tracks.isEmpty()) {
            item { Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
        } else {
            item { Text("Quick Picks", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
            items(tracks, key = { it.id }) { tr ->
                TrackRow(tr, liked.any { it.id == tr.id }, { vm.playTrack(tr, tracks) }, { vm.toggleLike(tr) })
            }
        }
    }
}

@Composable
fun SearchTab(vm: MusicViewModel) {
    var q by remember { mutableStateOf("") }
    val results by vm.searchResults.collectAsState()
    val liked by vm.likedTracks.collectAsState()
    val loading by vm.isSearching.collectAsState()
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        OutlinedTextField(
            value = q, onValueChange = { q = it }, placeholder = { Text("Search songs, artists...") },
            singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
            trailingIcon = { IconButton(onClick = { vm.search(q) }) { Icon(Icons.Rounded.Search, "Search") } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { vm.search(q) })
        )
        Spacer(Modifier.height(12.dp))
        if (loading) Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(results, key = { it.id }) { tr ->
                TrackRow(tr, liked.any { it.id == tr.id }, { vm.playTrack(tr, results) }, { vm.toggleLike(tr) })
            }
        }
    }
}

@Composable
fun LibraryTab(vm: MusicViewModel) {
    val liked by vm.likedTracks.collectAsState()
    if (liked.isEmpty()) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text("No liked songs yet", color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Text("Liked Songs (${liked.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
        items(liked, key = { it.id }) { tr -> TrackRow(tr, true, { vm.playTrack(tr, liked) }, { vm.toggleLike(tr) }) }
    }
}

@Composable
fun SettingsTab(vm: MusicViewModel) {
    val mode by vm.themeMode.collectAsState()
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Appearance", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("monet" to "Material You", "matrix" to "Matrix", "classic2007" to "Classic 2007").forEach { (id, label) ->
                FilterChip(selected = mode == id, onClick = { vm.setTheme(id) }, label = { Text(label) })
            }
        }
        Text("ReTube Native v0.1.0 (Milestone 1)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun TrackRow(track: Track, liked: Boolean, onClick: () -> Unit, onLike: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
        AsyncImage(model = track.thumb, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(52.dp).clip(RoundedCornerShape(10.dp)))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = onLike) {
            Icon(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, "Like",
                tint = if (liked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun MiniPlayer(track: Track, isPlaying: Boolean, isBuffering: Boolean, onToggle: () -> Unit, onNext: () -> Unit, onOpen: () -> Unit) {
    Surface(tonalElevation = 6.dp, modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(model = track.thumb, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (isBuffering) CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            else IconButton(onClick = onToggle) { Icon(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "Play") }
            IconButton(onClick = onNext) { Icon(Icons.Rounded.SkipNext, "Next") }
        }
    }
}

@Composable
fun FullPlayerContent(vm: MusicViewModel) {
    val track by vm.currentTrack.collectAsState()
    val liked by vm.likedTracks.collectAsState()
    val isPlaying by vm.isPlaying.collectAsState()
    val pos by vm.positionMs.collectAsState()
    val dur by vm.durationMs.collectAsState()
    val tr = track ?: return

    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        AsyncImage(model = tr.thumb, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(260.dp).clip(RoundedCornerShape(18.dp)))
        Spacer(Modifier.height(18.dp))
        Text(tr.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(tr.artist, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(14.dp))
        val safeDur = dur.coerceAtLeast(1L)
        Slider(value = (pos.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f), onValueChange = { vm.seekTo((it * safeDur).toLong()) })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(fmtMs(pos), style = MaterialTheme.typography.labelSmall)
            Text(fmtMs(dur), style = MaterialTheme.typography.labelSmall)
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            IconButton(onClick = { vm.toggleLike(tr) }) { Icon(if (liked.any { it.id == tr.id }) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, "Like") }
            IconButton(onClick = { vm.playPrev() }) { Icon(Icons.Rounded.SkipPrevious, "Prev", modifier = Modifier.size(34.dp)) }
            FilledIconButton(onClick = { vm.togglePlay() }, modifier = Modifier.size(64.dp)) {
                Icon(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "Play", modifier = Modifier.size(36.dp))
            }
            IconButton(onClick = { vm.playNext() }) { Icon(Icons.Rounded.SkipNext, "Next", modifier = Modifier.size(34.dp)) }
        }
        Spacer(Modifier.height(28.dp))
    }
}

private fun fmtMs(ms: Long): String { val s = (ms / 1000).coerceAtLeast(0); return "%d:%02d".format(s / 60, s % 60) }
