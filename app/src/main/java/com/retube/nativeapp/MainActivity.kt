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
    var tab by remember { mutableIntStateOf(0) }
    var showFull by remember { mutableStateOf(false) }
    var showGoogleLogin by remember { mutableStateOf(false) }

    ReTubeTheme(themeMode) {
        val skin = LocalReTubeSkin.current
        Scaffold(
            containerColor = skin.bgPage,
            topBar = {
                Column {
                    Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(skin.bannerColors)).statusBarsPadding()) {
                        if (skin.gloss) Box(Modifier.fillMaxWidth().height(22.dp).background(Brush.verticalGradient(listOf(Color.White.copy(0.38f), Color.Transparent))))
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("ReTube Musical", color = skin.winBarText, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
                                Text(skin.label + (profile?.let { " • ${it.customName.ifBlank { it.name }}" } ?: ""), color = skin.winBarText.copy(0.85f), fontSize = 11.sp, maxLines = 1)
                            }
                            RetroButton("↻", { vm.refreshHome(); vm.refreshLibrary(); vm.refreshCloud() }, compact = true)
                            Spacer(Modifier.width(6.dp))
                            if (!profile?.avatarUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = resolveAssetUrl(profile!!.avatarUrl), contentDescription = "Profile", contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(32.dp).clip(RoundedCornerShape(4.dp)).border(1.5.dp, Color.White, RoundedCornerShape(4.dp)).clickable { tab = 3 }
                                )
                            } else {
                                RetroButton("Login", { showGoogleLogin = true }, compact = true)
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
                        Modifier.fillMaxWidth().background(skin.navBg).border(BorderStroke(1.5.dp, skin.border)).padding(vertical = 5.dp, horizontal = 4.dp),
                        horizontalArrangement = Arrangement.SpaceAround
                    ) {
                        listOf(
                            Triple("Home", Icons.Rounded.Home, 0), Triple("Search", Icons.Rounded.Search, 1),
                            Triple("Library", Icons.Rounded.LibraryMusic, 2), Triple("Profile", Icons.Rounded.People, 3),
                            Triple("Settings", Icons.Rounded.Settings, 4)
                        ).forEach { (label, icon, idx) ->
                            val sel = tab == idx
                            val sh = RoundedCornerShape(skin.cornerDp.coerceAtMost(8.dp))
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.clip(sh)
                                    .background(if (sel) Color.Black.copy(0.28f) else Color.Transparent)
                                    .then(if (sel) Modifier.border(1.dp, Color.White.copy(0.55f), sh) else Modifier)
                                    .clickable { tab = idx }.padding(horizontal = 9.dp, vertical = 4.dp)
                            ) {
                                Icon(icon, label, tint = if (sel) Color.White else Color.White.copy(0.72f), modifier = Modifier.size(20.dp))
                                Text(label, color = if (sel) Color.White else Color.White.copy(0.72f), fontSize = 10.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal)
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
                    2 -> LibraryTab(vm, onOpenLogin = { showGoogleLogin = true })
                    3 -> ProfileTab(vm, onOpenLogin = { showGoogleLogin = true })
                    4 -> SettingsTab(vm, onOpenLogin = { showGoogleLogin = true })
                }
            }
        }
        if (showFull && currentTrack != null) FullPlayerDialog(vm, onDismiss = { showFull = false })
        if (showGoogleLogin) GoogleLoginDialog(onDismiss = { showGoogleLogin = false }, onCookie = { showGoogleLogin = false; vm.onGoogleCookieCaptured(it) })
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
                    Text("Mood: $mood — tap Start for endless recommendations", color = skin.textSub, fontSize = 12.sp)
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
            RetroWindowBox("Quick Picks (${tracks.size})") {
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
        else if (results.isNotEmpty()) {
            LazyColumn {
                item {
                    RetroWindowBox("Results (${results.size})") {
                        results.forEach { tr -> TrackRow(tr, liked.any { it.id == tr.id }, { vm.playTrack(tr, results) }, { vm.toggleLike(tr) }) }
                    }
                }
            }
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
            item {
                RetroWindowBox("YouTube Music Library") {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Connect Google to load your YouTube Music playlists and Liked Songs.", color = skin.textSub, fontSize = 12.sp)
                        RetroButton("Connect Google Account", onOpenLogin, primary = true)
                    }
                }
            }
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
fun ProfileTab(vm: MusicViewModel, onOpenLogin: () -> Unit) {
    val skin = LocalReTubeSkin.current
    val token by vm.cloudToken.collectAsState()
    val profile by vm.profile.collectAsState()
    val friends by vm.friends.collectAsState()
    val cloudMsg by vm.cloudMsg.collectAsState()
    var addInput by remember { mutableStateOf("") }
    var showEditor by remember { mutableStateOf(false) }
    var expandedFriend by remember { mutableStateOf<String?>(null) }

    if (token.isBlank()) {
        Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.Center) {
            RetroWindowBox("ReTube Cloud Account") {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Connect Google to sync your ReTube Banner, Stickers, #Tag & Friends.", color = skin.textMain, fontSize = 13.sp)
                    cloudMsg?.let { Text(it, color = skin.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    if (InnerTube.authCookie.isNotBlank()) RetroButton("Sync My Google Account Now", { vm.syncGoogleToCloud() }, Modifier.fillMaxWidth(), primary = true)
                    RetroButton("Connect / Re-login Google", onOpenLogin, Modifier.fillMaxWidth(), primary = InnerTube.authCookie.isBlank())
                }
            }
        }
        return
    }

    LazyColumn(contentPadding = PaddingValues(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        cloudMsg?.let { item { Text(it, color = skin.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold) } }
        profile?.let { prof ->
            item {
                RetroWindowBox("My Profile Banner", rightContent = { RetroButton(if (showEditor) "Done" else "✎ Edit Banner", { showEditor = !showEditor }, compact = true) }) {
                    Box(Modifier.padding(8.dp)) {
                        ProfileBannerCard(
                            name = prof.customName.ifBlank { prof.name }, tag = prof.tag, uid = prof.uid,
                            avatarUrl = prof.avatarUrl, status = prof.status, bio = prof.bio,
                            mood = prof.mood, banner = prof.banner, frame = prof.frame, stickers = prof.stickers
                        )
                    }
                }
            }
            if (showEditor) {
                item {
                    BannerEditorPanel(prof) { cn, tg, st, bio, md, bn, fr, stk ->
                        vm.saveProfileEdits(cn, tg, st, bio, md, bn, fr, stk)
                        showEditor = false
                    }
                }
            }
        }
        item {
            RetroWindowBox("Add Friend") {
                Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    RetroInput(addInput, { addInput = it }, "#Tag or RTM:code", Modifier.weight(1f))
                    RetroButton("+ Add", { vm.addFriend(addInput); addInput = "" }, primary = true)
                }
            }
        }
        item {
            RetroWindowBox("Friends (${friends.size})") {
                if (friends.isEmpty()) Text("No friends yet.", Modifier.padding(12.dp), color = skin.textSub, fontSize = 12.sp)
                else friends.forEach { f ->
                    Column(Modifier.fillMaxWidth().clickable { expandedFriend = if (expandedFriend == f.uid) null else f.uid }.padding(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (f.avatarUrl.isNotBlank()) AsyncImage(model = resolveAssetUrl(f.avatarUrl), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(40.dp).border(1.5.dp, skin.border))
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(f.name + if (f.tag.isNotBlank()) " #${f.tag}" else "", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = skin.textMain, maxLines = 1)
                                Text(f.nowPlaying.ifBlank { f.statusText.ifBlank { if (f.isIncoming) "Incoming request" else "Tap to view banner" } }, fontSize = 11.sp, color = if (f.nowPlaying.isNotBlank()) skin.accent else skin.textSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (f.isIncoming) RetroButton("✓", { vm.acceptFriend(f.uid) }, primary = true, compact = true)
                            Spacer(Modifier.width(4.dp))
                            RetroButton("✕", { vm.removeFriend(f.uid) }, compact = true)
                        }
                        if (expandedFriend == f.uid) {
                            Spacer(Modifier.height(8.dp))
                            ProfileBannerCard(f.name, f.tag, f.uid, f.avatarUrl, f.statusText, f.bio, f.mood, f.banner, f.frame, f.stickers, f.nowPlaying)
                        }
                    }
                    HorizontalDivider(thickness = 1.dp, color = skin.border.copy(0.25f))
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
                            row.forEach { (id, label) ->
                                RetroButton(label, { vm.setTheme(id) }, Modifier.weight(1f), primary = mode == id, compact = true)
                            }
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
        item { Text("ReTube Native v0.3.0 (Authentic Retro UI + 480px Banners + YTM Library)", fontSize = 11.sp, color = skin.textSub) }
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
                }
            )
        }
    }
}
