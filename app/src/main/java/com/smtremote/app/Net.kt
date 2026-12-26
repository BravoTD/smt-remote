package com.smtremote.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.widget.ImageView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** OkHttp dung chung cho ca app */
object Net {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
}

/** Tai anh thumbnail don gian, co cache */
object ImageLoader {
    private val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    suspend fun load(url: String): Bitmap? {
        if (url.isBlank()) return null
        cache.get(url)?.let { return it }
        return withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder().url(url).build()
                Net.client.newCall(req).execute().use { resp ->
                    val bytes = resp.body?.bytes() ?: return@use null
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    if (bmp != null) cache.put(url, bmp)
                    bmp
                }
            } catch (e: Exception) {
                null
            }
        }
    }

    /** Gan anh vao ImageView, chong tai nham khi list cuon */
    suspend fun into(iv: ImageView, url: String) {
        iv.setTag(iv.id, url)
        val bmp = load(url)
        if (iv.getTag(iv.id) == url && bmp != null) {
            iv.setImageBitmap(bmp)
        }
    }
}
