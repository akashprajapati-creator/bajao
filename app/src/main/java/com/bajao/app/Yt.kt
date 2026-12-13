package com.bajao.app

import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeStreamLinkHandlerFactory
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

/**
 * Everything that talks to YouTube. Plain JVM code (no Android classes) so it can be
 * exercised from a unit test on the Mac.
 */
object Yt {
    /** Songs longer than this are usually hour-long compilations, not songs: skipped. */
    private const val MAX_SONG_SECONDS = 15 * 60L

    /** YouTube serves audio in ranges; asking for it in pieces avoids throttled long reads. */
    const val CHUNK_BYTES = 2L * 1024 * 1024

    private val POST_BODY = byteArrayOf(0x78, 0)

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    @Volatile private var ready = false

    fun init() {
        if (ready) return
        synchronized(this) {
            if (!ready) {
                NewPipe.init(NewPipeDownloader(http), Localization("en", "IN"), ContentCountry("IN"))
                ready = true
            }
        }
    }

    data class Track(
        val id: String,
        val title: String,
        val artist: String,
        val durationSec: Long,
        val thumbnail: String?,
    )

    /** A playable audio file of one video. [length] is -1 when YouTube did not say. */
    class Audio(val url: String, val length: Long, val userAgent: String, private val expiresAtMs: Long) {
        val requestNumber = AtomicInteger()
        fun expired() = System.currentTimeMillis() > expiresAtMs
    }

    private val audioCache = ConcurrentHashMap<String, Audio>()

    // ---- links --------------------------------------------------------------------------

    /**
     * Video id from a pasted link or a YouTube-app share text ("… https://youtu.be/ID?si=…");
     * null for anything that is not a video link (that gets searched instead).
     */
    fun videoId(input: String): String? {
        val text = input.trim()
        val link = Regex("""(?:https?://)?(?:[\w-]+\.)*(?:youtube\.com|youtu\.be)/\S+""").find(text)?.value
            ?: return null
        val url = if (link.startsWith("http")) link else "https://$link"
        return try {
            YoutubeStreamLinkHandlerFactory.getInstance().getId(url)
        } catch (e: Exception) {
            // The extractor rejects some valid links, e.g. a song copied while a Mix is
            // playing (watch?v=ID&list=RD…).
            Regex("""(?:[?&]v=|youtu\.be/|/shorts/|/embed/|/live/)([A-Za-z0-9_-]{11})""")
                .find(url)?.groupValues?.get(1)
        }
    }

    private fun watchUrl(id: String) = "https://www.youtube.com/watch?v=$id"

    /**
     * Top result for a typed search, e.g. "kesariya". YouTube Music songs first (clean audio
     * versions), then normal YouTube videos.
     */
    fun search(query: String): String? {
        val yt = ServiceList.YouTube
        for (filter in listOf(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS, YoutubeSearchQueryHandlerFactory.VIDEOS)) {
            val results = runCatching {
                SearchInfo.getInfo(yt, yt.searchQHFactory.fromQuery(query, listOf(filter), ""))
            }.getOrNull() ?: continue
            val top = results.relatedItems.filterIsInstance<StreamInfoItem>().firstNotNullOfOrNull { it.toTrack() }
            if (top != null) return top.id
        }
        return null
    }

    fun searchSongs(query: String): List<Track> = searchList(query, YoutubeSearchQueryHandlerFactory.MUSIC_SONGS)

    fun searchVideos(query: String): List<Track> = searchList(query, YoutubeSearchQueryHandlerFactory.VIDEOS)

    private fun searchList(query: String, filter: String): List<Track> {
        val yt = ServiceList.YouTube
        val results = SearchInfo.getInfo(yt, yt.searchQHFactory.fromQuery(query, listOf(filter), ""))
        return results.relatedItems.filterIsInstance<StreamInfoItem>().mapNotNull { it.toTrack() }
    }

    fun watchLink(id: String) = watchUrl(id)

    /**
     * Same key for different uploads of one song, so "Shape of You (Official Video)" and
     * "Shape of You (Lyrics)" do not both play.
     */
    fun songKey(title: String): String = title.lowercase()
        .substringBefore('|')
        .replace(Regex("""[(\[].*?[)\]]"""), " ")
        .replace(Regex("""\b(ft|feat|featuring)\b.*"""), " ")
        .replace(Regex("""\b(official|music|video|lyrics?|lyrical|audio|full|song|hd|4k|remastered)\b"""), " ")
        .replace(Regex("""[^\p{L}\p{N}]+"""), " ")
        .trim()

    // ---- what to play next --------------------------------------------------------------

    /** The linked song itself; also caches its audio link so playback can start at once. */
    fun song(id: String): Track {
        val info = streamInfo(id)
        runCatching { audioCache[id] = pickAudio(id, info) }
        return Track(id, info.name, info.uploaderName.orEmpty(), info.duration, thumbnail(id))
    }

    /**
     * What YouTube would autoplay after [id]: its "Mix" (the RD<id> playlist), or the
     * "Up next" sidebar when there is no Mix.
     */
    fun moreAfter(id: String): List<Track> {
        val fromMix = runCatching { mix(id) }.getOrDefault(emptyList()).filter(::fits)
        return fromMix.ifEmpty { related(streamInfo(id)) }
    }

    private fun mix(id: String): List<Track> {
        val info = PlaylistInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$id&list=RD$id")
        return info.relatedItems.mapNotNull { it.toTrack() }
    }

    private fun related(info: StreamInfo): List<Track> =
        info.relatedItems.filterIsInstance<StreamInfoItem>().mapNotNull { it.toTrack() }.filter(::fits)

    private fun fits(t: Track) = t.durationSec <= MAX_SONG_SECONDS

    private fun StreamInfoItem.toTrack(): Track? {
        if (streamType == StreamType.LIVE_STREAM || streamType == StreamType.AUDIO_LIVE_STREAM) return null
        val id = videoId(url) ?: return null
        return Track(id, name, uploaderName.orEmpty(), duration, thumbnail(id))
    }

    // maxres is blank for YouTube Music songs; hqdefault always exists.
    fun thumbnail(id: String) = "https://i.ytimg.com/vi/$id/hqdefault.jpg"

    fun listThumbnail(id: String) = "https://i.ytimg.com/vi/$id/mqdefault.jpg"

    // ---- the audio itself ---------------------------------------------------------------

    /** Playable audio for [id], cached until YouTube's link expires. */
    fun audio(id: String, fresh: Boolean = false): Audio {
        if (!fresh) audioCache[id]?.takeUnless { it.expired() }?.let { return it }
        return pickAudio(id, streamInfo(id)).also { audioCache[id] = it }
    }

    private fun streamInfo(id: String): StreamInfo = try {
        StreamInfo.getInfo(ServiceList.YouTube, watchUrl(id))
    } catch (e: ExtractionException) {
        // Unavailable, private, age-restricted…: retrying will not help, so say "not found".
        throw FileNotFoundException("$id: ${e.message}").apply { initCause(e) }
    }

    private fun pickAudio(id: String, info: StreamInfo): Audio {
        val direct = info.audioStreams.filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.isUrl }
        // Prefer the original track over auto-dubbed ones, and AAC (m4a) over opus.
        val original = direct.filter { it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL }
            .ifEmpty { direct }
        val best = original.filter { it.format == MediaFormat.M4A }.maxByOrNull { maxOf(it.averageBitrate, it.bitrate) }
            ?: original.maxByOrNull { maxOf(it.averageBitrate, it.bitrate) }
            ?: throw FileNotFoundException("$id: no direct audio stream")

        val url = best.content
        val length = queryParam(url, "clen")?.toLongOrNull()
            ?: best.itagItem?.contentLength?.takeIf { it > 0 }
            ?: -1L
        val expiresAt = queryParam(url, "expire")?.toLongOrNull()?.let { it * 1000 - 10 * 60_000 }
            ?: (System.currentTimeMillis() + 60 * 60_000)
        val userAgent = if (YoutubeParsingHelper.isVisionOsStreamingUrl(url)) {
            YoutubeParsingHelper.getVisionOsUserAgent(null)
        } else {
            NewPipeDownloader.USER_AGENT
        }
        return Audio(url, length, userAgent, expiresAt)
    }

    /**
     * Opens bytes [from]..[toInclusive] of [audio] (toInclusive = -1 means "to the end").
     * YouTube's own clients put the range in the URL and POST a tiny body; doing the same
     * avoids 403s.
     */
    fun openRange(audio: Audio, from: Long, toInclusive: Long): okhttp3.Response {
        val range = if (toInclusive >= 0) "$from-$toInclusive" else "$from-"
        val url = audio.url + "&rn=" + audio.requestNumber.getAndIncrement() + "&range=" + range
        val builder = okhttp3.Request.Builder()
            .url(url)
            .post(POST_BODY.toRequestBody())
            .header("User-Agent", audio.userAgent)
        if (YoutubeParsingHelper.isWebStreamingUrl(url)) {
            builder.header("Origin", "https://www.youtube.com").header("Referer", "https://www.youtube.com/")
        }
        return http.newCall(builder.build()).execute()
    }

    private fun queryParam(url: String, name: String): String? =
        Regex("[?&]$name=([^&]*)").find(url)?.groupValues?.get(1)

    class HttpStatusException(val code: Int, id: String) : IOException("YouTube HTTP $code for $id")
}
