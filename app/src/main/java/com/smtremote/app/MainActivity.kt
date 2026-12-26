package com.smtremote.app

import android.net.wifi.WifiManager
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import android.widget.SeekBar
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.smtremote.app.databinding.ActivityMainBinding
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private lateinit var results: ResultsAdapter

    private var renderer: Renderer? = null
    private val queue = ArrayList<Track>()
    private var currentIndex = -1
    private var currentRelatedId: String? = null
    private val autoplay = true

    private var userSeeking = false
    private var prevState = "UNKNOWN"
    private var pollJob: Job? = null

    private var multicastLock: WifiManager.MulticastLock? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        results = ResultsAdapter(lifecycleScope, onPlay = { playNow(it) }, onAdd = { addToQueue(it) })
        b.resultsList.layoutManager = LinearLayoutManager(this)
        b.resultsList.adapter = results

        b.searchButton.setOnClickListener { doSearch() }
        b.searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) { doSearch(); true } else false
        }

        b.btnPlayPause.setOnClickListener { togglePlayPause() }
        b.btnNext.setOnClickListener { next() }
        b.btnPrev.setOnClickListener { prev() }
        b.btnQueue.setOnClickListener { showQueue() }

        b.seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {}
            override fun onStartTrackingTouch(sb: SeekBar) { userSeeking = true }
            override fun onStopTrackingTouch(sb: SeekBar) {
                userSeeking = false
                val r = renderer ?: return
                lifecycleScope.launch { runCatching { Upnp.seek(r, sb.progress) } }
            }
        })

        b.volumeBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {}
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {
                val r = renderer ?: return
                lifecycleScope.launch { runCatching { Upnp.setVolume(r, sb.progress) } }
            }
        })

        acquireMulticast()
        discover()
        startPolling()
    }

    private fun acquireMulticast() {
        try {
            val wifi = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
            multicastLock = wifi.createMulticastLock("smtremote").apply {
                setReferenceCounted(true)
                acquire()
            }
        } catch (e: Exception) {}
    }

    private fun discover() {
        b.deviceText.text = "Đang tìm SMT1.3..."
        lifecycleScope.launch {
            val list = runCatching { Upnp.discover() }.getOrDefault(emptyList())
            val pref = list.firstOrNull {
                val n = it.name.lowercase()
                n.contains("smt") || n.contains("shanling")
            } ?: list.firstOrNull()
            renderer = pref
            b.deviceText.text = if (pref != null) "Thiết bị: ${pref.name}"
            else "KHÔNG tìm thấy SMT1.3 (cùng Wi-Fi? thử lại)"
            // Thiet lap thanh am luong: chi hien khi may ho tro va doc duoc gia tri
            if (pref == null || pref.rcControlUrl == null) {
                b.volumeRow.visibility = android.view.View.GONE
            } else {
                val v = runCatching { Upnp.getVolume(pref) }.getOrNull()
                if (v != null) {
                    b.volumeBar.progress = v
                    b.volumeRow.visibility = android.view.View.VISIBLE
                } else {
                    b.volumeRow.visibility = android.view.View.GONE
                }
            }
        }
    }

    private fun doSearch() {
        val q = b.searchInput.text.toString().trim()
        if (q.isEmpty()) return
        b.statusText.visibility = android.view.View.VISIBLE
        b.statusText.text = "Đang tìm..."
        lifecycleScope.launch {
            try {
                val list = Yt.search(q)
                results.submit(list)
                b.statusText.visibility = android.view.View.GONE
                if (list.isEmpty()) {
                    b.statusText.visibility = android.view.View.VISIBLE
                    b.statusText.text = "Không có kết quả"
                }
            } catch (e: Exception) {
                b.statusText.visibility = android.view.View.VISIBLE
                b.statusText.text = "Lỗi tìm kiếm: ${e.message}"
            }
        }
    }

    private fun toTrack(it: SearchItem) = Track(it.id, it.title, it.uploader, it.thumbUrl, it.durationSec)

    private fun playNow(it: SearchItem) {
        queue.add(toTrack(it))
        currentIndex = queue.size - 1
        playCurrent()
    }

    private fun addToQueue(it: SearchItem) {
        queue.add(toTrack(it))
        if (currentIndex == -1) {
            currentIndex = 0
            playCurrent()
        } else {
            b.statusText.visibility = android.view.View.VISIBLE
            b.statusText.text = "Đã thêm vào hàng đợi (${queue.size})"
        }
    }

    private fun playCurrent() {
        val r = renderer
        if (r == null) {
            b.npTitle.text = "Chưa tìm thấy SMT1.3"
            return
        }
        if (currentIndex < 0 || currentIndex >= queue.size) return
        val t = queue[currentIndex]
        b.npTitle.text = "Đang tải..."
        b.npUploader.text = t.uploader
        lifecycleScope.launch { ImageLoader.into(b.npArt, t.thumbUrl) }
        lifecycleScope.launch {
            try {
                val res = Yt.resolve(t.id)
                Upnp.setAndPlay(r, res.streamUrl, res.title.ifEmpty { t.title }, res.uploader.ifEmpty { t.uploader }, res.thumbUrl, res.mime)
                b.npTitle.text = res.title.ifEmpty { t.title }
                currentRelatedId = res.relatedId
                prevState = "PLAYING"
            } catch (e: Exception) {
                b.npTitle.text = "Lỗi phát: ${e.message}"
            }
        }
    }

    private fun next() {
        if (currentIndex < queue.size - 1) {
            currentIndex++
            playCurrent()
        } else {
            onTrackEnded()
        }
    }

    private fun onTrackEnded() {
        if (currentIndex < queue.size - 1) {
            currentIndex++
            playCurrent()
        } else if (autoplay) {
            val rel = currentRelatedId
            if (rel != null) {
                queue.add(Track(rel, "(đang tải…)", "", "https://i.ytimg.com/vi/$rel/mqdefault.jpg", 0))
                currentRelatedId = null
                currentIndex = queue.size - 1
                playCurrent()
            }
        }
    }

    private fun prev() {
        if (currentIndex > 0) {
            currentIndex--
            playCurrent()
        }
    }

    private fun togglePlayPause() {
        val r = renderer ?: return
        val action = if (prevState == "PLAYING") "pause" else "play"
        lifecycleScope.launch { runCatching { Upnp.control(r, action) } }
    }

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = lifecycleScope.launch {
            while (isActive) {
                val r = renderer
                if (r != null) {
                    val st = runCatching { Upnp.status(r) }.getOrNull()
                    if (st != null) {
                        if (!userSeeking) {
                            b.seekBar.max = if (st.durSec > 0) st.durSec else 0
                            b.seekBar.progress = st.relSec.coerceAtMost(b.seekBar.max)
                        }
                        b.curTime.text = fmtDur(st.relSec.toLong())
                        b.totTime.text = fmtDur(st.durSec.toLong())
                        b.btnPlayPause.setIconResource(
                            if (st.state == "PLAYING") R.drawable.ic_pause else R.drawable.ic_play
                        )
                        // tu dong chuyen bai khi het
                        if (prevState == "PLAYING" && st.state == "STOPPED") {
                            prevState = st.state
                            onTrackEnded()
                        } else {
                            prevState = st.state
                        }
                    }
                }
                delay(2000)
            }
        }
    }

    private fun showQueue() {
        val rv = RecyclerView(this)
        rv.layoutManager = LinearLayoutManager(this)
        val qa = QueueAdapter { idx ->
            currentIndex = idx
            playCurrent()
        }
        qa.submit(queue)
        rv.adapter = qa
        AlertDialog.Builder(this)
            .setTitle("Hàng đợi (${queue.size})")
            .setView(rv)
            .setPositiveButton("Đóng", null)
            .setNeutralButton("Xóa hết") { _, _ ->
                queue.clear(); currentIndex = -1
                renderer?.let { r -> lifecycleScope.launch { runCatching { Upnp.control(r, "stop") } } }
                b.npTitle.text = "— chưa phát —"
            }
            .show()
    }

    override fun onDestroy() {
        super.onDestroy()
        pollJob?.cancel()
        try { multicastLock?.release() } catch (e: Exception) {}
    }
}
