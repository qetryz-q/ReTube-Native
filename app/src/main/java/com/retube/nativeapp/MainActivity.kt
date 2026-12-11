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
import androidx.compose.foundation.shape.CircleShape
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

@Composable
fun ReTubeRoot(vm: MusicViewModel = viewModel()) {
    val themeMode by vm.themeMode.collectAsState()
    val currentTrack by vm.currentTrack.collectAsState()
    val isPlaying by vm.isPlaying.collectAsState()
    val isBuffering by vm.isBuffering.collectAsState()
    val profile by vm.profile.collectAsState()
    // 0=Home, 1=Video, 2=Search, 3=Library, 4=Friends, 5=Profile, 6=Settings
    var tab by remember { mutableIntStateOf(0) }
    var showFull by remember { mutableStateOf(false) }
    var showGoogleLogin by remember { mutableStateOf(false) }

    val (brandLeft, brandBadge) = when (tab) {
        1 -> "ReTube" to "Video"
        2 -> "ReTube" to "Search"
        3 -> "ReTube" to "Library"
        4 -> "ReTube" to "Friends"
        5 -> "My" to "Profile"
        6 -> "ReTube" to "Settings"
        else -> "ReTube" to "Music"
    }

    ReTubeTheme(themeMode) {
        val skin = LocalReTubeSkin.current
        Scaffold(
            containerColor = skin.bgPage,
            topBar = {
                Column {
                    Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(skin.bannerColors)).statusBarsPadding()) {
                        if (skin.gloss) Box(Modifier.fillMaxWidth().height(20.dp).background(Brush.verticalGradient(listOf(Color.White.copy(0.35f), Color.Transparent))))
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Text(brandLeft, color = skin.winBarText, fontWeight = FontWeight.ExtraBold, fontSize = 21.sp)
                                Spacer(Modifier.width(6.dp))
                                Box(
                                    Modifier.clip(RoundedCornerShape(6.dp))
                                        .background(Brush.verticalGradient(listOf(Color(0xFFE52D27), Color(0xFFB31217))))
                                        .padding(horizontal = 8.dp, vertical = 2.dp)
                                ) { Text(brandBadge, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp) }
                            }
                            Box(
                                Modifier.size(36.dp).clip(CircleShape).background(Color.White.copy(0.16f))
                                    .border(1.5.dp, Color.White.copy(0.55f), CircleShape).clickable { tab = 6 },
                                contentAlignment = Alignment.Center
                            ) { Icon(Icons.Rounded.Settings, "Settings", tint = Color.White, modifier = Modifier.size(20.dp)) }
                            Spacer(Modifier.width(8.dp))
                            Box(
                                Modifier.size(38.dp).clip(CircleShape).background(Color.White)
                                    .border(2.dp, Color(0xFFFFD54F), CircleShape).clickable { tab = 5 },
                                contentAlignment = Alignment.Center
                            ) {
                                if (!profile?.avatarUrl.isNullOrBlank()) {
                                    AsyncImage(model = resolveAssetUrl(profile!!.avatarUrl), contentDescription = "Profile", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().clip(CircleShape))
                                } else {
                                    Icon(Icons.Rounded.Person, "Profile", tint = skin.accent, modifier = Modifier.size(22.dp))
                                }
                            }
                        }
                    }
                    HorizontalDivider(thickness = 2.dp, color = skin.border)
                }
            },
            bottomBar = {
                Column(Modifier.navigationBarsPadding()) {
                    currentTrack?.let { tr ->
                        MiniPlayer(tr, isPlaying, isBuffering, { vm.togglePlay() }, { vm.playNext() }, { showFull = true })
                    }
                    Row(
                        Modifier.fillMaxWidth().background(if (skin.isDark) skin.navBg else Color.White)
                            .border(BorderStroke(1.dp, skin.border.copy(0.5f))).padding(vertical = 6.dp, horizontal = 4.dp),
                        horizontalArrangement = Arrangement.SpaceAround
                    ) {
                        listOf(
                            Triple("Home", Icons.Rounded.Home, 0), Triple("Video", Icons.Rounded.PlayCircleOutline, 1),
                            Triple("Search", Icons.Rounded.Search, 2), Triple("Library", Icons.Rounded.LibraryMusic, 3),
                            Triple("Friends", Icons.Rounded.People, 4)
                        ).forEach { (label, icon, idx) ->
                            val sel = tab == idx
                            val fg = if (sel) (if (skin.isDark) Color.White else skin.accent) else (if (skin.isDark) Color.White.copy(0.65f) else Color(0xFF444444))
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { tab = idx }.padding(horizontal = 8.dp, vertical = 2.dp)) {
                                Box(
                                    Modifier.clip(RoundedCornerShape(14.dp))
                                        .background(if (sel) skin.accent.copy(alpha = 0.18f) else Color.Transparent)
                                        .padding(horizontal = 12.dp, vertical = 3.dp)
                                ) { Icon(icon, label, tint = fg, modifier = Modifier.size(21.dp)) }
                                Text(label, color = fg, fontSize = 10.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal)
                            }
                        }
                    }
                }
            }
        ) { pad ->
            Box(Modifier.fillMaxSize().padding(pad)) {
                when (tab) {
                    0 -> HomeTab(vm)
                    1 -> VideoPlaceholderTab()
                    2 -> SearchTab(vm)
                    3 -> LibraryTab(vm, onOpenLogin = { showGoogleLogin = true })
                    4 -> FriendsTab(vm, onOpenLogin = { showGoogleLogin = true })
                    5 -> ProfileDecorScreen(vm, onOpenLogin = { showGoogleLogin = true })
                    6 -> SettingsTab(vm, onOpenLogin = { showGoogleLogin = true })
                }
            }
        }
        if (showFull && currentTrack != null) FullPlayerDialog(vm, onDismiss = { showFull = false })
        if (showGoogleLogin) GoogleLoginDialog(onDismiss = { showGoogleLogin = false }, onCookie = { showGoogleLogin = false; vm.onGoogleCookieCaptured(it) })
    }
}

@Composable
fun VideoPlaceholderTab() {
    val skin = LocalReTubeSkin.current
    Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.Center) {
        RetroWindowBox("ReTube Video (Milestone 2)") {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Native YouTube 1080p60 DASH + PiP Player", fontWeight = FontWeight.Bold, color = skin.textMain, fontSize = 14.sp)
                Text("Coming in Milestone 2 right after DPI bypass (libciadpi.so).", color = skin.textSub, fontSize = 12.sp)
            }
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
    LazyColumn(contentPadding = PaddingValues(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            RetroWindowBox("My Wave — Endless Radio", rightContent = { RetroButton("▶ Start", { vm.startMyWave() }, compact = true) }) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Mood: $mood — tap Start for endless mix", color = skin.textSub, fontSize = 12.sp)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Any", "Energetic", "Chill", "Melancholy", "Focus").forEach { m ->
                            RetroButton(m, { vm.setWaveMood(m) }, primary = mood == m, compact = true)
                        }
                    }
                }
            }
        }
        status?.let { item { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) } }
        item {
            RetroWindowBox("Quick Picks (${tracks.size})", rightContent = { RetroButton("↻", { vm.refreshHome() }, compact = true) }) {
                if (tracks.isEmpty()) Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = skin.accent) }
                else tracks.forEach { tr -> TrackRow(tr, liked.any { it.id == tr.id }, { vm.playTrack(tr, tracks) }, { vm.toggleLike(tr) }) }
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
    val skin = LocalReTubeSkin.current
    Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RetroWindowBox("Search YouTube Music") {
            Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                RetroInput(q, { q = it }, "Search songs, artists...", Modifier.weight(1f), onImeAction = { vm.search(q) })
                RetroButton("Go", { vm.search(q) }, primary = true)
            }
        }
        if (loading) Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = skin.accent) }
        else if (results.isNotEmpty()) LazyColumn {
            item { RetroWindowBox("Results (${results.size})") { results.forEach { tr -> TrackRow(tr, liked.any { it.id == tr.id }, { vm.playTrack(tr, results) }, { vm.toggleLike(tr) }) } } }
        }
    }
}

@Composable
fun LibraryTab(vm: MusicViewModel, onOpenLogin: () -> Unit) {
    val skin = LocalReTubeSkin.current
    val liked by vm.likedTracks.collectAsState()
    val playlists by vm.playlists.collectAsState()
    val opened by vm.openedPlaylist.collectAsState()
    val loading by vm.isLibraryLoading.collectAsState()

    opened?.let { (pl, tracks) ->
        LazyColumn(contentPadding = PaddingValues(10.dp)) {
            item {
                RetroWindowBox(pl.title, rightContent = { RetroButton("← Back", { vm.closePlaylist() }, compact = true) }) {
                    if (tracks.isEmpty()) Text("No tracks loaded", Modifier.padding(14.dp), color = skin.textSub, fontSize = 12.sp)
                    else tracks.forEach { tr -> TrackRow(tr, liked.any { it.id == tr.id }, { vm.playTrack(tr, tracks) }, { vm.toggleLike(tr) }) }
                }
            }
        }
        return
    }
    LazyColumn(contentPadding = PaddingValues(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (InnerTube.authCookie.isBlank()) {
            item { RetroWindowBox("YouTube Music Library") { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Text("Connect Google to load your playlists & Liked Songs.", color = skin.textSub, fontSize = 12.sp); RetroButton("Connect Google Account", onOpenLogin, primary = true) } } }
        }
        item {
            RetroWindowBox("Your Playlists (${playlists.size})", rightContent = { RetroButton("↻ Sync", { vm.refreshLibrary() }, compact = true) }) {
                if (loading && playlists.isEmpty()) Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(22.dp), color = skin.accent) }
                else if (playlists.isEmpty()) Text("No YouTube Music playlists found yet.", Modifier.padding(12.dp), color = skin.textSub, fontSize = 12.sp)
                else playlists.forEach { pl ->
                    Row(Modifier.fillMaxWidth().clickable { vm.openPlaylist(pl) }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (pl.thumb.isNotBlank()) AsyncImage(model = pl.thumb, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(44.dp).border(1.dp, skin.border))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(pl.title, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = skin.textMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (pl.subtitle.isNotBlank()) Text(pl.subtitle, fontSize = 11.sp, color = skin.textSub, maxLines = 1)
                        }
                        Text("▶", color = skin.accent, fontWeight = FontWeight.Bold)
                    }
                    HorizontalDivider(thickness = 1.dp, color = skin.border.copy(0.25f))
                }
            }
        }
        item {
            RetroWindowBox("Liked Songs (${liked.size})") {
                if (liked.isEmpty()) Text("No liked songs yet.", Modifier.padding(12.dp), color = skin.textSub, fontSize = 12.sp)
                else liked.forEach { tr -> TrackRow(tr, true, { vm.playTrack(tr, liked) }, { vm.toggleLike(tr) }) }
            }
        }
    }
}

@Composable
fun FriendsTab(vm: MusicViewModel, onOpenLogin: () -> Unit) {
    val skin = LocalReTubeSkin.current
    val token by vm.cloudToken.collectAsState()
    val friends by vm.friends.collectAsState()
    val cloudMsg by vm.cloudMsg.collectAsState()
    var addInput by remember { mutableStateOf("") }

    if (token.isBlank()) {
        Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.Center) {
            RetroWindowBox("Friends Roster & Live Stream") {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Connect Google to sync your ReTube Profile, #Tag & Friends.", color = skin.textMain, fontSize = 13.sp)
                    cloudMsg?.let { Text(it, color = skin.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    if (InnerTube.authCookie.isNotBlank()) RetroButton("Sync My Google Account Now", { vm.syncGoogleToCloud() }, Modifier.fillMaxWidth(), primary = true)
                    RetroButton("Connect Google Account", onOpenLogin, Modifier.fillMaxWidth(), primary = InnerTube.authCookie.isBlank())
                }
            }
        }
        return
    }

    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text("Friends Roster & Live Stream", fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = skin.textMain)
            HorizontalDivider(Modifier.padding(top = 4.dp), thickness = 1.5.dp, color = skin.border)
        }
        cloudMsg?.let { item { Text(it, color = skin.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold) } }
        item {
            RetroWindowBox("Add Friend", rightContent = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.background(Color(0xFFD5F5D5)).border(1.dp, Color(0xFF2E8B57)).padding(horizontal = 6.dp, vertical = 2.dp)) {
                        Text("• LIVE ON", color = Color(0xFF145214), fontWeight = FontWeight.Bold, fontSize = 10.sp)
                    }
                    RetroButton("↻ Refresh", { vm.refreshCloud() }, compact = true)
                }
            }) {
                Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    RetroInput(addInput, { addInput = it }, "Enter #Tag (e.g. #Qetryz) or RTM:...", Modifier.weight(1f))
                    Box(
                        Modifier.clip(RoundedCornerShape(5.dp)).background(Brush.verticalGradient(listOf(Color(0xFF6CD64F), Color(0xFF288E1A))))
                            .border(1.5.dp, Color(0xFF1A6110), RoundedCornerShape(5.dp))
                            .clickable { vm.addFriend(addInput); addInput = "" }.padding(horizontal = 10.dp, vertical = 8.dp)
                    ) { Text("+ Send", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp) }
                }
            }
        }
        item { Text("My Friends (${friends.size})", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = skin.textMain) }
        friends.forEach { f ->
            item(key = f.uid) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (f.isIncoming) {
                        Row(Modifier.fillMaxWidth().background(skin.bgAlt).border(1.dp, skin.border).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Incoming request from ${f.name}", color = skin.textMain, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            RetroButton("Accept", { vm.acceptFriend(f.uid) }, primary = true, compact = true)
                        }
                    }
                    ProfileBannerCard(
                        name = f.name, tag = f.tag, uid = f.uid, avatarUrl = f.avatarUrl,
                        status = f.statusText, bio = f.bio, mood = f.mood, banner = f.banner,
                        frame = f.frame, stickers = f.stickers, playsCount = f.playsCount,
                        nowPlaying = f.nowPlaying, nowPlayingTrack = f.nowPlayingTrack, top5 = f.top5,
                        onPlayTrack = { t -> vm.playTrack(t, listOf(t) + f.top5.filter { it.id != t.id }) },
                        onRemoveFriend = { vm.removeFriend(f.uid) }
                    )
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
    LazyColumn(contentPadding = PaddingValues(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            RetroWindowBox("Themes (9 ReTube Skins)") {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ALL_THEME_IDS.chunked(3).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEach { (id, label) -> RetroButton(label, { vm.setTheme(id) }, Modifier.weight(1f), primary = mode == id, compact = true) }
                        }
                    }
                }
            }
        }
        item {
            RetroWindowBox("Google & ReTube Cloud") {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (token.isBlank()) {
                        if (InnerTube.authCookie.isNotBlank()) RetroButton("Sync Cloud Account Now", { vm.syncGoogleToCloud() }, primary = true)
                        RetroButton("Connect Google Account", onOpenLogin, primary = InnerTube.authCookie.isBlank())
                    } else {
                        Text("Connected: ${profile?.name ?: "Google Account"} (RTM:${profile?.uid ?: ""})", color = skin.textMain, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        RetroButton("Disconnect Google", { vm.disconnectGoogle() })
                    }
                }
            }
        }
        item { Text("ReTube Native v0.3.1 (Pixel-Faithful Banners, Player & Friends)", fontSize = 11.sp, color = skin.textSub) }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun GoogleLoginDialog(onDismiss: () -> Unit, onCookie: (String) -> Unit) {
    var captured by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(topBar = {
            Row(Modifier.fillMaxWidth().background(Color(0xFF1A1A22)).statusBarsPadding().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Sign in to Google / YouTube Music", color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("Close", color = Color.White) }
            }
        }) { pad ->
            AndroidView(modifier = Modifier.fillMaxSize().padding(pad), factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true; settings.domStorageEnabled = true
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            if (captured || url == null) return
                            if (url.contains("music.youtube.com")) {
                                val c = CookieManager.getInstance().getCookie("https://music.youtube.com") ?: ""
                                if (c.contains("SAPISID=") || c.contains("__Secure-3PAPISID=")) { captured = true; onCookie(c) }
                            }
                        }
                    }
                    loadUrl("https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fmusic.youtube.com")
                }
            })
        }
    }
}
