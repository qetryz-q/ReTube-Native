package com.retube.nativeapp

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { ReTubeRoot() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReTubeRoot(vm: MusicViewModel = viewModel()) {
    val themeMode by vm.themeMode.collectAsState()
    val currentTrack by vm.currentTrack.collectAsState()
    val isPlaying by vm.isPlaying.collectAsState()
    val isBuffering by vm.isBuffering.collectAsState()
    val profile by vm.profile.collectAsState()
    var tab by remember { mutableIntStateOf(0) }
    var showFull by remember { mutableStateOf(false) }
    var showGoogleLogin by remember { mutableStateOf(false) }

    ReTubeTheme(themeMode) {
        val skin = LocalReTubeSkin.current
        Scaffold(
            containerColor = skin.bgPage,
            topBar = {
                Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(skin.bannerColors)).statusBarsPadding()) {
                    if (skin.gloss) {
                        Box(Modifier.fillMaxWidth().height(24.dp).background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.35f), Color.Transparent))))
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("ReTube", color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = { vm.refreshHome(); vm.refreshCloud() }) { Icon(Icons.Rounded.Refresh, "Refresh", tint = Color.White) }
                        if (!profile?.avatarUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = profile?.avatarUrl, contentDescription = "Profile", contentScale = ContentScale.Crop,
                                modifier = Modifier.size(32.dp).clip(CircleShape).border(1.5.dp, Color.White, CircleShape).clickable { tab = 3 }
                            )
                        } else {
                            IconButton(onClick = { tab = 4 }) { Icon(Icons.Rounded.Settings, "Settings", tint = Color.White) }
                        }
                    }
                }
            },
            bottomBar = {
                Column(Modifier.navigationBarsPadding()) {
                    currentTrack?.let { tr ->
                        MiniPlayer(tr, isPlaying, isBuffering, { vm.togglePlay() }, { vm.playNext() }, { showFull = true })
                    }
                    Row(
                        Modifier.fillMaxWidth().background(skin.navBg).border(BorderStroke(1.dp, skin.border)).padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceAround
                    ) {
                        val navItems = listOf(
                            Triple("Home", Icons.Rounded.Home, 0),
                            Triple("Search", Icons.Rounded.Search, 1),
                            Triple("Library", Icons.Rounded.LibraryMusic, 2),
                            Triple("Friends", Icons.Rounded.People, 3),
                            Triple("Settings", Icons.Rounded.Settings, 4)
                        )
                        navItems.forEach { (label, icon, idx) ->
                            val sel = tab == idx
                            val tint = if (sel) Color.White else Color.White.copy(alpha = 0.65f)
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.clip(RoundedCornerShape(skin.cornerDp))
                                    .background(if (sel) Color.Black.copy(alpha = 0.22f) else Color.Transparent)
                                    .clickable { tab = idx }.padding(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Icon(icon, label, tint = tint, modifier = Modifier.size(22.dp))
                                Text(label, color = tint, style = MaterialTheme.typography.labelSmall, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal)
                            }
                        }
                    }
                }
            }
        ) { pad ->
            Box(Modifier.fillMaxSize().padding(pad)) {
                when (tab) {
                    0 -> HomeTab(vm)
                    1 -> SearchTab(vm)
                    2 -> LibraryTab(vm)
                    3 -> FriendsTab(vm, onOpenLogin = { showGoogleLogin = true })
                    4 -> SettingsTab(vm, onOpenLogin = { showGoogleLogin = true })
                }
            }
        }
        if (showFull && currentTrack != null) {
            ModalBottomSheet(onDismissRequest = { showFull = false }, containerColor = skin.bgBox) { FullPlayerContent(vm) }
        }
        if (showGoogleLogin) {
            GoogleLoginDialog(
                onDismiss = { showGoogleLogin = false },
                onCookie = { showGoogleLogin = false; vm.onGoogleCookieCaptured(it) }
            )
        }
    }
}

@Composable
fun HomeTab(vm: MusicViewModel) {
    val skin = LocalReTubeSkin.current
    val tracks by vm.homeTracks.collectAsState()
    val liked by vm.likedTracks.collectAsState()
    val status by vm.statusMsg.collectAsState()
    val mood by vm.waveMood.collectAsState()

    LazyColumn(contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            val shape = RoundedCornerShape(skin.cornerDp)
            Box(
                Modifier.fillMaxWidth().clip(shape)
                    .background(Brush.horizontalGradient(skin.bannerColors))
                    .border(BorderStroke(skin.borderDp.coerceAtLeast(1.dp), skin.border), shape)
                    .clickable { vm.startMyWave() }
            ) {
                if (skin.gloss) Box(Modifier.fillMaxWidth().height(34.dp).background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.32f), Color.Transparent))))
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.GraphicEq, null, tint = Color.White, modifier = Modifier.size(32.dp))
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text("My Wave", style = MaterialTheme.typography.titleLarge, color = Color.White, fontWeight = FontWeight.Bold)
                            Text("Mood: $mood — Tap to start endless mix", style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.9f))
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Any", "Energetic", "Chill", "Melancholy", "Focus").forEach { m ->
                            val sel = mood == m
                            Text(
                                m, color = if (sel) skin.accent else Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp))
                                    .background(if (sel) Color.White else Color.Black.copy(alpha = 0.25f))
                                    .clickable { vm.setWaveMood(m) }.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
            }
        }
        status?.let { item { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) } }
        if (tracks.isEmpty()) {
            item { Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
        } else {
            item { Text("Quick Picks", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = skin.textMain) }
            items(tracks, key = { it.id }) { tr ->
                SkinPanel { TrackRow(tr, liked.any { it.id == tr.id }, { vm.playTrack(tr, tracks) }, { vm.toggleLike(tr) }) }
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
    Column(Modifier.fillMaxSize().padding(14.dp)) {
        OutlinedTextField(
            value = q, onValueChange = { q = it }, placeholder = { Text("Search songs, artists...") },
            singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(LocalReTubeSkin.current.cornerDp),
            trailingIcon = { IconButton(onClick = { vm.search(q) }) { Icon(Icons.Rounded.Search, "Search") } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { vm.search(q) })
        )
        Spacer(Modifier.height(10.dp))
        if (loading) Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(results, key = { it.id }) { tr ->
                SkinPanel { TrackRow(tr, liked.any { it.id == tr.id }, { vm.playTrack(tr, results) }, { vm.toggleLike(tr) }) }
            }
        }
    }
}

@Composable
fun LibraryTab(vm: MusicViewModel) {
    val liked by vm.likedTracks.collectAsState()
    if (liked.isEmpty()) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("No liked songs yet", color = LocalReTubeSkin.current.textSub) }
    else LazyColumn(contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Text("Liked Songs (${liked.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
        items(liked, key = { it.id }) { tr -> SkinPanel { TrackRow(tr, true, { vm.playTrack(tr, liked) }, { vm.toggleLike(tr) }) } }
    }
}

@Composable
fun FriendsTab(vm: MusicViewModel, onOpenLogin: () -> Unit) {
    val skin = LocalReTubeSkin.current
    val token by vm.cloudToken.collectAsState()
    val profile by vm.profile.collectAsState()
    val friends by vm.friends.collectAsState()
    val cloudMsg by vm.cloudMsg.collectAsState()
    var addInput by remember { mutableStateOf("") }
    var editName by remember(profile) { mutableStateOf(profile?.customName ?: "") }
    var editTag by remember(profile) { mutableStateOf(profile?.tag ?: "") }
    var editStatus by remember(profile) { mutableStateOf(profile?.status ?: "") }

    if (token.isBlank()) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Rounded.People, null, modifier = Modifier.size(52.dp), tint = skin.accent)
            Spacer(Modifier.height(10.dp))
            Text("Connect Google to sync your ReTube Profile, #Tag & Friends", color = skin.textMain, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(14.dp))
            Button(onClick = onOpenLogin) { Icon(Icons.Rounded.Login, null); Spacer(Modifier.width(8.dp)); Text("Connect Google Account") }
        }
        return
    }

    LazyColumn(contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        cloudMsg?.let { item { Text(it, color = skin.accent, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold) } }
        item {
            SkinPanel(Modifier.fillMaxWidth().padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!profile?.avatarUrl.isNullOrBlank()) AsyncImage(model = profile?.avatarUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(48.dp).clip(CircleShape))
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(profile?.customName?.ifBlank { profile?.name } ?: "My Profile", fontWeight = FontWeight.Bold, color = skin.textMain)
                        Text(if (!profile?.tag.isNullOrBlank()) "#${profile?.tag} • RTM:${profile?.uid}" else "RTM:${profile?.uid}", style = MaterialTheme.typography.bodySmall, color = skin.textSub)
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(value = editName, onValueChange = { editName = it }, label = { Text("Nickname") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(value = editTag, onValueChange = { editTag = it }, label = { Text("#Tag (without #)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(value = editStatus, onValueChange = { editStatus = it }, label = { Text("Status") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Button(onClick = { vm.saveProfileEdits(editName, editTag, editStatus) }) { Text("Save Profile") }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = addInput, onValueChange = { addInput = it }, placeholder = { Text("#Tag or RTM:code") }, singleLine = true, modifier = Modifier.weight(1f))
                Button(onClick = { vm.addFriend(addInput); addInput = "" }) { Icon(Icons.Rounded.PersonAdd, "Add") }
            }
        }
        item { Text("Friends (${friends.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = skin.textMain) }
        items(friends, key = { it.uid }) { f ->
            SkinPanel(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (f.avatarUrl.isNotBlank()) AsyncImage(model = f.avatarUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(44.dp).clip(CircleShape))
                    else Icon(Icons.Rounded.Person, null, modifier = Modifier.size(44.dp), tint = skin.accent)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(f.name + if (f.tag.isNotBlank()) " #${f.tag}" else "", fontWeight = FontWeight.Bold, color = skin.textMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (f.nowPlaying.isNotBlank()) Text("Listening: ${f.nowPlaying}", style = MaterialTheme.typography.bodySmall, color = skin.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        else if (f.statusText.isNotBlank()) Text(f.statusText, style = MaterialTheme.typography.bodySmall, color = skin.textSub, maxLines = 1)
                        else Text(if (f.friendshipStatus == "pending") (if (f.isIncoming) "Incoming request" else "Pending...") else "Online", style = MaterialTheme.typography.bodySmall, color = skin.textSub)
                    }
                    if (f.isIncoming) IconButton(onClick = { vm.acceptFriend(f.uid) }) { Icon(Icons.Rounded.Check, "Accept", tint = skin.accent) }
                    IconButton(onClick = { vm.removeFriend(f.uid) }) { Icon(Icons.Rounded.Close, "Remove", tint = skin.textSub) }
                }
            }
        }
    }
}

@Composable
fun SettingsTab(vm: MusicViewModel, onOpenLogin: () -> Unit) {
    val skin = LocalReTubeSkin.current
    val mode by vm.themeMode.collectAsState()
    val token by vm.cloudToken.collectAsState()
    val profile by vm.profile.collectAsState()

    LazyColumn(contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            SkinPanel(Modifier.fillMaxWidth().padding(14.dp)) {
                Text("Themes (9 ReTube Skins)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = skin.textMain)
                Spacer(Modifier.height(10.dp))
                ALL_THEME_IDS.chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { (id, label) ->
                            val sel = mode == id
                            Box(
                                Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                                    .background(if (sel) skin.accent else skin.bgAlt)
                                    .border(BorderStroke(1.dp, skin.border), RoundedCornerShape(8.dp))
                                    .clickable { vm.setTheme(id) }.padding(vertical = 10.dp, horizontal = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(label, color = if (sel) Color.White else skin.textMain, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal)
                            }
                        }
                    }
                }
            }
        }
        item {
            SkinPanel(Modifier.fillMaxWidth().padding(14.dp)) {
                Text("Google & ReTube Cloud", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = skin.textMain)
                Spacer(Modifier.height(8.dp))
                if (token.isBlank()) {
                    Button(onClick = onOpenLogin) { Icon(Icons.Rounded.Login, null); Spacer(Modifier.width(8.dp)); Text("Connect Google Account") }
                } else {
                    Text("Connected: ${profile?.name ?: "Google Account"}", color = skin.textMain, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { vm.disconnectGoogle() }) { Icon(Icons.Rounded.Logout, null); Spacer(Modifier.width(8.dp)); Text("Disconnect") }
                }
            }
        }
        item { Text("ReTube Native v0.2.0 (Themes + Cloud + Google Auth)", style = MaterialTheme.typography.bodySmall, color = skin.textSub) }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun GoogleLoginDialog(onDismiss: () -> Unit, onCookie: (String) -> Unit) {
    var captured by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(
            topBar = {
                Row(Modifier.fillMaxWidth().background(Color(0xFF1A1A22)).statusBarsPadding().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Sign in to Google / YouTube Music", color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("Close", color = Color.White) }
                }
            }
        ) { pad ->
            AndroidView(
                modifier = Modifier.fillMaxSize().padding(pad),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) {
                                if (captured || url == null) return
                                if (url.contains("music.youtube.com")) {
                                    val c = CookieManager.getInstance().getCookie("https://music.youtube.com") ?: ""
                                    if (c.contains("SAPISID=") || c.contains("__Secure-3PAPISID=")) {
                                        captured = true
                                        onCookie(c)
                                    }
                                }
                            }
                        }
                        loadUrl("https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fmusic.youtube.com")
                    }
                }
            )
        }
    }
}

@Composable
fun TrackRow(track: Track, liked: Boolean, onClick: () -> Unit, onLike: () -> Unit) {
    val skin = LocalReTubeSkin.current
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        AsyncImage(model = track.thumb, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(50.dp).clip(RoundedCornerShape(skin.cornerDp.coerceAtMost(10.dp))))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, color = skin.textMain)
            Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = skin.textSub)
        }
        IconButton(onClick = onLike) {
            Icon(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, "Like", tint = if (liked) skin.accent else skin.textSub)
        }
    }
}

@Composable
fun MiniPlayer(track: Track, isPlaying: Boolean, isBuffering: Boolean, onToggle: () -> Unit, onNext: () -> Unit, onOpen: () -> Unit) {
    val skin = LocalReTubeSkin.current
    Row(
        Modifier.fillMaxWidth().background(skin.bgBox).border(BorderStroke(1.dp, skin.border)).clickable(onClick = onOpen).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(model = track.thumb, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(44.dp).clip(RoundedCornerShape(skin.cornerDp.coerceAtMost(8.dp))))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, color = skin.textMain)
            Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = skin.textSub)
        }
        if (isBuffering) CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp, color = skin.accent)
        else IconButton(onClick = onToggle) { Icon(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "Play", tint = skin.textMain) }
        IconButton(onClick = onNext) { Icon(Icons.Rounded.SkipNext, "Next", tint = skin.textMain) }
    }
}

@Composable
fun FullPlayerContent(vm: MusicViewModel) {
    val skin = LocalReTubeSkin.current
    val track by vm.currentTrack.collectAsState()
    val liked by vm.likedTracks.collectAsState()
    val queue by vm.queue.collectAsState()
    val isPlaying by vm.isPlaying.collectAsState()
    val pos by vm.positionMs.collectAsState()
    val dur by vm.durationMs.collectAsState()
    var showQueue by remember { mutableStateOf(false) }
    val tr = track ?: return

    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (!showQueue) {
            AsyncImage(model = tr.thumb, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(240.dp).clip(RoundedCornerShape(skin.cornerDp)).border(BorderStroke(skin.borderDp, skin.border), RoundedCornerShape(skin.cornerDp)))
            Spacer(Modifier.height(14.dp))
            Text(tr.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = skin.textMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(tr.artist, style = MaterialTheme.typography.bodyMedium, color = skin.textSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(12.dp))
            val safeDur = dur.coerceAtLeast(1L)
            Slider(value = (pos.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f), onValueChange = { vm.seekTo((it * safeDur).toLong()) })
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(fmtMs(pos), style = MaterialTheme.typography.labelSmall, color = skin.textSub)
                Text(fmtMs(dur), style = MaterialTheme.typography.labelSmall, color = skin.textSub)
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                IconButton(onClick = { vm.toggleLike(tr) }) { Icon(if (liked.any { it.id == tr.id }) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, "Like", tint = skin.accent) }
                IconButton(onClick = { vm.playPrev() }) { Icon(Icons.Rounded.SkipPrevious, "Prev", tint = skin.textMain, modifier = Modifier.size(34.dp)) }
                FilledIconButton(onClick = { vm.togglePlay() }, modifier = Modifier.size(62.dp)) { Icon(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "Play", modifier = Modifier.size(34.dp)) }
                IconButton(onClick = { vm.playNext() }) { Icon(Icons.Rounded.SkipNext, "Next", tint = skin.textMain, modifier = Modifier.size(34.dp)) }
                IconButton(onClick = { showQueue = true }) { Icon(Icons.Rounded.QueueMusic, "Queue", tint = skin.textMain) }
            }
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Up Next (${queue.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = skin.textMain, modifier = Modifier.weight(1f))
                TextButton(onClick = { showQueue = false }) { Text("Player") }
            }
            LazyColumn(Modifier.height(340.dp)) {
                items(queue, key = { it.id }) { qItem -> TrackRow(qItem, liked.any { it.id == qItem.id }, { vm.playTrack(qItem) }, { vm.toggleLike(qItem) }) }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

private fun fmtMs(ms: Long): String { val s = (ms / 1000).coerceAtLeast(0); return "%d:%02d".format(s / 60, s % 60) }
