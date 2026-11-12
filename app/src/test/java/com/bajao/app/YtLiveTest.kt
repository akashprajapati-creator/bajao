package com.bajao.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Hits real YouTube, so it only runs with BAJAO_LIVE=1:
 *   BAJAO_LIVE=1 ./gradlew :app:testDebugUnitTest
 * Run it when songs stop playing, to see whether YouTube changed something.
 */
class YtLiveTest {

    @Test
    fun linkParsing() {
        assertEquals("kJQP7kiw5Fk", Yt.videoId("https://youtu.be/kJQP7kiw5Fk?si=abc123"))
        assertEquals("kJQP7kiw5Fk", Yt.videoId("Watch this https://youtu.be/kJQP7kiw5Fk?si=x on YouTube"))
        assertEquals("kJQP7kiw5Fk", Yt.videoId("https://music.youtube.com/watch?v=kJQP7kiw5Fk&feature=share"))
        assertEquals("kJQP7kiw5Fk", Yt.videoId("https://www.youtube.com/watch?v=kJQP7kiw5Fk&list=RDkJQP7kiw5Fk"))
        assertEquals("kJQP7kiw5Fk", Yt.videoId("youtu.be/kJQP7kiw5Fk"))
        // Plain words are searched, never mistaken for a video id (even 11 letters).
        assertEquals(null, Yt.videoId("arijitsingh"))
        assertEquals(null, Yt.videoId("kesariya brahmastra"))
    }

    @Test
    fun sameSongDifferentUpload() {
        assertEquals(
            Yt.songKey("Ed Sheeran - Shape of You (Official Music Video)"),
            Yt.songKey("Ed Sheeran - Shape of You [Lyrics]"),
        )
        assertEquals(
            Yt.songKey("Kesariya - Brahmastra | Ranbir Kapoor | Arijit Singh"),
            Yt.songKey("Kesariya - Brahmastra (Official Video)"),
        )
        assertTrue(Yt.songKey("Sia - Cheap Thrills") != Yt.songKey("Sia - Unstoppable"))
    }

    @Test
    fun radioAndAudio() {
        assumeTrue(System.getenv("BAJAO_LIVE") == "1")
        Yt.init()

        val seed = Yt.song("kJQP7kiw5Fk")
        val next = Yt.moreAfter(seed.id).filter { it.id != seed.id }
        println("seed: $seed")
        next.take(8).forEach { println("next: ${it.title} — ${it.artist} (${it.durationSec}s)") }
        assertTrue("expected a queue after the seed, got ${next.size}", next.size >= 5)

        val audio = Yt.audio(seed.id)
        println("audio length=${audio.length} ua=${audio.userAgent.take(50)}")
        println("url=${audio.url.take(120)}…")
        assertTrue(audio.length > 0)

        Yt.openRange(audio, 0, 65_535).use {
            println("first chunk: HTTP ${it.code}")
            assertTrue("HTTP ${it.code}", it.isSuccessful)
            assertEquals(65_536, it.body!!.bytes().size)
        }
        Yt.openRange(audio, audio.length - 1000, audio.length - 1).use {
            println("last chunk: HTTP ${it.code}")
            assertTrue("HTTP ${it.code}", it.isSuccessful)
            assertEquals(1000, it.body!!.bytes().size)
        }

        val found = Yt.search("kesariya")
        println("search 'kesariya' -> $found")
        assertTrue(found != null)
        val foundSong = Yt.song(found!!)
        println("  = ${foundSong.title} — ${foundSong.artist}")
        val foundNext = Yt.moreAfter(found)
        println("  then ${foundNext.size} songs, first: ${foundNext.take(3).map { it.title }}")
        assertTrue(foundNext.size >= 5)

        val more = Yt.moreAfter(next.last().id)
        println("refill after '${next.last().title}': ${more.size} songs")
        assertTrue(more.isNotEmpty())
    }
}
