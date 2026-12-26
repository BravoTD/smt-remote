package com.smtremote.app

import android.view.LayoutInflater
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

class ResultsAdapter(
    private val scope: CoroutineScope,
    private val onPlay: (SearchItem) -> Unit,
    private val onAdd: (SearchItem) -> Unit
) : RecyclerView.Adapter<ResultsAdapter.VH>() {

    private val items = ArrayList<SearchItem>()

    fun submit(list: List<SearchItem>) {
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
        holder.b.addBtn.setOnClickListener { onAdd(item) }
    }

    override fun getItemCount(): Int = items.size
}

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
