package com.smtremote.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import javax.xml.parsers.DocumentBuilderFactory

object Upnp {
    private const val AVT = "urn:schemas-upnp-org:service:AVTransport:1"
    private const val RC = "urn:schemas-upnp-org:service:RenderingControl:1"
    private const val SSDP_ADDR = "239.255.255.250"
    private const val SSDP_PORT = 1900

    // ---------- SSDP discovery ----------
    suspend fun discover(timeoutMs: Int = 3000): List<Renderer> = withContext(Dispatchers.IO) {
        val locations = LinkedHashSet<String>()
        val targets = listOf("urn:schemas-upnp-org:device:MediaRenderer:1", "ssdp:all")
        for (st in targets) {
            val msg = ("M-SEARCH * HTTP/1.1\r\n" +
                    "HOST: $SSDP_ADDR:$SSDP_PORT\r\n" +
                    "MAN: \"ssdp:discover\"\r\n" +
                    "MX: 2\r\n" +
                    "ST: $st\r\n\r\n").toByteArray()
            try {
                DatagramSocket().use { sock ->
                    sock.reuseAddress = true
                    sock.soTimeout = timeoutMs
                    sock.send(DatagramPacket(msg, msg.size, InetAddress.getByName(SSDP_ADDR), SSDP_PORT))
                    val buf = ByteArray(65535)
                    val end = System.currentTimeMillis() + timeoutMs
                    while (System.currentTimeMillis() < end) {
                        try {
                            val pkt = DatagramPacket(buf, buf.size)
                            sock.receive(pkt)
                            val text = String(pkt.data, 0, pkt.length)
                            for (line in text.split("\r\n")) {
                                if (line.startsWith("LOCATION:", true)) {
                                    locations.add(line.substring(9).trim())
                                }
                            }
                        } catch (e: Exception) {
                            break
                        }
                    }
                }
            } catch (e: Exception) {
                // bo qua, thu target ke tiep
            }
        }
        val out = ArrayList<Renderer>()
        val seen = HashSet<String>()
        for (loc in locations) {
            val r = parseDevice(loc) ?: continue
            if (seen.add(r.avControlUrl)) out.add(r)
        }
        out
    }

    private fun parseDevice(location: String): Renderer? {
        return try {
            val xml = httpGet(location) ?: return null
            val dbf = DocumentBuilderFactory.newInstance()
            dbf.isNamespaceAware = false
            val doc = dbf.newDocumentBuilder().parse(ByteArrayInputStream(xml))

            val base = URI(location).let { "${it.scheme}://${it.host}:${if (it.port > 0) it.port else 80}" }
            var urlBase = base
            val ub = doc.getElementsByTagName("URLBase")
            if (ub.length > 0) ub.item(0).textContent?.trim()?.let { if (it.isNotEmpty()) urlBase = it.trimEnd('/') }

            var name = "UPnP Renderer"
            val fn = doc.getElementsByTagName("friendlyName")
            if (fn.length > 0) fn.item(0).textContent?.trim()?.let { if (it.isNotEmpty()) name = it }

            var avUrl: String? = null
            var rcUrl: String? = null
            val services = doc.getElementsByTagName("service")
            for (i in 0 until services.length) {
                val svc = services.item(i) as? Element ?: continue
                val stype = text(svc, "serviceType")
                val ctrl = text(svc, "controlURL")
                if (ctrl.isEmpty()) continue
                val full = when {
                    ctrl.startsWith("http") -> ctrl
                    ctrl.startsWith("/") -> urlBase + ctrl
                    else -> "$urlBase/$ctrl"
                }
                if (stype.contains("AVTransport")) avUrl = full
                else if (stype.contains("RenderingControl")) rcUrl = full
            }
            if (avUrl != null) Renderer(name, avUrl, rcUrl) else null
        } catch (e: Exception) {
            null
        }
    }

    private fun text(parent: Element, tag: String): String {
        val nl = parent.getElementsByTagName(tag)
        return if (nl.length > 0) nl.item(0).textContent?.trim() ?: "" else ""
    }

    // ---------- HTTP helpers ----------
    private fun httpGet(url: String): ByteArray? {
        return try {
            val req = okhttp3.Request.Builder().url(url).build()
            Net.client.newCall(req).execute().use { it.body?.bytes() }
        } catch (e: Exception) {
            null
        }
    }

    private fun soap(controlUrl: String, service: String, action: String, argsXml: String): String {
        val body = """<?xml version="1.0" encoding="utf-8"?>""" +
                """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">""" +
                """<s:Body><u:$action xmlns:u="$service">$argsXml</u:$action></s:Body></s:Envelope>"""
        val req = okhttp3.Request.Builder()
            .url(controlUrl)
            .addHeader("SOAPAction", "\"$service#$action\"")
            .post(body.toRequestBody("text/xml; charset=\"utf-8\"".toMediaType()))
            .build()
        Net.client.newCall(req).execute().use { resp ->
            return resp.body?.string() ?: ""
        }
    }

    // ---------- XML escape ----------
    private fun esc(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")

    private fun buildDidl(title: String, artist: String, thumb: String, url: String, mime: String): String {
        val inner = """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/">""" +
                """<item id="0" parentID="-1" restricted="1">""" +
                """<dc:title>${esc(title)}</dc:title>""" +
                """<dc:creator>${esc(artist)}</dc:creator>""" +
                """<upnp:artist>${esc(artist)}</upnp:artist>""" +
                """<upnp:albumArtURI>${esc(thumb)}</upnp:albumArtURI>""" +
                """<upnp:class>object.item.audioItem.musicTrack</upnp:class>""" +
                """<res protocolInfo="http-get:*:$mime:*">${esc(url)}</res>""" +
                """</item></DIDL-Lite>"""
        return inner
    }

    // ---------- Actions ----------
    suspend fun setAndPlay(r: Renderer, url: String, title: String, artist: String, thumb: String, mime: String) =
        withContext(Dispatchers.IO) {
            val didl = esc(buildDidl(title, artist, thumb, url, mime))
            val args = "<InstanceID>0</InstanceID><CurrentURI>${esc(url)}</CurrentURI><CurrentURIMetaData>$didl</CurrentURIMetaData>"
            soap(r.avControlUrl, AVT, "SetAVTransportURI", args)
            soap(r.avControlUrl, AVT, "Play", "<InstanceID>0</InstanceID><Speed>1</Speed>")
        }

    suspend fun control(r: Renderer, action: String) = withContext(Dispatchers.IO) {
        when (action) {
            "play" -> soap(r.avControlUrl, AVT, "Play", "<InstanceID>0</InstanceID><Speed>1</Speed>")
            "pause" -> soap(r.avControlUrl, AVT, "Pause", "<InstanceID>0</InstanceID>")
            "stop" -> soap(r.avControlUrl, AVT, "Stop", "<InstanceID>0</InstanceID>")
        }
        Unit
    }

    suspend fun seek(r: Renderer, seconds: Int) = withContext(Dispatchers.IO) {
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        val t = "%d:%02d:%02d".format(h, m, s)
        soap(r.avControlUrl, AVT, "Seek", "<InstanceID>0</InstanceID><Unit>REL_TIME</Unit><Target>$t</Target>")
        Unit
    }

    suspend fun setVolume(r: Renderer, vol: Int) = withContext(Dispatchers.IO) {
        val rc = r.rcControlUrl ?: return@withContext
        soap(rc, RC, "SetVolume", "<InstanceID>0</InstanceID><Channel>Master</Channel><DesiredVolume>$vol</DesiredVolume>")
        Unit
    }

    /** Doc am luong hien tai; tra ve null neu may khong ho tro RenderingControl */
    suspend fun getVolume(r: Renderer): Int? = withContext(Dispatchers.IO) {
        val rc = r.rcControlUrl ?: return@withContext null
        try {
            val resp = soap(rc, RC, "GetVolume", "<InstanceID>0</InstanceID><Channel>Master</Channel>")
            tag(resp, "CurrentVolume").toIntOrNull()
        } catch (e: Exception) {
            null
        }
    }

    suspend fun status(r: Renderer): PlayState = withContext(Dispatchers.IO) {
        var state = "UNKNOWN"; var rel = 0; var dur = 0
        try {
            val ti = soap(r.avControlUrl, AVT, "GetTransportInfo", "<InstanceID>0</InstanceID>")
            state = tag(ti, "CurrentTransportState").ifEmpty { "UNKNOWN" }
        } catch (e: Exception) {}
        try {
            val pi = soap(r.avControlUrl, AVT, "GetPositionInfo", "<InstanceID>0</InstanceID>")
            rel = hms(tag(pi, "RelTime"))
            dur = hms(tag(pi, "TrackDuration"))
        } catch (e: Exception) {}
        PlayState(state, rel, dur)
    }

    private fun tag(xml: String, name: String): String {
        val m = Regex("<$name>(.*?)</$name>", RegexOption.DOT_MATCHES_ALL).find(xml) ?: return ""
        return m.groupValues[1].trim()
    }

    private fun hms(t: String): Int {
        return try {
            val p = t.split(":").map { it.toInt() }
            when (p.size) {
                3 -> p[0] * 3600 + p[1] * 60 + p[2]
                2 -> p[0] * 60 + p[1]
                else -> 0
            }
        } catch (e: Exception) { 0 }
    }
}
