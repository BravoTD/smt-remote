package com.smtremote.app

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** Luu Yeu thich + Playlist vao SharedPreferences (JSON) */
object Store {
    private const val PREF = "smt_store"
    private const val KEY_FAV = "faves"
    private const val KEY_PL = "playlists"
    private const val KEY_SUB = "subs"
    private lateinit var sp: SharedPreferences

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
    }

    private fun t2j(t: Track) = JSONObject().apply {
        put("id", t.id); put("title", t.title); put("uploader", t.uploader)
        put("thumb", t.thumbUrl); put("dur", t.durationSec)
    }

    private fun j2t(o: JSONObject) = Track(
        o.optString("id"), o.optString("title"), o.optString("uploader"),
        o.optString("thumb"), o.optLong("dur")
    )

    private fun arr(key: String): JSONArray =
        try { JSONArray(sp.getString(key, "[]")) } catch (e: Exception) { JSONArray() }

    private fun listFrom(a: JSONArray): MutableList<Track> {
        val out = ArrayList<Track>()
        for (i in 0 until a.length()) out.add(j2t(a.getJSONObject(i)))
        return out
    }

    // ---------- Favourites ----------
    fun getFaves(): MutableList<Track> = listFrom(arr(KEY_FAV))

    fun isFav(id: String): Boolean {
        val a = arr(KEY_FAV)
        for (i in 0 until a.length()) if (a.getJSONObject(i).optString("id") == id) return true
        return false
    }

    /** Dao trang thai yeu thich; tra ve trang thai moi (true = da them) */
    fun toggleFav(t: Track): Boolean {
        val a = arr(KEY_FAV)
        val out = JSONArray()
        var found = false
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            if (o.optString("id") == t.id) found = true else out.put(o)
        }
        if (!found) out.put(t2j(t))
        sp.edit().putString(KEY_FAV, out.toString()).apply()
        return !found
    }

    fun removeFav(id: String) {
        val a = arr(KEY_FAV); val out = JSONArray()
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i); if (o.optString("id") != id) out.put(o)
        }
        sp.edit().putString(KEY_FAV, out.toString()).apply()
    }

    // ---------- Playlists ----------
    private fun plObj(): JSONObject =
        try { JSONObject(sp.getString(KEY_PL, "{}")) } catch (e: Exception) { JSONObject() }

    private fun savePl(o: JSONObject) = sp.edit().putString(KEY_PL, o.toString()).apply()

    fun playlistNames(): List<String> {
        val o = plObj(); val names = ArrayList<String>()
        val it = o.keys(); while (it.hasNext()) names.add(it.next())
        names.sort(); return names
    }

    fun createPlaylist(name: String) {
        val o = plObj(); if (!o.has(name)) { o.put(name, JSONArray()); savePl(o) }
    }

    fun deletePlaylist(name: String) {
        val o = plObj(); o.remove(name); savePl(o)
    }

    fun getPlaylist(name: String): MutableList<Track> {
        val o = plObj(); return if (o.has(name)) listFrom(o.getJSONArray(name)) else ArrayList()
    }

    fun addToPlaylist(name: String, t: Track) {
        val o = plObj()
        val a = if (o.has(name)) o.getJSONArray(name) else JSONArray()
        // tranh trung
        for (i in 0 until a.length()) if (a.getJSONObject(i).optString("id") == t.id) return
        a.put(t2j(t)); o.put(name, a); savePl(o)
    }

    fun removeFromPlaylist(name: String, id: String) {
        val o = plObj(); if (!o.has(name)) return
        val a = o.getJSONArray(name); val out = JSONArray()
        for (i in 0 until a.length()) {
            val x = a.getJSONObject(i); if (x.optString("id") != id) out.put(x)
        }
        o.put(name, out); savePl(o)
    }

    // ---------- Subscribed channels ----------
    fun getSubs(): MutableList<Channel> {
        val a = arr(KEY_SUB); val out = ArrayList<Channel>()
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i); out.add(Channel(o.optString("name"), o.optString("url")))
        }
        return out
    }

    fun isSub(url: String): Boolean {
        if (url.isBlank()) return false
        val a = arr(KEY_SUB)
        for (i in 0 until a.length()) if (a.getJSONObject(i).optString("url") == url) return true
        return false
    }

    /** Dao trang thai theo doi kenh; tra ve trang thai moi (true = dang theo doi) */
    fun toggleSub(ch: Channel): Boolean {
        if (ch.url.isBlank()) return false
        val a = arr(KEY_SUB); val out = JSONArray(); var found = false
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            if (o.optString("url") == ch.url) found = true else out.put(o)
        }
        if (!found) out.put(JSONObject().apply { put("name", ch.name); put("url", ch.url) })
        sp.edit().putString(KEY_SUB, out.toString()).apply()
        return !found
    }

    fun removeSub(url: String) {
        val a = arr(KEY_SUB); val out = JSONArray()
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i); if (o.optString("url") != url) out.put(o)
        }
        sp.edit().putString(KEY_SUB, out.toString()).apply()
    }
}
