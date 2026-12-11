package com.retube.nativeapp

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class MusicViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("retube_native", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null

    private val _homeTracks = MutableStateFlow(loadList("home_cache"))
    val homeTracks: StateFlow<List<Track>> = _homeTracks.asStateFlow()
    private val _searchResults = MutableStateFlow<List<Track>>(emptyList())
    val searchResults: StateFlow<List<Track>> = _searchResults.asStateFlow()
    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()
    private val _likedTracks = MutableStateFlow(loadList("liked_tracks"))
    val likedTracks: StateFlow<List<Track>> = _likedTracks.asStateFlow()
    private val _queue = MutableStateFlow<List<Track>>(emptyList())
    val queue: StateFlow<List<Track>> = _queue.asStateFlow()
    private val _currentIndex = MutableStateFlow(-1)
    private val _currentTrack = MutableStateFlow<Track?>(null)
    val currentTrack: StateFlow<Track?> = _currentTrack.asStateFlow()
    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()
    private val _isBuffering = MutableStateFlow(false)
    val isBuffering: StateFlow<Boolean> = _isBuffering.asStateFlow()
    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()
    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()
    private val _statusMsg = MutableStateFlow<String?>(null)
    val statusMsg: StateFlow<String?> = _statusMsg.asStateFlow()
    private val _themeMode = MutableStateFlow(prefs.getString("theme_mode", "aero") ?: "aero")
    val themeMode: StateFlow<String> = _themeMode.asStateFlow()

    private val _cloudToken = MutableStateFlow(prefs.getString("cloud_token", "") ?: "")
    val cloudToken: StateFlow<String> = _cloudToken.asStateFlow()
    private val _profile = MutableStateFlow<CloudProfile?>(null)
    val profile: StateFlow<CloudProfile?> = _profile.asStateFlow()
    private val _friends = MutableStateFlow<List<FriendItem>>(emptyList())
    val friends: StateFlow<List<FriendItem>> = _friends.asStateFlow()
    private val _cloudMsg = MutableStateFlow<String?>(null)
    val cloudMsg: StateFlow<String?> = _cloudMsg.asStateFlow()
    private val _waveMood = MutableStateFlow("Any")
    val waveMood: StateFlow<String> = _waveMood.asStateFlow()
    private val _playlists = MutableStateFlow<List<YtPlaylist>>(emptyList())
    val playlists: StateFlow<List<YtPlaylist>> = _playlists.asStateFlow()
    private val _openedPlaylist = MutableStateFlow<Pair<YtPlaylist, List<Track>>?>(null)
    val openedPlaylist: StateFlow<Pair<YtPlaylist, List<Track>>?> = _openedPlaylist.asStateFlow()
    private val _isLibraryLoading = MutableStateFlow(false)
    val isLibraryLoading: StateFlow<Boolean> = _isLibraryLoading.asStateFlow()

    init {
        InnerTube.authCookie = prefs.getString("google_cookie", "") ?: ""
        val token = SessionToken(app, ComponentName(app, PlayerService::class.java))
        val future = MediaController.Builder(app, token).buildAsync()
        controllerFuture = future
        future.addListener({
            try {
                val c = future.get()
                controller = c
                c.addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(state: Int) {
                        _isBuffering.value = state == Player.STATE_BUFFERING
                        if (state == Player.STATE_ENDED) playNext()
                    }
                    override fun onIsPlayingChanged(playing: Boolean) { _isPlaying.value = playing }
                    override fun onPlayerError(error: PlaybackException) {
                        _isBuffering.value = false; _statusMsg.value = "ExoPlayer: ${error.errorCodeName}"
                    }
                })
            } catch (_: Exception) {}
        }, ContextCompat.getMainExecutor(app))
        refreshHome()
        if (_cloudToken.value.isNotBlank()) refreshCloud()
        else if (InnerTube.authCookie.isNotBlank()) syncGoogleToCloud()
        if (InnerTube.authCookie.isNotBlank()) refreshLibrary()
        viewModelScope.launch {
            while (true) {
                controller?.let { c ->
                    _positionMs.value = c.currentPosition.coerceAtLeast(0L)
                    _durationMs.value = c.duration.coerceAtLeast(0L)
                    _isPlaying.value = c.isPlaying
                }
                delay(500)
            }
        }
    }

    fun onGoogleCookieCaptured(cookie: String) {
        InnerTube.authCookie = cookie
        prefs.edit().putString("google_cookie", cookie).apply()
        syncGoogleToCloud()
        refreshHome()
        refreshLibrary()
    }

    fun syncGoogleToCloud() = viewModelScope.launch {
        if (InnerTube.authCookie.isBlank()) return@launch
        _cloudMsg.value = "Syncing Google & ReTube Cloud..."
        val acc = InnerTube.fetchGoogleAccount()
        if (acc != null) {
            val (tok, prof) = CloudApi.authSync(acc.first, acc.second, acc.third)
            if (!tok.isNullOrBlank()) {
                _cloudToken.value = tok
                prefs.edit().putString("cloud_token", tok).apply()
                _profile.value = prof
                refreshCloud()
                _cloudMsg.value = "Connected as ${acc.first}"
            } else _cloudMsg.value = "Google OK, Cloud sync failed"
        } else _cloudMsg.value = "Google connected (account info unavailable)"
    }

    fun refreshLibrary() = viewModelScope.launch {
        if (InnerTube.authCookie.isBlank()) return@launch
        _isLibraryLoading.value = true
        val ytLiked = InnerTube.fetchLikedSongs()
        if (ytLiked.isNotEmpty()) {
            val merged = (ytLiked + _likedTracks.value).distinctBy { it.id }
            _likedTracks.value = merged; saveList("liked_tracks", merged)
        }
        val pls = InnerTube.fetchLibraryPlaylists()
        if (pls.isNotEmpty()) _playlists.value = pls
        _isLibraryLoading.value = false
    }

    fun openPlaylist(pl: YtPlaylist) = viewModelScope.launch {
        _isLibraryLoading.value = true
        val tracks = InnerTube.fetchPlaylistTracks(pl.id)
        _openedPlaylist.value = pl to tracks
        _isLibraryLoading.value = false
    }

    fun closePlaylist() { _openedPlaylist.value = null }

    fun disconnectGoogle() {
        InnerTube.authCookie = ""
        _cloudToken.value = ""; _profile.value = null; _friends.value = emptyList()
        prefs.edit().remove("google_cookie").remove("cloud_token").apply()
        _cloudMsg.value = "Disconnected"
        refreshHome()
    }

    fun refreshCloud() = viewModelScope.launch {
        val tok = _cloudToken.value
        if (tok.isBlank()) return@launch
        val (prof, fr) = CloudApi.fetchFull(tok)
        if (prof != null) _profile.value = prof
        _friends.value = fr
    }

    fun saveProfileEdits(
        customName: String, tag: String, status: String,
        bio: String? = null, mood: String? = null, banner: String? = null,
        frame: String? = null, stickers: List<BannerSticker>? = null, avatarUrl: String? = null
    ) = viewModelScope.launch {
        val tok = _cloudToken.value; if (tok.isBlank()) return@launch
        val err = CloudApi.updateProfile(tok, customName.trim(), tag.trim(), status.trim(), bio, mood, frame, banner, stickers, avatarUrl)
        _cloudMsg.value = err ?: "Profile saved"
        refreshCloud()
    }

    fun addFriend(tagOrCode: String) = viewModelScope.launch {
        val tok = _cloudToken.value; if (tok.isBlank() || tagOrCode.isBlank()) return@launch
        val err = CloudApi.addFriend(tok, tagOrCode)
        _cloudMsg.value = err ?: "Friend request sent!"
        refreshCloud()
    }

    fun acceptFriend(uid: String) = viewModelScope.launch {
        val tok = _cloudToken.value; if (tok.isBlank()) return@launch
        CloudApi.acceptFriend(tok, uid)
        refreshCloud()
    }

    fun removeFriend(uid: String) = viewModelScope.launch {
        val tok = _cloudToken.value; if (tok.isBlank()) return@launch
        CloudApi.removeFriend(tok, uid)
        refreshCloud()
    }

    fun refreshHome() = viewModelScope.launch {
        val fresh = InnerTube.fetchHome()
        if (fresh.isNotEmpty()) { _homeTracks.value = fresh; saveList("home_cache", fresh) }
    }

    fun search(query: String) {
        if (query.isBlank()) return
        viewModelScope.launch {
            _isSearching.value = true
            _searchResults.value = InnerTube.searchMusic(query.trim())
            _isSearching.value = false
        }
    }

    fun setWaveMood(mood: String) { _waveMood.value = mood }

    fun startMyWave() {
        val mood = _waveMood.value
        if (mood != "Any") {
            viewModelScope.launch {
                val res = InnerTube.searchMusic("$mood music mix")
                if (res.isNotEmpty()) playTrack(res.random(), res)
                else _homeTracks.value.randomOrNull()?.let { playTrack(it, listOf(it)) }
            }
            return
        }
        val seed = _likedTracks.value.randomOrNull() ?: _homeTracks.value.randomOrNull() ?: return
        playTrack(seed, listOf(seed))
    }

    fun playTrack(track: Track, newQueue: List<Track>? = null) {
        if (newQueue != null) {
            _queue.value = newQueue
            _currentIndex.value = newQueue.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
        } else {
            val idx = _queue.value.indexOfFirst { it.id == track.id }
            if (idx >= 0) _currentIndex.value = idx
            else { _queue.value = _queue.value + track; _currentIndex.value = _queue.value.lastIndex }
        }
        _currentTrack.value = track; _isBuffering.value = true; _statusMsg.value = null
        viewModelScope.launch {
            val res = InnerTube.resolveAudioUrl(track.id)
            val url = res.url
            if (url == null) { _isBuffering.value = false; _statusMsg.value = "Stream error: ${res.error}"; return@launch }
            val meta = MediaMetadata.Builder().setTitle(track.title).setArtist(track.artist).setArtworkUri(Uri.parse(track.thumb)).build()
            val item = MediaItem.Builder().setMediaId(track.id).setUri(url).setCustomCacheKey(track.id).setMediaMetadata(meta).build()
            controller?.apply { setMediaItem(item); prepare(); play() }
            if (_cloudToken.value.isNotBlank()) CloudApi.updateProfile(_cloudToken.value, nowPlaying = track)
            if (_queue.value.size - _currentIndex.value <= 3) {
                val existing = _queue.value.map { it.id }.toSet()
                val add = InnerTube.fetchRadio(track.id).filter { it.id !in existing }
                if (add.isNotEmpty()) _queue.value = _queue.value + add
            }
        }
    }

    fun playNext() { val n = _currentIndex.value + 1; if (n in _queue.value.indices) playTrack(_queue.value[n]) }
    fun playPrev() {
        val c = controller
        if (c != null && c.currentPosition > 3500L) { c.seekTo(0L); return }
        val p = _currentIndex.value - 1
        if (p in _queue.value.indices) playTrack(_queue.value[p])
    }
    fun togglePlay() { controller?.let { if (it.isPlaying) it.pause() else it.play() } }
    fun seekTo(ms: Long) { controller?.seekTo(ms); _positionMs.value = ms }
    fun toggleLike(track: Track) {
        val cur = _likedTracks.value
        val upd = if (cur.any { it.id == track.id }) cur.filterNot { it.id == track.id } else listOf(track) + cur
        _likedTracks.value = upd; saveList("liked_tracks", upd)
    }
    fun setTheme(mode: String) { _themeMode.value = mode; prefs.edit().putString("theme_mode", mode).apply() }
    private fun saveList(key: String, list: List<Track>) = prefs.edit().putString(key, json.encodeToString(list)).apply()
    private fun loadList(key: String): List<Track> = try {
        prefs.getString(key, null)?.let { json.decodeFromString<List<Track>>(it) } ?: emptyList()
    } catch (_: Exception) { emptyList() }
    override fun onCleared() { controllerFuture?.let { MediaController.releaseFuture(it) }; super.onCleared() }
}
