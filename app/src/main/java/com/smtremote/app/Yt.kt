package com.smtremote.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request as NpRequest
import org.schabi.newpipe.extractor.downloader.Response as NpResponse
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory

/** Downloader cho NewPipeExtractor, chay tren OkHttp */
class OkDownloader : Downloader() {
    override fun execute(request: NpRequest): NpResponse {
        val url = request.url()
        val method = request.httpMethod()
        val dataToSend: ByteArray? = request.dataToSend()

        val rb = okhttp3.Request.Builder().url(url)

        // headers tu NewPipe
        for ((name, values) in request.headers()) {
            if (values.isEmpty()) continue
            rb.removeHeader(name)
            for (v in values) rb.addHeader(name, v)
        }
        if (request.headers()["User-Agent"] == null) {
            rb.header("User-Agent", USER_AGENT)
        }

        val body = when (method) {
            "GET", "HEAD" -> null
            else -> (dataToSend ?: ByteArray(0)).toRequestBody()
        }
        rb.method(method, body)

        Net.client.newCall(rb.build()).execute().use { resp ->
            val bodyStr = resp.body?.string() ?: ""
            val headers = resp.headers.toMultimap()
            return NpResponse(resp.code, resp.message, headers, bodyStr, resp.request.url.toString())
        }
    }

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"
    }
}

object Yt {
    @Volatile
    private var inited = false

    private fun ensureInit() {
        if (!inited) {
            synchronized(this) {
                if (!inited) {
                    NewPipe.init(OkDownloader())
                    inited = true
                }
            }
        }
    }

    private val ID_RE = Regex("[A-Za-z0-9_-]{11}")

    fun videoIdFrom(text: String): String? {
        // link dang watch?v= hoac youtu.be/ hoac id thuan
        Regex("[?&]v=([A-Za-z0-9_-]{11})").find(text)?.let { return it.groupValues[1] }
        Regex("youtu\\.be/([A-Za-z0-9_-]{11})").find(text)?.let { return it.groupValues[1] }
        Regex("/shorts/([A-Za-z0-9_-]{11})").find(text)?.let { return it.groupValues[1] }
        if (text.length == 11 && ID_RE.matches(text)) return text
        return null
    }

    private fun thumb(id: String) = "https://i.ytimg.com/vi/$id/mqdefault.jpg"

    suspend fun search(query: String): List<Track> = withContext(Dispatchers.IO) {
        ensureInit()
        val service = ServiceList.YouTube
        val qh = service.searchQHFactory.fromQuery(
            query, listOf(YoutubeSearchQueryHandlerFactory.VIDEOS), ""
        )
        val info = SearchInfo.getInfo(service, qh)
        val out = ArrayList<Track>()
        for (item in info.relatedItems) {
            if (item is StreamInfoItem) {
                val id = videoIdFrom(item.url) ?: continue
                out.add(
                    Track(
                        id = id,
                        title = item.name ?: "(no title)",
                        uploader = item.uploaderName ?: "",
                        thumbUrl = thumb(id),
                        durationSec = item.duration
                    )
                )
            }
        }
        out
    }

    suspend fun resolve(id: String): Resolved = withContext(Dispatchers.IO) {
        ensureInit()
        val service = ServiceList.YouTube
        val info = StreamInfo.getInfo(service, "https://www.youtube.com/watch?v=$id")
        val audios = info.audioStreams
        if (audios.isNullOrEmpty()) throw RuntimeException("Video khong co luong audio")

        // uu tien m4a (audio/mp4), roi bitrate cao nhat
        val m4a = audios.filter {
            val mt = it.format?.mimeType ?: ""
            mt.contains("mp4") || (it.format?.name?.contains("M4A", true) == true)
        }
        val pick = (if (m4a.isNotEmpty()) m4a else audios).maxByOrNull { it.averageBitrate }
            ?: audios[0]

        val streamUrl = pick.content ?: throw RuntimeException("Khong lay duoc URL luong")
        val mime = pick.format?.mimeType ?: "audio/mp4"

        // danh sach video lien quan (de xuat + tu phat tiep)
        val related = ArrayList<Track>()
        try {
            for (ri in info.relatedItems) {
                if (ri is StreamInfoItem) {
                    val rid = videoIdFrom(ri.url) ?: continue
                    if (rid == id) continue
                    related.add(Track(rid, ri.name ?: "", ri.uploaderName ?: "", thumb(rid), ri.duration))
                    if (related.size >= 20) break
                }
            }
        } catch (e: Exception) {}

        Resolved(
            streamUrl = streamUrl,
            mime = mime,
            title = info.name ?: "",
            uploader = info.uploaderName ?: "",
            uploaderUrl = info.uploaderUrl,
            thumbUrl = thumb(id),
            durationSec = info.duration,
            related = related
        )
    }

    /** Danh sach video cua mot kenh; neu API loi thi fallback sang tim theo ten kenh */
    suspend fun channelVideos(url: String, name: String): List<Track> = withContext(Dispatchers.IO) {
        ensureInit()
        try {
            val service = ServiceList.YouTube
            val info = org.schabi.newpipe.extractor.channel.ChannelInfo.getInfo(service, url)
            val tabs = info.tabs
            val tab = tabs.firstOrNull {
                it.contentFilters.contains(org.schabi.newpipe.extractor.channel.tabs.ChannelTabs.VIDEOS)
            } ?: tabs.firstOrNull() ?: throw RuntimeException("no tab")
            val tabInfo = org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo.getInfo(service, tab)
            val out = ArrayList<Track>()
            for (item in tabInfo.relatedItems) {
                if (item is StreamInfoItem) {
                    val vid = videoIdFrom(item.url) ?: continue
                    out.add(Track(vid, item.name ?: "", item.uploaderName ?: name, thumb(vid), item.duration))
                }
            }
            if (out.isEmpty()) search(name) else out
        } catch (e: Exception) {
            search(name)
        }
    }
}
