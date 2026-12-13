package com.bajao.app

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.TextView

class TrackAdapter(
    private val context: Context,
    private val onMore: (anchor: View, track: Yt.Track) -> Unit,
) : BaseAdapter() {

    private var items: List<Yt.Track> = emptyList()

    fun setItems(list: List<Yt.Track>) {
        if (list == items) return
        items = list
        notifyDataSetChanged()
    }

    override fun getCount() = items.size
    override fun getItem(position: Int) = items[position]
    override fun getItemId(position: Int) = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_track, parent, false).also {
            it.findViewById<View>(R.id.thumb_frame).roundCorners(8f)
        }
        val track = items[position]
        view.findViewById<TextView>(R.id.title).text = track.title
        view.findViewById<TextView>(R.id.artist).text = track.artist
        view.findViewById<TextView>(R.id.duration).apply {
            text = formatTime(track.durationSec)
            visibility = if (track.durationSec > 0) View.VISIBLE else View.GONE
        }
        Thumbs.show(view.findViewById(R.id.thumb), Yt.listThumbnail(track.id))
        view.findViewById<View>(R.id.more).setOnClickListener { onMore(it, track) }
        return view
    }
}

class PlaylistAdapter(private val context: Context) : BaseAdapter() {

    private var items: List<Library.Playlist> = emptyList()

    fun setItems(list: List<Library.Playlist>) {
        if (list == items) return
        items = list
        notifyDataSetChanged()
    }

    override fun getCount() = items.size
    override fun getItem(position: Int) = items[position]
    override fun getItemId(position: Int) = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_playlist, parent, false).also {
            it.findViewById<View>(R.id.cover).roundCorners(8f)
        }
        val playlist = items[position]
        view.findViewById<TextView>(R.id.name).text = playlist.name
        view.findViewById<TextView>(R.id.count).text =
            if (playlist.isFavorites) "Playlist · ${songCount(playlist.songs.size)}" else songCount(playlist.songs.size)
        val cover = view.findViewById<ImageView>(R.id.cover)
        when {
            playlist.isFavorites -> {
                cover.tag = null
                cover.setImageDrawable(null)
                cover.setBackgroundResource(R.drawable.favorites_cover)
            }
            else -> {
                cover.setBackgroundResource(R.drawable.thumb_placeholder)
                Thumbs.show(cover, playlist.songs.firstOrNull()?.let { Yt.listThumbnail(it.id) })
            }
        }
        return view
    }
}
