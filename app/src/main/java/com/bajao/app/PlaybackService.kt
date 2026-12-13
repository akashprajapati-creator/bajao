package com.bajao.app

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Owns the player. Keeps playing in the background (with lock-screen / notification
 * controls) and keeps the queue topped up with YouTube's suggestions.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private lateinit var player: ExoPlayer
    private lateinit var session: MediaSession
    private val scope = MainScope()

    private val queued = HashSet<String>()      // every id queued this session: never repeat a song
    private val queuedSongs = HashSet<String>() // same, by song name (catches re-uploads)
    private val usedAsSeed = HashSet<String>()  // songs whose suggestions we already pulled
    private var startJob: Job? = null
    private var refillJob: Job? = null
    private var failuresInARow = 0

    override fun onCreate() {
        super.onCreate()
        Yt.init()
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(ProgressiveMediaSource.Factory(YtDataSource.Factory()))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true) // pause when earphones are pulled out
            .setWakeMode(C.WAKE_MODE_NETWORK)  // keep streaming with the screen off
            .build()
        player.addListener(playerListener)

        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, player)
            .setSessionActivity(openApp)
            .setBitmapLoader(CacheBitmapLoader(CoverLoader(this)))
            .setCallback(sessionCallback)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession = session

    override fun onDestroy() {
        scope.cancel()
        session.release()
        player.release()
        super.onDestroy()
    }

    private val sessionCallback = object : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult =
            MediaSession.ConnectionResult.accept(
                MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                    .add(SessionCommand(ACTION_START, Bundle.EMPTY))
                    .add(SessionCommand(ACTION_PLAY_PLAYLIST, Bundle.EMPTY))
                    .build(),
                MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS,
            )

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                ACTION_START -> start(args.getString(EXTRA_LINK).orEmpty())
                ACTION_PLAY_PLAYLIST -> playPlaylist(
                    args.getString(EXTRA_PLAYLIST).orEmpty(),
                    args.getInt(EXTRA_INDEX),
                    args.getBoolean(EXTRA_SHUFFLE),
                )
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    /**
     * Plays a song, then YouTube's suggestions after it. [input] is a YouTube link, or
     * anything else is searched for and the top result is played.
     */
    private fun start(input: String) {
        val query = input.trim()
        if (query.isEmpty()) return
        startJob?.cancel()
        refillJob?.cancel()
        setStatus(null, loading = true)
        startJob = scope.launch {
            try {
                val t0 = SystemClock.elapsedRealtime()
                val id = Yt.videoId(query) ?: withContext(Dispatchers.IO) { Yt.search(query) }
                if (id == null) {
                    setStatus("No results for \"$query\".")
                    return@launch
                }
                // Fetch the suggestions in parallel; the song starts as soon as it is ready.
                val suggestions = async(Dispatchers.IO) { runCatching { Yt.moreAfter(id) } }
                val seed = withContext(Dispatchers.IO) { Yt.song(id) }
                Log.i(TAG, "song ready in ${SystemClock.elapsedRealtime() - t0} ms")

                queued.clear()
                queuedSongs.clear()
                usedAsSeed.clear()
                usedAsSeed += id
                queued += id
                queuedSongs += Yt.songKey(seed.title)
                failuresInARow = 0
                player.setMediaItems(listOf(seed.toMediaItem()))
                player.prepare()
                player.play()
                setStatus(null)

                val next = suggestions.await().getOrElse {
                    Log.w(TAG, "suggestions failed for $id", it)
                    emptyList()
                }
                Log.i(TAG, "${next.size} suggestions ready in ${SystemClock.elapsedRealtime() - t0} ms")
                player.addMediaItems(next.filter(::isNew).map { it.toMediaItem() })
                continueIfEnded()
                prefetchNext()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "start failed for '$query'", e)
                setStatus("Couldn't play: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    private fun playPlaylist(id: String, from: Int, shuffle: Boolean) {
        val songs = Library.get(this, id)?.songs.orEmpty()
        if (songs.isEmpty()) return
        startJob?.cancel()
        refillJob?.cancel()
        val list = if (shuffle) songs.shuffled() else songs
        queued.clear()
        queuedSongs.clear()
        usedAsSeed.clear()
        list.forEach {
            queued += it.id
            queuedSongs += Yt.songKey(it.title)
        }
        failuresInARow = 0
        player.setMediaItems(list.map { it.toMediaItem() }, if (shuffle) 0 else from.coerceIn(list.indices), C.TIME_UNSET)
        player.prepare()
        player.play()
        setStatus(null)
        prefetchNext()
    }

    /** When 3 or fewer songs are left, queue more: suggestions after the newest songs. */
    private fun refillIfLow() {
        if (player.mediaItemCount == 0) return
        if (startJob?.isActive == true || refillJob?.isActive == true) return
        val songsLeft = player.mediaItemCount - 1 - player.currentMediaItemIndex
        if (songsLeft > 3) return

        val seeds = (player.mediaItemCount - 1 downTo maxOf(0, player.mediaItemCount - 6))
            .map { player.getMediaItemAt(it).mediaId }
            .filter { it !in usedAsSeed }
        refillJob = scope.launch {
            for (seed in seeds) {
                usedAsSeed += seed
                val more = try {
                    withContext(Dispatchers.IO) { Yt.moreAfter(seed) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "suggestions failed for $seed", e)
                    continue
                }
                val fresh = more.filter(::isNew)
                if (fresh.isEmpty()) continue

                player.addMediaItems(fresh.map { it.toMediaItem() })
                dropOldHistory()
                continueIfEnded()
                return@launch
            }
        }
    }

    /** True the first time a song (by id and by name) is seen this session. */
    private fun isNew(track: Yt.Track): Boolean =
        queued.add(track.id) and queuedSongs.add(Yt.songKey(track.title))

    /** If the queue had already run dry before new songs arrived, carry on with them. */
    private fun continueIfEnded() {
        if (player.playbackState == Player.STATE_ENDED && player.hasNextMediaItem()) {
            player.seekToNextMediaItem()
            player.prepare()
            player.play()
        }
    }

    /** Keep the last 20 played songs (for the back button), forget older ones. */
    private fun dropOldHistory() {
        val current = player.currentMediaItemIndex
        if (current > 40) player.removeMediaItems(0, current - 20)
    }

    /**
     * Looks up the next song's audio link in advance (about 3 s per song), so pressing
     * Next does not wait for YouTube.
     */
    private fun prefetchNext() {
        if (!player.hasNextMediaItem()) return
        val nextId = player.getMediaItemAt(player.nextMediaItemIndex).mediaId
        scope.launch(Dispatchers.IO) { runCatching { Yt.audio(nextId) } }
    }

    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            refillIfLow()
            prefetchNext()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) refillIfLow()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                failuresInARow = 0
                setStatus(null)
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val song = player.currentMediaItem?.mediaMetadata?.title ?: "?"
            Log.w(TAG, "could not play '$song', skipping", error)
            failuresInARow++
            if (failuresInARow >= 5) {
                setStatus("$failuresInARow songs in a row failed. Check your internet, then press play.")
                player.prepare() // ready for the play button to retry this song
                return
            }
            setStatus("Couldn't play \"$song\", skipping…")
            if (player.hasNextMediaItem()) {
                player.seekToNextMediaItem()
                player.prepare()
                player.play()
            } else {
                refillIfLow()
            }
        }
    }

    private fun setStatus(text: String?, loading: Boolean = false) {
        session.setSessionExtras(
            Bundle().apply {
                putString(EXTRA_STATUS, text)
                putBoolean(EXTRA_LOADING, loading)
            },
        )
    }

    private fun Yt.Track.toMediaItem(): MediaItem =
        MediaItem.Builder()
            .setMediaId(id)
            .setUri("yt:$id")
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(artist)
                    .setArtworkUri(thumbnail?.let(Uri::parse))
                    .setDurationMs(durationSec.takeIf { it > 0 }?.times(1000))
                    .build(),
            )
            .build()

    companion object {
        private const val TAG = "Bajao"
        const val ACTION_START = "com.bajao.app.START"
        const val ACTION_PLAY_PLAYLIST = "com.bajao.app.PLAY_PLAYLIST"
        const val EXTRA_LINK = "link"
        const val EXTRA_PLAYLIST = "playlist"
        const val EXTRA_INDEX = "index"
        const val EXTRA_SHUFFLE = "shuffle"
        const val EXTRA_STATUS = "status"
        const val EXTRA_LOADING = "loading"
    }
}
