package com.juanlu.leaptv

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil.dispose
import coil.load

class CategoryAdapter(
    private val onClick: (Int) -> Unit,
) : RecyclerView.Adapter<CategoryAdapter.VH>() {

    var items: List<String> = emptyList()
        set(value) { field = value; notifyDataSetChanged() }
    var selected: Int = 0
        set(value) {
            val old = field; field = value
            notifyItemChanged(old); notifyItemChanged(value)
        }

    class VH(val text: TextView) : RecyclerView.ViewHolder(text)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_category, parent, false) as TextView)

    override fun getItemCount() = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.text.text = items[position]
        holder.text.isSelected = position == selected
        holder.text.setOnClickListener { onClick(holder.bindingAdapterPosition) }
    }
}

class ChannelAdapter(
    private val onClick: (Channel) -> Unit,
    private val onLongClick: (Channel) -> Unit,
    private val isFavorite: (Channel) -> Boolean,
) : RecyclerView.Adapter<ChannelAdapter.VH>() {

    var items: List<Channel> = emptyList()
        set(value) { field = value; notifyDataSetChanged() }
    var playingKey: String? = null
    /** Programa que echan ahora en el canal (guía), o null si no se sabe. */
    var nowPlaying: (Channel) -> String? = { null }
        set(value) { field = value; notifyDataSetChanged() }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val number: TextView = v.findViewById(R.id.number)
        val initials: TextView = v.findViewById(R.id.initials)
        val logo: ImageView = v.findViewById(R.id.logo)
        val name: TextView = v.findViewById(R.id.name)
        val badge: TextView = v.findViewById(R.id.badge)
        val fav: TextView = v.findViewById(R.id.fav)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_channel, parent, false))

    override fun getItemCount() = items.size

    override fun onBindViewHolder(h: VH, position: Int) {
        val ch = items[position]
        h.number.text = (position + 1).toString()
        val now = nowPlaying(ch)
        h.name.text = if (now == null) ch.name else android.text.SpannableString(ch.name + "\n" + now).apply {
            val from = ch.name.length + 1
            setSpan(android.text.style.RelativeSizeSpan(0.72f), from, length, 0)
            setSpan(android.text.style.ForegroundColorSpan(0xFF94A3B8.toInt()), from, length, 0)
        }
        h.initials.text = ch.name.split(' ').filter { it.isNotBlank() }.take(2)
            .joinToString("") { it.take(1).uppercase() }
        h.initials.visibility = View.VISIBLE
        h.logo.dispose()
        h.logo.setImageDrawable(null)
        if (ch.logo.isNotBlank()) {
            h.logo.load(ch.logo) {
                crossfade(true)
                listener(onSuccess = { _, _ -> h.initials.visibility = View.INVISIBLE })
            }
        }
        h.badge.visibility = if (ch.isNative) View.GONE else View.VISIBLE
        h.fav.visibility = if (isFavorite(ch)) View.VISIBLE else View.GONE
        h.itemView.isActivated = ch.key == playingKey
        h.itemView.setOnClickListener { onClick(ch) }
        h.itemView.setOnLongClickListener { onLongClick(ch); true }
    }
}
