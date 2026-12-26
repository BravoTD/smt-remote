package com.smtremote.app

import android.net.wifi.WifiManager
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.PopupMenu
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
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
    private lateinit var relatedAdapter: TrackAdapter
    private lateinit var playlistsAdapter: PlaylistsAdapter
    private lateinit var channelsAdapter: ChannelsAdapter

    private var renderer: Renderer? = null
    private val queue = ArrayList<Track>()
    private var currentIndex = -1
    private var currentRelatedId: String? = null
    private var currentChannel: Channel? = null
    private val autoplay = true

    private var userSeeking = false
    private var userSeekingBig = false
    private var prevState = "UNKNOWN"
    private var pollJob: Job? = null
    private var multicastLock: WifiManager.MulticastLock? = null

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
        relatedAdapter = TrackAdapter(lifecycleScope, onPlay = { playSingleNow(it) }, onMenu = { t, v -> showTrackMenu(t, v) })
        playlistsAdapter = PlaylistsAdapter(onClick = { openPlaylist(it) }, onMenu = { name, v -> showPlaylistMenu(name, v) })
        channelsAdapter = ChannelsAdapter(onClick = { openChannel(it) }, onMenu = { c, v -> showChannelMenu(c, v) })

        b.resultsList.layoutManager = LinearLayoutManager(this)
        b.resultsList.adapter = trackAdapter
        b.relatedList.layoutManager = LinearLayoutManager(this)
        b.relatedList.adapter = relatedAdapter

        b.toolbar.inflateMenu(R.menu.main_menu)
        b.toolbar.setOnMenuItemClickListener { mi ->
            when (mi.itemId) {
                R.id.menu_search -> { showSearch(); true }
                R.id.menu_faves -> { showFaves(); true }
                R.id.menu_playlists -> { showPlaylists(); true }
                R.id.menu_channels -> { showChannels(); true }
                else -> false
            }
        }

        b.searchButton.setOnClickListener { doSearch() }
        b.searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) { doSearch(); true } else false
        }

        // dieu khien (ca mini + fullscreen)
        b.btnPlayPause.setOnClickListener { togglePlayPause() }
        b.btnNext.setOnClickListener { next() }
        b.btnPrev.setOnClickListener { prev() }
        b.btnQueue.setOnClickListener { showQueue() }
        b.btnPlayPauseBig.setOnClickListener { togglePlayPause() }
        b.btnNextBig.setOnClickListener { next() }
        b.btnPrevBig.setOnClickListener { prev() }

        // phong to / thu nho man hinh phat
        b.npCard.setOnClickListener { expandPlayer() }
        b.btnCollapse.setOnClickListener { collapsePlayer() }
        b.btnSubscribe.setOnClickListener { toggleSubscribe() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (b.playerPanel.visibility == View.VISIBLE) collapsePlayer()
                else { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
            }
        })

        setupSeek(b.seekBar) { userSeeking = it }
        setupSeek(b.seekBarBig) { userSeekingBig = it }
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

    private fun setupSeek(sb: SeekBar, setFlag: (Boolean) -> Unit) {
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {}
            override fun onStartTrackingTouch(s: SeekBar) { setFlag(true) }
            override fun onStopTrackingTouch(s: SeekBar) {
                setFlag(false)
                val r = renderer ?: return
                lifecycleScope.launch { runCatching { Upnp.seek(r, s.progress) } }
            }
        })
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun acquireMulticast() {
        try {
            val wifi = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
            multicastLock = wifi.createMulticastLock("smtremote").apply { setReferenceCounted(true); acquire() }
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

    // ---------- expand / collapse ----------
    private fun expandPlayer() {
        if (currentIndex < 0) return
        b.playerPanel.visibility = View.VISIBLE
    }
    private fun collapsePlayer() { b.playerPanel.visibility = View.GONE }

    // ---------- list / modes ----------
    private fun setList(list: List<Track>) {
        displayed = list
        b.resultsList.adapter = trackAdapter
        trackAdapter.submit(list)
    }

    private fun showSearch() { mode = Mode.SEARCH; b.toolbar.title = "SMT Remote"; setList(lastResults) }

    private fun showFaves() {
        mode = Mode.FAVES; b.toolbar.title = "Yêu thích"
        val f = Store.getFaves(); setList(f)
        if (f.isEmpty()) toast("Chưa có bài yêu thích")
    }

    private fun showPlaylists() {
        mode = Mode.SEARCH; b.toolbar.title = "Playlist"
        displayed = emptyList()
        b.resultsList.adapter = playlistsAdapter
        val names = Store.playlistNames(); playlistsAdapter.submit(names)
        if (names.isEmpty()) toast("Chưa có playlist (dùng ⋮ của bài để tạo)")
    }

    private fun showChannels() {
        mode = Mode.SEARCH; b.toolbar.title = "Kênh theo dõi"
        displayed = emptyList()
        b.resultsList.adapter = channelsAdapter
        val subs = Store.getSubs(); channelsAdapter.submit(subs)
        if (subs.isEmpty()) toast("Chưa theo dõi kênh nào (bấm Theo dõi ở màn hình phát)")
    }

    private fun openPlaylist(name: String) {
        mode = Mode.PLAYLIST; openPlaylistName = name; b.toolbar.title = name
        setList(Store.getPlaylist(name))
    }

    private fun openChannel(c: Channel) {
        mode = Mode.SEARCH; b.toolbar.title = c.name
        b.statusText.visibility = View.VISIBLE; b.statusText.text = "Đang tải kênh..."
        lifecycleScope.launch {
            val vids = runCatching { Yt.channelVideos(c.url, c.name) }.getOrDefault(emptyList())
            setList(vids)
            b.statusText.visibility = View.GONE
            if (vids.isEmpty()) toast("Không tải được video của kênh")
        }
    }

    private fun doSearch() {
        val q = b.searchInput.text.toString().trim()
        if (q.isEmpty()) return
        b.statusText.visibility = View.VISIBLE; b.statusText.text = "Đang tìm..."
        lifecycleScope.launch {
            try {
                val list = Yt.search(q)
                lastResults = list; mode = Mode.SEARCH; b.toolbar.title = "SMT Remote"
                setList(list)
                b.statusText.visibility = View.GONE
                if (list.isEmpty()) { b.statusText.visibility = View.VISIBLE; b.statusText.text = "Không có kết quả" }
            } catch (e: Exception) {
                b.statusText.visibility = View.VISIBLE; b.statusText.text = "Lỗi tìm kiếm: ${e.message}"
            }
        }
    }

    // ---------- playback ----------
    private fun playFromList(t: Track) {
        val idx = displayed.indexOfFirst { it.id == t.id }
        if (idx >= 0) { queue.clear(); queue.addAll(displayed); currentIndex = idx }
        else { queue.add(t); currentIndex = queue.size - 1 }
        playCurrent()
    }

    private fun playSingleNow(t: Track) {
        queue.add(t); currentIndex = queue.size - 1; playCurrent()
    }

    private fun addToQueue(t: Track) {
        queue.add(t)
        if (currentIndex == -1) { currentIndex = 0; playCurrent() }
        else toast("Đã thêm vào hàng đợi (${queue.size})")
    }

    private fun setNowPlayingTitles(title: String, uploader: String) {
        b.npTitle.text = title; b.npUploader.text = uploader
        b.npTitleBig.text = title; b.npUploaderBig.text = uploader
    }

    private fun playCurrent() {
        val r = renderer
        if (r == null) { setNowPlayingTitles("Chưa tìm thấy SMT1.3", ""); return }
        if (currentIndex < 0 || currentIndex >= queue.size) return
        val t = queue[currentIndex]
        setNowPlayingTitles("Đang tải...", t.uploader)
        lifecycleScope.launch { ImageLoader.into(b.npArt, t.thumbUrl) }
        lifecycleScope.launch { ImageLoader.into(b.npArtBig, t.thumbUrl) }
        lifecycleScope.launch {
            try {
                val res = Yt.resolve(t.id)
                Upnp.setAndPlay(r, res.streamUrl, res.title.ifEmpty { t.title }, res.uploader.ifEmpty { t.uploader }, res.thumbUrl, res.mime)
                setNowPlayingTitles(res.title.ifEmpty { t.title }, res.uploader.ifEmpty { t.uploader })
                currentRelatedId = res.relatedId
                relatedAdapter.submit(res.related)
                currentChannel = if (!res.uploaderUrl.isNullOrBlank()) Channel(res.uploader, res.uploaderUrl) else null
                updateSubscribeBtn()
                prevState = "PLAYING"
            } catch (e: Exception) {
                setNowPlayingTitles("Lỗi phát: ${e.message}", "")
            }
        }
    }

    private fun next() { if (currentIndex < queue.size - 1) { currentIndex++; playCurrent() } else onTrackEnded() }

    private fun onTrackEnded() {
        if (currentIndex < queue.size - 1) { currentIndex++; playCurrent() }
        else if (autoplay) {
            val rel = currentRelatedId
            if (rel != null) {
                queue.add(Track(rel, "(đang tải…)", "", "https://i.ytimg.com/vi/$rel/mqdefault.jpg", 0))
                currentRelatedId = null; currentIndex = queue.size - 1; playCurrent()
            }
        }
    }

    private fun prev() { if (currentIndex > 0) { currentIndex--; playCurrent() } }

    private fun togglePlayPause() {
        val r = renderer ?: return
        val action = if (prevState == "PLAYING") "pause" else "play"
        lifecycleScope.launch { runCatching { Upnp.control(r, action) } }
    }

    private fun updateSubscribeBtn() {
        val ch = currentChannel
        if (ch == null || ch.url.isBlank()) { b.btnSubscribe.visibility = View.GONE; return }
        b.btnSubscribe.visibility = View.VISIBLE
        b.btnSubscribe.text = if (Store.isSub(ch.url)) "Đang theo dõi" else "Theo dõi"
    }

    private fun toggleSubscribe() {
        val ch = currentChannel ?: return
        val now = Store.toggleSub(ch)
        toast(if (now) "Đã theo dõi ${ch.name}" else "Đã bỏ theo dõi")
        updateSubscribeBtn()
    }

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = lifecycleScope.launch {
            while (isActive) {
                val r = renderer
                if (r != null) {
                    val st = runCatching { Upnp.status(r) }.getOrNull()
                    if (st != null) {
                        val maxv = if (st.durSec > 0) st.durSec else 0
                        if (!userSeeking) { b.seekBar.max = maxv; b.seekBar.progress = st.relSec.coerceAtMost(maxv) }
                        if (!userSeekingBig) { b.seekBarBig.max = maxv; b.seekBarBig.progress = st.relSec.coerceAtMost(maxv) }
                        val cur = fmtDur(st.relSec.toLong()); val tot = fmtDur(st.durSec.toLong())
                        b.curTime.text = cur; b.totTime.text = tot
                        b.curTimeBig.text = cur; b.totTimeBig.text = tot
                        val icon = if (st.state == "PLAYING") R.drawable.ic_pause else R.drawable.ic_play
                        b.btnPlayPause.setIconResource(icon); b.btnPlayPauseBig.setIconResource(icon)
                        if (prevState == "PLAYING" && st.state == "STOPPED") { prevState = st.state; onTrackEnded() }
                        else prevState = st.state
                    }
                }
                delay(2000)
            }
        }
    }

    // ---------- context menus ----------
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
                1 -> playSingleNow(t)
                2 -> addToQueue(t)
                3 -> { val now = Store.toggleFav(t); toast(if (now) "Đã thêm Yêu thích" else "Đã bỏ Yêu thích"); if (mode == Mode.FAVES) showFaves() }
                4 -> choosePlaylist(t)
                5 -> { Store.removeFav(t.id); showFaves() }
                6 -> openPlaylistName?.let { Store.removeFromPlaylist(it, t.id); openPlaylist(it) }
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
            }.show()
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
                    if (t != null) { Store.addToPlaylist(name, t); toast("Đã tạo & thêm vào \"$name\"") } else toast("Đã tạo \"$name\"")
                }
            }.setNegativeButton("Hủy", null).show()
    }

    private fun showPlaylistMenu(name: String, anchor: View) {
        val pm = PopupMenu(this, anchor)
        pm.menu.add(0, 1, 0, "Phát tất cả")
        pm.menu.add(0, 2, 1, "Xóa playlist")
        pm.setOnMenuItemClickListener { mi ->
            when (mi.itemId) {
                1 -> {
                    val tracks = Store.getPlaylist(name)
                    if (tracks.isNotEmpty()) { queue.clear(); queue.addAll(tracks); currentIndex = 0; playCurrent() } else toast("Playlist trống")
                }
                2 -> { Store.deletePlaylist(name); showPlaylists() }
            }
            true
        }
        pm.show()
    }

    private fun showChannelMenu(c: Channel, anchor: View) {
        val pm = PopupMenu(this, anchor)
        pm.menu.add(0, 1, 0, "Mở kênh")
        pm.menu.add(0, 2, 1, "Bỏ theo dõi")
        pm.setOnMenuItemClickListener { mi ->
            when (mi.itemId) {
                1 -> openChannel(c)
                2 -> { Store.removeSub(c.url); showChannels() }
            }
            true
        }
        pm.show()
    }

    private fun showQueue() {
        val rv = RecyclerView(this)
        rv.layoutManager = LinearLayoutManager(this)
        val qa = QueueAdapter { idx -> currentIndex = idx; playCurrent() }
        qa.submit(queue); rv.adapter = qa
        AlertDialog.Builder(this)
            .setTitle("Hàng đợi (${queue.size})")
            .setView(rv)
            .setPositiveButton("Đóng", null)
            .setNeutralButton("Xóa hết") { _, _ ->
                queue.clear(); currentIndex = -1
                renderer?.let { r -> lifecycleScope.launch { runCatching { Upnp.control(r, "stop") } } }
                setNowPlayingTitles("— chưa phát —", "")
            }.show()
    }

    override fun onDestroy() {
        super.onDestroy()
        pollJob?.cancel()
        try { multicastLock?.release() } catch (e: Exception) {}
    }
}
