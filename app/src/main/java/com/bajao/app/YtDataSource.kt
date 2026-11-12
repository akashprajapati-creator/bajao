package com.bajao.app

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.io.IOException
import java.io.InputStream

/**
 * Plays `yt:<videoId>` URIs. The real audio link is looked up only when the song is about
 * to load (links expire after a few hours), and the file is fetched in [Yt.CHUNK_BYTES] pieces.
 */
@OptIn(UnstableApi::class)
class YtDataSource : BaseDataSource(/* isNetwork = */ true) {

    private var uri: Uri? = null
    private var id = ""
    private var audio: Yt.Audio? = null

    private var position = 0L    // next byte to hand to the player
    private var end = 0L         // first byte NOT requested (only when lengthKnown)
    private var lengthKnown = false
    private var chunkEnd = 0L    // first byte past the open HTTP response

    private var response: okhttp3.Response? = null
    private var input: InputStream? = null
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        id = dataSpec.uri.schemeSpecificPart
        transferInitializing(dataSpec)

        val t0 = SystemClock.elapsedRealtime()
        val audio = Yt.audio(id).also { audio = it }
        val resolvedMs = SystemClock.elapsedRealtime() - t0
        position = dataSpec.position
        lengthKnown = audio.length > 0
        if (lengthKnown) {
            end = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
                minOf(audio.length, position + dataSpec.length)
            } else {
                audio.length
            }
        }
        openChunk()
        Log.d(TAG, "$id @${dataSpec.position}: link ${resolvedMs} ms, connected ${SystemClock.elapsedRealtime() - t0} ms")

        opened = true
        transferStarted(dataSpec)
        return if (lengthKnown) end - position else C.LENGTH_UNSET.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (lengthKnown && position >= end) return C.RESULT_END_OF_INPUT
        if (position >= chunkEnd) openChunk()

        val wanted = if (lengthKnown) minOf(length.toLong(), chunkEnd - position).toInt() else length
        val read = input!!.read(buffer, offset, wanted)
        if (read == -1) {
            if (!lengthKnown) return C.RESULT_END_OF_INPUT
            throw IOException("$id: connection ended at byte $position of $end")
        }
        position += read
        bytesTransferred(read)
        return read
    }

    private fun openChunk() {
        closeConnection()
        val last = if (lengthKnown) minOf(end, position + Yt.CHUNK_BYTES) - 1 else -1L

        var resp = Yt.openRange(audio!!, position, last)
        if (resp.code == 403 || resp.code == 410) {
            // The link went stale: ask YouTube for a fresh one and try once more.
            resp.close()
            audio = Yt.audio(id, fresh = true)
            resp = Yt.openRange(audio!!, position, last)
        }
        if (!resp.isSuccessful) {
            resp.close()
            throw Yt.HttpStatusException(resp.code, id)
        }
        response = resp
        input = resp.body!!.byteStream()
        chunkEnd = if (lengthKnown) last + 1 else Long.MAX_VALUE
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        closeConnection()
        uri = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    private fun closeConnection() {
        response?.close()
        response = null
        input = null
    }

    class Factory : DataSource.Factory {
        override fun createDataSource(): DataSource = YtDataSource()
    }

    private companion object {
        const val TAG = "Bajao"
    }
}
