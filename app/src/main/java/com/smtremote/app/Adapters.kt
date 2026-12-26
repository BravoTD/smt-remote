package com.smtremote.app

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.smtremote.app.databinding.ItemQueueBinding
import com.smtremote.app.databinding.ItemResultBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

fun fmtDur(sec: Long): String {
    if (sec <= 0) return ""
    val m = sec / 60
    val s = sec % 60
    return "%d:%02d".format(m, s)
}

/** Danh sach bai hat (ket qua tim, yeu thich, trong playlist) */
class TrackAdapter(
    private val scope: CoroutineScope,
    private val onPlay: (Track) -> Unit,
    private val onMenu: (Track, View) -> Unit
) : RecyclerView.Adapter<TrackAdapter.VH>() {

    private val items = ArrayList<Track>()

    fun submit(list: List<Track>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    inner class VH(val b: ItemResultBinding) : RecyclerView.ViewHolder(b.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemResultBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.b.title.text = item.title
        val d = fmtDur(item.durationSec)
        holder.b.sub.text = if (d.isEmpty()) item.uploader else "${item.uploader} • $d"
        holder.b.thumb.setImageDrawable(null)
        scope.launch { ImageLoader.into(holder.b.thumb, item.thumbUrl) }
        holder.b.root.setOnClickListener { onPlay(item) }
        holder.b.menuBtn.setOnClickListener { onMenu(item, holder.b.menuBtn) }
    }

    override fun getItemCount(): Int = items.size
}

/** Hang doi dang phat */
class QueueAdapter(
    private val onClick: (Int) -> Unit
) : RecyclerView.Adapter<QueueAdapter.VH>() {

    private val items = ArrayList<Track>()

    fun submit(list: List<Track>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    inner class VH(val b: ItemQueueBinding) : RecyclerView.ViewHolder(b.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemQueueBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val t = items[position]
        holder.b.qTitle.text = "${position + 1}. ${t.title}"
        holder.b.root.setOnClickListener { onClick(position) }
    }

    override fun getItemCount(): Int = items.size
}

/** Danh sach kenh theo doi */
class ChannelsAdapter(
    private val onClick: (Channel) -> Unit,
    private val onMenu: (Channel, View) -> Unit
) : RecyclerView.Adapter<ChannelsAdapter.VH>() {

    private val items = ArrayList<Channel>()

    fun submit(list: List<Channel>) {
        items.clear(); items.addAll(list); notifyDataSetChanged()
    }

    inner class VH(val b: ItemQueueBinding) : RecyclerView.ViewHolder(b.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemQueueBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val c = items[position]
        holder.b.qTitle.text = "📺  ${c.name}"
        holder.b.root.setOnClickListener { onClick(c) }
        holder.b.root.setOnLongClickListener { onMenu(c, holder.b.root); true }
    }

    override fun getItemCount(): Int = items.size
}

/** Danh sach cac playlist (theo ten) */
class PlaylistsAdapter(
    private val onClick: (String) -> Unit,
    private val onMenu: (String, View) -> Unit
) : RecyclerView.Adapter<PlaylistsAdapter.VH>() {

    private val names = ArrayList<String>()

    fun submit(list: List<String>) {
        names.clear()
        names.addAll(list)
        notifyDataSetChanged()
    }

    inner class VH(val b: ItemQueueBinding) : RecyclerView.ViewHolder(b.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemQueueBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val name = names[position]
        holder.b.qTitle.text = "🎵  $name"
        holder.b.root.setOnClickListener { onClick(name) }
        holder.b.root.setOnLongClickListener { onMenu(name, holder.b.root); true }
    }

    override fun getItemCount(): Int = names.size
}
