package com.bajao.app

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ListView
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.FutureCallback
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

@OptIn(UnstableApi::class)
class MainActivity : Activity() {

    private lateinit var link: EditText
    private lateinit var status: TextView
    private lateinit var art: ImageView
    private lateinit var title: TextView
    private lateinit var artist: TextView
    private lateinit var seek: SeekBar
    private lateinit var elapsed: TextView
    private lateinit var duration: TextView
    private lateinit var playPause: ImageButton
    private lateinit var upNextLabel: TextView
    private lateinit var upNext: ListView
    private lateinit var upNextAdapter: ArrayAdapter<String>

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var pendingLink: String? = null   // link that arrived before the player connected
    private var shownArtwork: Uri? = null
    private var userSeeking = false

    private val handler = Handler(Looper.getMainLooper())
    private val bitmapLoader by lazy { DataSourceBitmapLoader.Builder(this).build() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        link = findViewById(R.id.link)
        status = findViewById(R.id.status)
        art = findViewById(R.id.art)
        title = findViewById(R.id.title)
        artist = findViewById(R.id.artist)
        seek = findViewById(R.id.seek)
        elapsed = findViewById(R.id.elapsed)
        duration = findViewById(R.id.duration)
        playPause = findViewById(R.id.play_pause)
        upNextLabel = findViewById(R.id.up_next_label)
        upNext = findViewById(R.id.up_next)

        upNextAdapter = ArrayAdapter(this, R.layout.item_song, R.id.song, ArrayList())
        upNext.adapter = upNextAdapter
        upNext.setOnItemClickListener { _, _, position, _ ->
            controller?.run {
                seekToDefaultPosition(currentMediaItemIndex + 1 + position)
                play()
            }
        }

        findViewById<View>(R.id.go).setOnClickListener { startRadio(link.text.toString()) }
        link.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                startRadio(link.text.toString())
                true
            } else {
                false
            }
        }
        findViewById<View>(R.id.prev).setOnClickListener { controller?.seekToPrevious() }
        findViewById<View>(R.id.next).setOnClickListener { controller?.seekToNext() }
        playPause.setOnClickListener {
            val c = controller ?: return@setOnClickListener
            if (c.playWhenReady && c.playbackState != Player.STATE_ENDED) {
                c.pause()
            } else {
                if (c.playbackState == Player.STATE_IDLE) c.prepare()
                c.play()
            }
        }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) elapsed.text = formatTime(progress.toLong())
            }
            override fun onStartTrackingTouch(bar: SeekBar) { userSeeking = true }
            override fun onStopTrackingTouch(bar: SeekBar) {
                userSeeking = false
                controller?.seekTo(bar.progress.toLong())
            }
        })

        sharedLink(intent)?.let {
            link.setText(it)
            pendingLink = it
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        sharedLink(intent)?.let {
            link.setText(it)
            startRadio(it)
        }
    }

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token)
            .setListener(object : MediaController.Listener {
                override fun onExtrasChanged(controller: MediaController, extras: Bundle) {
                    showStatus(extras.getString(PlaybackService.EXTRA_STATUS))
                }
            })
            .buildAsync()
        controllerFuture = future
        Futures.addCallback(future, object : FutureCallback<MediaController> {
            override fun onSuccess(c: MediaController) {
                controller = c
                c.addListener(playerListener)
                showStatus(c.sessionExtras.getString(PlaybackService.EXTRA_STATUS))
                refresh()
                pendingLink?.let {
                    pendingLink = null
                    startRadio(it)
                }
            }
            override fun onFailure(t: Throwable) = showStatus("Couldn't connect to the player: ${t.message}")
        }, mainExecutor)
        handler.post(tick)
    }

    override fun onStop() {
        handler.removeCallbacks(tick)
        controller?.removeListener(playerListener)
        controller = null
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        super.onStop()
    }

    private fun startRadio(text: String) {
        if (text.isBlank()) {
            showStatus("Type a song name or paste a YouTube link.")
            return
        }
        hideKeyboard()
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
        val c = controller ?: return
        val item = c.currentMediaItem
        title.text = item?.mediaMetadata?.title ?: getString(R.string.nothing_playing)
        artist.text = item?.mediaMetadata?.artist ?: ""
        playPause.setImageResource(
            if (c.playWhenReady && c.playbackState != Player.STATE_ENDED) {
                android.R.drawable.ic_media_pause
            } else {
                android.R.drawable.ic_media_play
            },
        )
        showArtwork(item?.mediaMetadata?.artworkUri)

        val songs = ArrayList<String>()
        for (i in c.currentMediaItemIndex + 1 until c.mediaItemCount) {
            val m = c.getMediaItemAt(i).mediaMetadata
            songs += "${m.title}\n${m.artist}"
        }
        upNextAdapter.clear()
        upNextAdapter.addAll(songs)
        upNextLabel.visibility = if (songs.isEmpty()) View.GONE else View.VISIBLE
        updateProgress()
    }

    private fun updateProgress() {
        val c = controller ?: return
        val total = c.duration.takeIf { it > 0 } ?: 0L
        seek.max = total.toInt()
        duration.text = formatTime(total)
        if (!userSeeking) {
            seek.progress = c.currentPosition.toInt()
            elapsed.text = formatTime(c.currentPosition)
        }
    }

    private fun showArtwork(uri: Uri?) {
        if (uri == shownArtwork) return
        shownArtwork = uri
        art.setImageDrawable(null) // the placeholder (view background) shows until the photo loads
        if (uri == null) return
        Futures.addCallback(bitmapLoader.loadBitmap(uri), object : FutureCallback<Bitmap> {
            override fun onSuccess(bitmap: Bitmap) {
                if (uri == shownArtwork) art.setImageBitmap(bitmap)
            }
            override fun onFailure(t: Throwable) = Unit // keep the placeholder
        }, mainExecutor)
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

    private fun formatTime(ms: Long): String {
        val s = ms / 1000
        return "%d:%02d".format(s / 60, s % 60)
    }
}
