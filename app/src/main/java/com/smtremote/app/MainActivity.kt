package com.smtremote.app

import android.net.wifi.WifiManager
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.PopupMenu
import android.widget.SeekBar
import android.widget.Toast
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
    private lateinit var trackAdapter: TrackAdapter
    private lateinit var playlistsAdapter: PlaylistsAdapter

    private var renderer: Renderer? = null
    private val queue = ArrayList<Track>()
    private var currentIndex = -1
    private var currentRelatedId: String? = null
    private val autoplay = true

    private var userSeeking = false
    private var prevState = "UNKNOWN"
    private var pollJob: Job? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    // che do hien thi danh sach
    private enum class Mode { SEARCH, FAVES, PLAYLIST }
    private var mode = Mode.SEARCH
    private var openPlaylistName: String? = null
    private var displayed: List<Track> = emptyList()
    private var lastResults: List<Track> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        Store.init(this)

        trackAdapter = TrackAdapter(lifecycleScope, onPlay = { playFromList(it) }, onMenu = { t, v -> showTrackMenu(t, v) })
        playlistsAdapter = PlaylistsAdapter(onClick = { openPlaylist(it) }, onMenu = { name, v -> showPlaylistMenu(name, v) })
        b.resultsList.layoutManager = LinearLayoutManager(this)
        b.resultsList.adapter = trackAdapter

        b.toolbar.inflateMenu(R.menu.main_menu)
        b.toolbar.setOnMenuItemClickListener { mi ->
            when (mi.itemId) {
                R.id.menu_search -> { showSearch(); true }
                R.id.menu_faves -> { showFaves(); true }
                R.id.menu_playlists -> { showPlaylists(); true }
                else -> false
            }
        }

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

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun acquireMulticast() {
        try {
            val wifi = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
            multicastLock = wifi.createMulticastLock("smtremote").apply {
                setReferenceCounted(true); acquire()
            }
        } catch (e: Exception) {}
    }

    private fun discover() {
        b.deviceText.text = "Đang tìm SMT1.3..."
        lifecycleScope.launch {
            val list = runCatching { Upnp.discover() }.getOrDefault(emptyList())
            val pref = list.firstOrNull {
                val n = it.name.lowercase(); n.contains("smt") || n.contains("shanling")
            } ?: list.firstOrNull()
            renderer = pref
            b.deviceText.text = if (pref != null) "Thiết bị: ${pref.name}"
            else "KHÔNG tìm thấy SMT1.3 (cùng Wi-Fi? thử lại)"
            if (pref == null || pref.rcControlUrl == null) {
                b.volumeRow.visibility = View.GONE
            } else {
                val v = runCatching { Upnp.getVolume(pref) }.getOrNull()
                if (v != null) { b.volumeBar.progress = v; b.volumeRow.visibility = View.VISIBLE }
                else b.volumeRow.visibility = View.GONE
            }
        }
    }

    // ---------- Danh sach / che do ----------
    private fun setList(list: List<Track>) {
        displayed = list
        b.resultsList.adapter = trackAdapter
        trackAdapter.submit(list)
    }

    private fun showSearch() {
        mode = Mode.SEARCH
        b.toolbar.title = "SMT Remote"
        setList(lastResults)
    }

    private fun showFaves() {
        mode = Mode.FAVES
        b.toolbar.title = "Yêu thích"
        val f = Store.getFaves()
        setList(f)
        if (f.isEmpty()) toast("Chưa có bài yêu thích")
    }

    private fun showPlaylists() {
        mode = Mode.SEARCH // tam, se bi ghi de ben duoi
        b.toolbar.title = "Playlist"
        val names = Store.playlistNames()
        displayed = emptyList()
        b.resultsList.adapter = playlistsAdapter
        playlistsAdapter.submit(names)
        if (names.isEmpty()) toast("Chưa có playlist nào (dùng menu ⋮ của bài để tạo)")
    }

    private fun openPlaylist(name: String) {
        mode = Mode.PLAYLIST
        openPlaylistName = name
        b.toolbar.title = name
        setList(Store.getPlaylist(name))
    }

    private fun doSearch() {
        val q = b.searchInput.text.toString().trim()
        if (q.isEmpty()) return
        b.statusText.visibility = View.VISIBLE
        b.statusText.text = "Đang tìm..."
        lifecycleScope.launch {
            try {
                val list = Yt.search(q)
                lastResults = list
                mode = Mode.SEARCH
                b.toolbar.title = "SMT Remote"
                setList(list)
                b.statusText.visibility = View.GONE
                if (list.isEmpty()) { b.statusText.visibility = View.VISIBLE; b.statusText.text = "Không có kết quả" }
            } catch (e: Exception) {
                b.statusText.visibility = View.VISIBLE
                b.statusText.text = "Lỗi tìm kiếm: ${e.message}"
            }
        }
    }

    // ---------- Phat ----------
    /** Cham 1 bai: nap ca danh sach dang xem lam hang doi, bat dau tu bai do */
    private fun playFromList(t: Track) {
        val idx = displayed.indexOfFirst { it.id == t.id }
        if (idx >= 0) {
            queue.clear(); queue.addAll(displayed); currentIndex = idx
        } else {
            queue.add(t); currentIndex = queue.size - 1
        }
        playCurrent()
    }

    private fun addToQueue(t: Track) {
        queue.add(t)
        if (currentIndex == -1) { currentIndex = 0; playCurrent() }
        else toast("Đã thêm vào hàng đợi (${queue.size})")
    }

    private fun playCurrent() {
        val r = renderer
        if (r == null) { b.npTitle.text = "Chưa tìm thấy SMT1.3"; return }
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
        if (currentIndex < queue.size - 1) { currentIndex++; playCurrent() } else onTrackEnded()
    }

    private fun onTrackEnded() {
        if (currentIndex < queue.size - 1) { currentIndex++; playCurrent() }
        else if (autoplay) {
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
        if (currentIndex > 0) { currentIndex--; playCurrent() }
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
                        if (prevState == "PLAYING" && st.state == "STOPPED") { prevState = st.state; onTrackEnded() }
                        else prevState = st.state
                    }
                }
                delay(2000)
            }
        }
    }

    // ---------- Menu ngu canh cua bai ----------
    private fun showTrackMenu(t: Track, anchor: View) {
        val pm = PopupMenu(this, anchor)
        val m = pm.menu
        m.add(0, 1, 0, "Phát ngay")
        m.add(0, 2, 1, "Thêm vào hàng đợi")
        m.add(0, 3, 2, if (Store.isFav(t.id)) "Bỏ yêu thích" else "Yêu thích")
        m.add(0, 4, 3, "Thêm vào playlist…")
        if (mode == Mode.FAVES) m.add(0, 5, 4, "Xóa khỏi Yêu thích")
        if (mode == Mode.PLAYLIST) m.add(0, 6, 5, "Xóa khỏi playlist")
        pm.setOnMenuItemClickListener { mi ->
            when (mi.itemId) {
                1 -> playFromList(t)
                2 -> addToQueue(t)
                3 -> { val now = Store.toggleFav(t); toast(if (now) "Đã thêm Yêu thích" else "Đã bỏ Yêu thích"); if (mode == Mode.FAVES) showFaves() }
                4 -> choosePlaylist(t)
                5 -> { Store.removeFav(t.id); showFaves() }
                6 -> { openPlaylistName?.let { Store.removeFromPlaylist(it, t.id); openPlaylist(it) } }
            }
            true
        }
        pm.show()
    }

    private fun choosePlaylist(t: Track) {
        val names = Store.playlistNames()
        val options = names.toMutableList().apply { add("➕ Tạo playlist mới") }
        AlertDialog.Builder(this)
            .setTitle("Thêm vào playlist")
            .setItems(options.toTypedArray()) { _, which ->
                if (which == names.size) promptNewPlaylist(t)
                else { Store.addToPlaylist(names[which], t); toast("Đã thêm vào \"${names[which]}\"") }
            }
            .show()
    }

    private fun promptNewPlaylist(t: Track?) {
        val input = EditText(this).apply { hint = "Tên playlist" }
        AlertDialog.Builder(this)
            .setTitle("Playlist mới")
            .setView(input)
            .setPositiveButton("Tạo") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    Store.createPlaylist(name)
                    if (t != null) { Store.addToPlaylist(name, t); toast("Đã tạo & thêm vào \"$name\"") }
                    else toast("Đã tạo \"$name\"")
                }
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun showPlaylistMenu(name: String, anchor: View) {
        val pm = PopupMenu(this, anchor)
        pm.menu.add(0, 1, 0, "Phát tất cả")
        pm.menu.add(0, 2, 1, "Xóa playlist")
        pm.setOnMenuItemClickListener { mi ->
            when (mi.itemId) {
                1 -> {
                    val tracks = Store.getPlaylist(name)
                    if (tracks.isNotEmpty()) { queue.clear(); queue.addAll(tracks); currentIndex = 0; playCurrent() }
                    else toast("Playlist trống")
                }
                2 -> { Store.deletePlaylist(name); showPlaylists() }
            }
            true
        }
        pm.show()
    }

    private fun showQueue() {
        val rv = RecyclerView(this)
        rv.layoutManager = LinearLayoutManager(this)
        val qa = QueueAdapter { idx -> currentIndex = idx; playCurrent() }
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
