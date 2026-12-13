package com.bajao.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Outline
import android.net.Uri
import android.util.AttributeSet
import android.util.LruCache
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import com.google.common.util.concurrent.FutureCallback
import com.google.common.util.concurrent.Futures

class WideImageView(context: Context, attrs: AttributeSet?) : ImageView(context, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(width, width * 9 / 16)
    }
}

fun View.roundCorners(radiusDp: Float) {
    val radius = radiusDp * resources.displayMetrics.density
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) =
            outline.setRoundRect(0, 0, view.width, view.height, radius)
    }
    clipToOutline = true
}

fun formatTime(seconds: Long): String {
    val h = seconds / 3600
    val m = seconds % 3600 / 60
    val s = seconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

fun songCount(n: Int) = if (n == 1) "1 song" else "$n songs"

@OptIn(UnstableApi::class)
object Thumbs {
    private val cache = LruCache<String, Bitmap>(120)
    private val loading = HashMap<String, MutableList<ImageView>>()
    private var loader: DataSourceBitmapLoader? = null

    fun show(view: ImageView, url: String?) {
        if (view.tag == url && view.drawable != null) return
        view.tag = url
        val cached = url?.let { cache.get(it) }
        view.setImageBitmap(cached)
        if (url == null || cached != null) return

        val waiting = loading[url]
        if (waiting != null) {
            waiting += view
            return
        }
        loading[url] = mutableListOf(view)
        val l = loader ?: DataSourceBitmapLoader.Builder(view.context.applicationContext).build().also { loader = it }
        Futures.addCallback(l.loadBitmap(Uri.parse(url)), object : FutureCallback<Bitmap> {
            override fun onSuccess(bitmap: Bitmap) {
                cache.put(url, bitmap)
                loading.remove(url)?.forEach { if (it.tag == url) it.setImageBitmap(bitmap) }
            }
            override fun onFailure(t: Throwable) {
                loading.remove(url)
            }
        }, view.context.mainExecutor)
    }
}
