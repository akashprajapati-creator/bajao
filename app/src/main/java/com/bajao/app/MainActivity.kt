package com.bajao.app

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.FutureCallback
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(UnstableApi::class)
class MainActivity : Activity() {

    private lateinit var link: EditText
    private lateinit var status: TextView

    private lateinit var homeEmpty: View
    private lateinit var playFavorites: View
    private lateinit var upNext: ListView
    private lateinit var upNextAdapter: TrackAdapter
    private lateinit var art: ImageView
    private lateinit var title: TextView
    private lateinit var artist: TextView
    private lateinit var favorite: ImageButton
    private lateinit var seek: SeekBar
    private lateinit var elapsed: TextView
    private lateinit var duration: TextView
    private lateinit var playPause: ImageButton
    private lateinit var upNextLabel: View

    private lateinit var searchResults: ListView
    private lateinit var searchAdapter: TrackAdapter
    private lateinit var searchTitle: TextView
    private lateinit var searchLoading: View
    private lateinit var searchLoadingText: TextView
    private lateinit var songLoadingView: View
    private lateinit var songLoadingName: TextView

    private lateinit var library: ListView
    private lateinit var libraryAdapter: PlaylistAdapter

    private lateinit var playlist: ListView
    private lateinit var playlistAdapter: TrackAdapter
    private lateinit var playlistName: TextView
    private lateinit var playlistCount: TextView
    private lateinit var playlistActions: View
    private lateinit var playlistEmpty: TextView
    private lateinit var playlistMenu: View

    private lateinit var mini: View
    private lateinit var miniThumb: ImageView
    private lateinit var miniTitle: TextView
    private lateinit var miniArtist: TextView
    private lateinit var miniPlay: ImageButton
    private lateinit var tabHome: TextView
    private lateinit var updateBanner: View
    private lateinit var updateTitle: TextView
    private lateinit var updateDetail: TextView
    private lateinit var updateButton: View
    private var update: Updater.Update? = null
    private var updating = false
    private lateinit var tabLibrary: TextView

    private enum class Page { HOME, SEARCH, LIBRARY, PLAYLIST }

    private var page = Page.HOME
    private var openPlaylistId: String? = null
    private var backRegistered = false
    private val goBack by lazy { OnBackInvokedCallback { back() } }

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var pendingLink: String? = null
    private var userSeeking = false
    private var songLoading = false
    private var searching = false
    private var searchJob: Job? = null
    private val scope = MainScope()

    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        link = findViewById(R.id.link)
        status = findViewById(R.id.status)
        setUpHome()
        setUpSearch()
        setUpLibrary()
        setUpPlaylist()
        setUpBottom()
        setUpUpdate()

        findViewById<View>(R.id.go).setOnClickListener { handleInput(link.text.toString()) }
        link.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                handleInput(link.text.toString())
                true
            } else {
                false
            }
        }

        show(Page.HOME)
        if (intent?.action == Updater.ACTION_INSTALL_STATUS) handleInstallStatus(intent)
        sharedLink(intent)?.let {
            link.setText(it)
            handleInput(it)
        }
    }

    private fun setUpUpdate() {
        updateBanner = findViewById(R.id.update_banner)
        updateTitle = findViewById(R.id.update_title)
        updateDetail = findViewById(R.id.update_detail)
        updateButton = findViewById(R.id.update_button)
        updateButton.setOnClickListener { installUpdate() }
    }

    private fun checkForUpdate() {
        if (updating) return
        scope.launch {
            val found = withContext(Dispatchers.IO) { runCatching { Updater.check(this@MainActivity) }.getOrNull() }
            update = found
            if (found == null) {
                updateBanner.visibility = View.GONE
                return@launch
            }
            updateTitle.setText(R.string.update_available)
            updateDetail.text = "Version ${found.version}"
            updateButton.visibility = View.VISIBLE
            updateBanner.visibility = View.VISIBLE
        }
    }

    private fun installUpdate() {
        val found = update ?: return
        if (!packageManager.canRequestPackageInstalls()) {
            updateDetail.text = "Allow Bajao to install apps, then come back and tap Update"
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        updating = true
        updateButton.visibility = View.GONE
        updateTitle.text = "Downloading update…"
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val apk = Updater.download(this@MainActivity, found) { percent ->
                        runOnUiThread { updateDetail.text = "$percent%" }
                    }
                    Updater.install(this@MainActivity, apk)
                }
                updateTitle.text = "Installing…"
                updateDetail.text = "Confirm on the next screen"
            } catch (e: Exception) {
                updateFailed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private fun updateFailed(reason: String) {
        updating = false
        updateTitle.text = "Update failed"
        updateDetail.text = reason
        updateButton.visibility = View.VISIBLE
    }

    private fun handleInstallStatus(intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?.let(::startActivity)
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            else -> updateFailed(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Not installed")
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun setUpSearch() {
        searchResults = findViewById(R.id.search_results)
        searchTitle = layoutInflater.inflate(R.layout.search_header, searchResults, false) as TextView
        searchResults.addHeaderView(searchTitle, null, false)
        searchAdapter = TrackAdapter(this, ::showSongMenu)
        searchResults.adapter = searchAdapter
        searchResults.setOnItemClickListener { _, _, position, _ ->
            val track = searchAdapter.getItem(position - searchResults.headerViewsCount)
            startRadio(Yt.watchLink(track.id), track.title)
        }
        searchLoading = findViewById(R.id.search_loading)
        searchLoadingText = findViewById(R.id.search_loading_text)
        findViewById<Equalizer>(R.id.search_equalizer).setBarColor(getColor(R.color.icon_bg))
        songLoadingView = findViewById(R.id.song_loading)
        songLoadingName = findViewById(R.id.song_loading_name)
        ObjectAnimator.ofFloat(findViewById(R.id.skeletons), View.ALPHA, 1f, 0.35f).apply {
            duration = 800
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }
    }

    private fun setUpHome() {
        homeEmpty = findViewById(R.id.home_empty)
        playFavorites = findViewById(R.id.play_favorites)
        playFavorites.setOnClickListener { playPlaylist(Library.FAVORITES, 0, shuffle = false) }

        upNext = findViewById(R.id.up_next)
        val header = layoutInflater.inflate(R.layout.now_playing, upNext, false)
        upNext.addHeaderView(header, null, false)
        upNextAdapter = TrackAdapter(this, ::showSongMenu)
        upNext.adapter = upNextAdapter
        upNext.setOnItemClickListener { _, _, position, _ ->
            val i = position - upNext.headerViewsCount
            controller?.run {
                seekToDefaultPosition(currentMediaItemIndex + 1 + i)
                play()
            }
        }

        art = header.findViewById(R.id.art)
        art.roundCorners(16f)
        title = header.findViewById(R.id.title)
        artist = header.findViewById(R.id.artist)
        favorite = header.findViewById(R.id.favorite)
        seek = header.findViewById(R.id.seek)
        elapsed = header.findViewById(R.id.elapsed)
        duration = header.findViewById(R.id.duration)
        playPause = header.findViewById(R.id.play_pause)
        upNextLabel = header.findViewById(R.id.up_next_label)

        favorite.setOnClickListener { currentTrack()?.let(::toggleFavorite) }
        header.findViewById<View>(R.id.add_to_playlist).setOnClickListener { currentTrack()?.let(::addToPlaylist) }
        header.findViewById<View>(R.id.prev).setOnClickListener { controller?.seekToPrevious() }
        header.findViewById<View>(R.id.next).setOnClickListener { controller?.seekToNext() }
        playPause.setOnClickListener { togglePlay() }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) elapsed.text = formatTime(progress / 1000L)
            }
            override fun onStartTrackingTouch(bar: SeekBar) { userSeeking = true }
            override fun onStopTrackingTouch(bar: SeekBar) {
                userSeeking = false
                controller?.seekTo(bar.progress.toLong())
            }
        })
    }

    private fun setUpLibrary() {
        library = findViewById(R.id.library)
        val header = layoutInflater.inflate(R.layout.library_header, library, false)
        library.addHeaderView(header, null, false)
        libraryAdapter = PlaylistAdapter(this)
        library.adapter = libraryAdapter
        library.setOnItemClickListener { _, _, position, _ ->
            openPlaylistId = libraryAdapter.getItem(position - library.headerViewsCount).id
            show(Page.PLAYLIST)
        }
        header.findViewById<View>(R.id.new_playlist).setOnClickListener {
            askName(getString(R.string.new_playlist), "", "Create") { Library.create(this, it); refresh() }
        }
    }

    private fun setUpPlaylist() {
        playlist = findViewById(R.id.playlist)
        val header = layoutInflater.inflate(R.layout.playlist_header, playlist, false)
        playlist.addHeaderView(header, null, false)
        playlistAdapter = TrackAdapter(this, ::showSongMenu)
        playlist.adapter = playlistAdapter
        playlist.setOnItemClickListener { _, _, position, _ ->
            openPlaylistId?.let { playPlaylist(it, position - playlist.headerViewsCount, shuffle = false) }
        }
        playlistName = header.findViewById(R.id.playlist_name)
        playlistCount = header.findViewById(R.id.playlist_count)
        playlistActions = header.findViewById(R.id.playlist_actions)
        playlistEmpty = header.findViewById(R.id.playlist_empty)
        playlistMenu = header.findViewById(R.id.playlist_menu)
        header.findViewById<View>(R.id.back).setOnClickListener { back() }
        header.findViewById<View>(R.id.play_all).setOnClickListener {
            openPlaylistId?.let { playPlaylist(it, 0, shuffle = false) }
        }
        header.findViewById<View>(R.id.shuffle).setOnClickListener {
            openPlaylistId?.let { playPlaylist(it, 0, shuffle = true) }
        }
        playlistMenu.setOnClickListener { showPlaylistMenu(it) }
    }

    private fun setUpBottom() {
        mini = findViewById(R.id.mini)
        miniThumb = findViewById(R.id.mini_thumb)
        miniThumb.roundCorners(6f)
        miniTitle = findViewById(R.id.mini_title)
        miniArtist = findViewById(R.id.mini_artist)
        miniPlay = findViewById(R.id.mini_play)
        miniPlay.setOnClickListener { togglePlay() }
        mini.setOnClickListener { show(Page.HOME) }

        tabHome = findViewById(R.id.tab_home)
        tabLibrary = findViewById(R.id.tab_library)
        tabHome.setOnClickListener { show(Page.HOME) }
        tabLibrary.setOnClickListener { show(Page.LIBRARY) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Updater.ACTION_INSTALL_STATUS) {
            handleInstallStatus(intent)
            return
        }
        sharedLink(intent)?.let {
            link.setText(it)
            handleInput(it)
        }
    }

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token)
            .setListener(object : MediaController.Listener {
                override fun onExtrasChanged(controller: MediaController, extras: Bundle) = showStatus(extras)
            })
            .buildAsync()
        controllerFuture = future
        Futures.addCallback(future, object : FutureCallback<MediaController> {
            override fun onSuccess(c: MediaController) {
                controller = c
                c.addListener(playerListener)
                showStatus(c.sessionExtras)
                pendingLink?.let {
                    pendingLink = null
                    startRadio(it, songLoadingName.text.toString())
                }
            }
            override fun onFailure(t: Throwable) = showStatus("Couldn't connect to the player: ${t.message}")
        }, mainExecutor)
        handler.post(tick)
        checkForUpdate()
    }

    override fun onStop() {
        handler.removeCallbacks(tick)
        controller?.removeListener(playerListener)
        controller = null
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        super.onStop()
    }

    @Deprecated("Used below Android 13 only")
    override fun onBackPressed() {
        if (page == Page.HOME) super.onBackPressed() else back()
    }

    private fun back() {
        show(if (page == Page.PLAYLIST) Page.LIBRARY else Page.HOME)
    }

    private fun show(p: Page) {
        page = p
        if (p != Page.HOME) hideKeyboard()
        library.visibility = if (p == Page.LIBRARY) View.VISIBLE else View.GONE
        playlist.visibility = if (p == Page.PLAYLIST) View.VISIBLE else View.GONE
        if (p == Page.PLAYLIST) playlist.setSelection(0)
        val onLibrary = p == Page.LIBRARY || p == Page.PLAYLIST
        styleTab(tabHome, !onLibrary)
        styleTab(tabLibrary, onLibrary)

        if (Build.VERSION.SDK_INT >= 33) {
            val wantBack = p != Page.HOME
            if (wantBack && !backRegistered) {
                onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, goBack)
            } else if (!wantBack && backRegistered) {
                onBackInvokedDispatcher.unregisterOnBackInvokedCallback(goBack)
            }
            backRegistered = wantBack
        }
        refresh()
    }

    private fun styleTab(tab: TextView, selected: Boolean) {
        val color = getColor(if (selected) R.color.text else R.color.muted)
        tab.setTextColor(color)
        tab.compoundDrawableTintList = ColorStateList.valueOf(if (selected) getColor(R.color.icon_bg) else color)
        tab.setTypeface(null, if (selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
    }

    private fun handleInput(text: String) {
        if (text.isBlank()) {
            showStatus("Type a song name or paste a YouTube link.")
            return
        }
        if (Yt.videoId(text) != null) startRadio(text, "From your YouTube link") else search(text.trim())
    }

    private fun search(query: String) {
        hideKeyboard()
        showStatus(null)
        searchJob?.cancel()
        searching = true
        searchAdapter.setItems(emptyList())
        searchLoadingText.text = "Searching \"$query\"…"
        show(Page.SEARCH)
        searchJob = scope.launch {
            val songs = async(Dispatchers.IO) { runCatching { Yt.searchSongs(query) }.getOrDefault(emptyList()) }
            val videos = async(Dispatchers.IO) { runCatching { Yt.searchVideos(query) }.getOrDefault(emptyList()) }
            val results = (songs.await() + videos.await()).distinctBy { it.id }
            searching = false
            searchTitle.text = if (results.isEmpty()) "No results for \"$query\"" else "Results for \"$query\""
            searchAdapter.setItems(results)
            searchResults.setSelection(0)
            refresh()
        }
    }

    private fun startRadio(text: String, label: String) {
        songLoadingName.text = label
        hideKeyboard()
        searchJob?.cancel()
        searching = false
        songLoading = true
        show(Page.HOME)
        val c = controller
        if (c == null) {
            pendingLink = text
            return
        }
        c.sendCustomCommand(
            SessionCommand(PlaybackService.ACTION_START, Bundle.EMPTY),
            Bundle().apply { putString(PlaybackService.EXTRA_LINK, text) },
        )
    }

    private fun playPlaylist(id: String, index: Int, shuffle: Boolean) {
        val c = controller ?: return
        c.sendCustomCommand(
            SessionCommand(PlaybackService.ACTION_PLAY_PLAYLIST, Bundle.EMPTY),
            Bundle().apply {
                putString(PlaybackService.EXTRA_PLAYLIST, id)
                putInt(PlaybackService.EXTRA_INDEX, index)
                putBoolean(PlaybackService.EXTRA_SHUFFLE, shuffle)
            },
        )
        show(Page.HOME)
    }

    private fun togglePlay() {
        val c = controller ?: return
        if (c.playWhenReady && c.playbackState != Player.STATE_ENDED) {
            c.pause()
        } else {
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            c.play()
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = refresh()
    }

    private val tick = object : Runnable {
        override fun run() {
            updateProgress()
            handler.postDelayed(this, 500)
        }
    }

    private fun refresh() {
        val c = controller
        val item = c?.currentMediaItem
        val playIcon = if (c != null && c.playWhenReady && c.playbackState != Player.STATE_ENDED) {
            R.drawable.ic_pause
        } else {
            R.drawable.ic_play
        }
        val playlists = Library.all(this)
        val onHome = page == Page.HOME
        val onSearch = page == Page.SEARCH
        val busy = (onSearch && searching) || (onHome && songLoading)

        searchLoading.visibility = if (onSearch && searching) View.VISIBLE else View.GONE
        songLoadingView.visibility = if (onHome && songLoading) View.VISIBLE else View.GONE
        searchResults.visibility = if (onSearch && !searching) View.VISIBLE else View.GONE
        homeEmpty.visibility = if (onHome && !busy && item == null) View.VISIBLE else View.GONE
        playFavorites.visibility = if (playlists.first().songs.isEmpty()) View.GONE else View.VISIBLE
        upNext.visibility = if (onHome && !busy && item != null) View.VISIBLE else View.GONE
        if (c != null && item != null) {
            val track = item.toTrack()
            title.text = track.title
            artist.text = track.artist
            playPause.setImageResource(playIcon)
            showFavorite(Library.isFavorite(this, track.id))
            Thumbs.show(art, track.thumbnail)
            val songs = (c.currentMediaItemIndex + 1 until c.mediaItemCount).map { c.getMediaItemAt(it).toTrack() }
            upNextAdapter.setItems(songs)
            upNextLabel.visibility = if (songs.isEmpty()) View.GONE else View.VISIBLE

            miniTitle.text = track.title
            miniArtist.text = track.artist
            miniPlay.setImageResource(playIcon)
            Thumbs.show(miniThumb, Yt.listThumbnail(track.id))
        }
        mini.visibility = if (!onHome && item != null) View.VISIBLE else View.GONE

        libraryAdapter.setItems(playlists)

        val open = openPlaylistId?.let { id -> playlists.find { it.id == id } }
        if (open == null && page == Page.PLAYLIST) {
            show(Page.LIBRARY)
            return
        }
        if (open != null) {
            playlistName.text = open.name
            playlistCount.text = songCount(open.songs.size)
            playlistActions.visibility = if (open.songs.isEmpty()) View.GONE else View.VISIBLE
            playlistEmpty.visibility = if (open.songs.isEmpty()) View.VISIBLE else View.GONE
            playlistEmpty.setText(if (open.isFavorites) R.string.favorites_empty else R.string.playlist_empty)
            playlistMenu.visibility = if (open.isFavorites) View.INVISIBLE else View.VISIBLE
            playlistAdapter.setItems(open.songs)
        }
        updateProgress()
    }

    private fun showFavorite(isFavorite: Boolean) {
        favorite.setImageResource(if (isFavorite) R.drawable.ic_heart else R.drawable.ic_heart_outline)
        favorite.imageTintList = ColorStateList.valueOf(getColor(if (isFavorite) R.color.icon_bg else R.color.text))
    }

    private fun updateProgress() {
        val c = controller ?: return
        val total = c.duration.takeIf { it > 0 } ?: 0L
        seek.max = total.toInt()
        duration.text = formatTime(total / 1000)
        if (!userSeeking) {
            seek.progress = c.currentPosition.toInt()
            elapsed.text = formatTime(c.currentPosition / 1000)
        }
    }

    private fun currentTrack(): Yt.Track? {
        val c = controller ?: return null
        val track = c.currentMediaItem?.toTrack() ?: return null
        return if (track.durationSec > 0 || c.duration <= 0) track else track.copy(durationSec = c.duration / 1000)
    }

    private fun MediaItem.toTrack(): Yt.Track {
        val m = mediaMetadata
        return Yt.Track(
            mediaId,
            m.title?.toString().orEmpty(),
            m.artist?.toString().orEmpty(),
            (m.durationMs ?: 0L) / 1000,
            m.artworkUri?.toString() ?: Yt.thumbnail(mediaId),
        )
    }

    private fun toggleFavorite(track: Yt.Track) {
        val added = Library.toggleFavorite(this, track)
        toast(if (added) "Added to Favorites" else "Removed from Favorites")
        refresh()
    }

    private fun playlistLabel(p: Library.Playlist, songId: String) =
        if (Library.contains(this, p.id, songId)) "${p.name}  ✓" else p.name

    private fun addTo(p: Library.Playlist, track: Yt.Track) {
        toast(if (Library.add(this, p.id, track)) "Added to ${p.name}" else "Already in ${p.name}")
        refresh()
    }

    private fun addToNewPlaylist(track: Yt.Track) {
        askName(getString(R.string.new_playlist), "", "Create") { name ->
            addTo(Library.create(this, name), track)
        }
    }

    private fun addToPlaylist(track: Yt.Track) {
        val playlists = Library.all(this).filterNot { it.isFavorites }
        val labels = arrayOf("+  ${getString(R.string.new_playlist)}") +
            playlists.map { playlistLabel(it, track.id) }
        AlertDialog.Builder(this, R.style.DialogTheme)
            .setTitle(R.string.add_to_playlist)
            .setItems(labels) { _, which ->
                if (which == 0) addToNewPlaylist(track) else addTo(playlists[which - 1], track)
            }
            .show()
    }

    private fun showSongMenu(anchor: View, track: Yt.Track) {
        val inPlaylist = page == Page.PLAYLIST
        val open = openPlaylistId?.let { Library.get(this, it) }
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 1, 0, if (Library.isFavorite(this, track.id)) "Remove from Favorites" else "Add to Favorites")
        menu.menu.add(0, 2, 1, getString(R.string.add_to_playlist))
        if (inPlaylist && open != null && !open.isFavorites) menu.menu.add(0, 3, 2, "Remove from ${open.name}")
        menu.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> toggleFavorite(track)
                2 -> addToPlaylist(track)
                3 -> if (open != null) {
                    Library.remove(this, open.id, track.id)
                    toast("Removed from ${open.name}")
                    refresh()
                }
            }
            true
        }
        menu.show()
    }

    private fun showPlaylistMenu(anchor: View) {
        val open = openPlaylistId?.let { Library.get(this, it) } ?: return
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 1, 0, "Rename")
        menu.menu.add(0, 2, 1, "Delete playlist")
        menu.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> askName("Rename playlist", open.name, "Save") { name ->
                    Library.rename(this, open.id, name)
                    refresh()
                }
                2 -> AlertDialog.Builder(this, R.style.DialogTheme)
                    .setTitle("Delete \"${open.name}\"?")
                    .setMessage("The songs stay on YouTube; only this playlist goes.")
                    .setPositiveButton("Delete") { _, _ ->
                        Library.delete(this, open.id)
                        show(Page.LIBRARY)
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
            true
        }
        menu.show()
    }

    private fun askName(dialogTitle: String, initial: String, action: String, onName: (String) -> Unit) {
        val input = EditText(this).apply {
            setText(initial)
            setSelection(initial.length)
            hint = "Playlist name"
            setSingleLine()
        }
        val box = FrameLayout(this).apply {
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }
        val dialog = AlertDialog.Builder(this, R.style.DialogTheme)
            .setTitle(dialogTitle)
            .setView(box)
            .setPositiveButton(action) { _, _ ->
                input.text.toString().trim().takeIf { it.isNotEmpty() }?.let(onName)
            }
            .setNegativeButton("Cancel", null)
            .create()
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
        input.requestFocus()
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    private fun showStatus(extras: Bundle) {
        songLoading = extras.getBoolean(PlaybackService.EXTRA_LOADING)
        showStatus(extras.getString(PlaybackService.EXTRA_STATUS))
        refresh()
    }

    private fun showStatus(text: String?) {
        status.text = text
        status.visibility = if (text.isNullOrEmpty()) View.GONE else View.VISIBLE
    }

    private fun hideKeyboard() {
        link.clearFocus()
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(link.windowToken, 0)
    }

    private fun sharedLink(intent: Intent?): String? = when (intent?.action) {
        Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
        else -> null
    }
}
