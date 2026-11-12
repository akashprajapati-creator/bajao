package com.bajao.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors

/**
 * Loads song photos for the notification and lock screen; when a song has no photo or it
 * fails to load, hands back the default cover (R.drawable.art_placeholder) instead.
 */
@OptIn(UnstableApi::class)
class CoverLoader(private val context: Context) : BitmapLoader {

    private val photos = DataSourceBitmapLoader.Builder(context).build()

    private val defaultCover: Bitmap by lazy {
        val size = 512
        Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { bitmap ->
            context.getDrawable(R.drawable.art_placeholder)!!.apply {
                setBounds(0, 0, size, size)
                draw(Canvas(bitmap))
            }
        }
    }

    override fun supportsMimeType(mimeType: String) = photos.supportsMimeType(mimeType)

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = orDefault(photos.decodeBitmap(data))

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> = orDefault(photos.loadBitmap(uri))

    override fun loadBitmapFromMetadata(metadata: MediaMetadata): ListenableFuture<Bitmap> {
        metadata.artworkData?.let { return decodeBitmap(it) }
        metadata.artworkUri?.let { return loadBitmap(it) }
        return Futures.immediateFuture(defaultCover)
    }

    private fun orDefault(photo: ListenableFuture<Bitmap>): ListenableFuture<Bitmap> =
        Futures.catching(photo, Throwable::class.java, { defaultCover }, MoreExecutors.directExecutor())
}
