package com.bajao.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object Library {
    const val FAVORITES = "favorites"

    data class Playlist(val id: String, val name: String, val songs: List<Yt.Track>) {
        val isFavorites get() = id == FAVORITES
    }

    private var cache: MutableList<Playlist>? = null

    @Synchronized
    fun all(context: Context): List<Playlist> = load(context).toList()

    @Synchronized
    fun get(context: Context, id: String): Playlist? = load(context).find { it.id == id }

    @Synchronized
    fun contains(context: Context, playlistId: String, songId: String): Boolean =
        get(context, playlistId)?.songs?.any { it.id == songId } == true

    fun isFavorite(context: Context, songId: String) = contains(context, FAVORITES, songId)

    @Synchronized
    fun create(context: Context, name: String): Playlist {
        val playlist = Playlist("p${System.currentTimeMillis()}", name, emptyList())
        load(context) += playlist
        save(context)
        return playlist
    }

    @Synchronized
    fun rename(context: Context, id: String, name: String) = update(context, id) { it.copy(name = name) }

    @Synchronized
    fun delete(context: Context, id: String) {
        if (id == FAVORITES) return
        load(context).removeAll { it.id == id }
        save(context)
    }

    @Synchronized
    fun add(context: Context, playlistId: String, track: Yt.Track): Boolean {
        if (contains(context, playlistId, track.id)) return false
        update(context, playlistId) {
            it.copy(songs = if (it.isFavorites) listOf(track) + it.songs else it.songs + track)
        }
        return true
    }

    @Synchronized
    fun remove(context: Context, playlistId: String, songId: String) =
        update(context, playlistId) { p -> p.copy(songs = p.songs.filterNot { it.id == songId }) }

    @Synchronized
    fun toggleFavorite(context: Context, track: Yt.Track): Boolean {
        if (isFavorite(context, track.id)) {
            remove(context, FAVORITES, track.id)
            return false
        }
        return add(context, FAVORITES, track)
    }

    private fun update(context: Context, id: String, change: (Playlist) -> Playlist) {
        val list = load(context)
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return
        list[i] = change(list[i])
        save(context)
    }

    private fun prefs(context: Context) = context.getSharedPreferences("library", Context.MODE_PRIVATE)

    private fun load(context: Context): MutableList<Playlist> {
        cache?.let { return it }
        val list = ArrayList<Playlist>()
        val json = JSONArray(prefs(context).getString("playlists", "[]"))
        for (i in 0 until json.length()) {
            val p = json.getJSONObject(i)
            val songs = p.getJSONArray("songs")
            list += Playlist(
                p.getString("id"),
                p.getString("name"),
                (0 until songs.length()).map { j ->
                    val s = songs.getJSONObject(j)
                    val id = s.getString("id")
                    Yt.Track(id, s.getString("title"), s.optString("artist"), s.optLong("duration"), Yt.thumbnail(id))
                },
            )
        }
        if (list.none { it.isFavorites }) list.add(0, Playlist(FAVORITES, context.getString(R.string.favorites), emptyList()))
        cache = list
        return list
    }

    private fun save(context: Context) {
        val json = JSONArray()
        for (p in load(context)) {
            val songs = JSONArray()
            p.songs.forEach {
                songs.put(
                    JSONObject().put("id", it.id).put("title", it.title).put("artist", it.artist)
                        .put("duration", it.durationSec),
                )
            }
            json.put(JSONObject().put("id", p.id).put("name", p.name).put("songs", songs))
        }
        prefs(context).edit().putString("playlists", json.toString()).apply()
    }
}
