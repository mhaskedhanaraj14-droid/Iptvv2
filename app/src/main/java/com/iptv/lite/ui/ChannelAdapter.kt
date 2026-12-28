package com.iptv.lite.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.iptv.lite.R
import com.iptv.lite.data.Channel

/**
 * Text-only RecyclerView adapter for ultra-fast scrolling and minimal memory usage.
 * Zero logos, thumbnails, or image allocations.
 */
class ChannelAdapter(
    private val onChannelSelected: (Channel, Int) -> Unit
) : RecyclerView.Adapter<ChannelAdapter.ChannelViewHolder>() {

    private var channels: List<Channel> = emptyList()
    private var playingUrl: String = ""

    fun submitChannels(newChannels: List<Channel>, currentPlayingUrl: String) {
        channels = newChannels
        playingUrl = currentPlayingUrl
        notifyDataSetChanged()
    }

    fun setPlayingUrl(url: String) {
        if (playingUrl == url) return
        val oldUrl = playingUrl
        playingUrl = url
        for (i in channels.indices) {
            val chUrl = channels[i].url
            if (chUrl == oldUrl || chUrl == url) {
                notifyItemChanged(i)
            }
        }
    }

    fun getChannelAt(position: Int): Channel? = channels.getOrNull(position)

    fun indexOfUrl(url: String): Int {
        if (url.isEmpty()) return -1
        for (i in channels.indices) {
            if (channels[i].url == url) return i
        }
        return -1
    }

    override fun getItemCount(): Int = channels.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChannelViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_channel, parent, false)
        return ChannelViewHolder(view)
    }

    override fun onBindViewHolder(holder: ChannelViewHolder, position: Int) {
        val channel = channels[position]
        val isPlaying = channel.url == playingUrl
        holder.bind(position + 1, channel, isPlaying)
    }

    inner class ChannelViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val indexText: TextView = itemView.findViewById(R.id.channelIndexText)
        private val nameText: TextView = itemView.findViewById(R.id.channelNameText)
        private val playingBadge: TextView = itemView.findViewById(R.id.playingBadge)

        init {
            itemView.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) {
                    channels.getOrNull(pos)?.let { ch ->
                        onChannelSelected(ch, pos)
                    }
                }
            }
        }

        fun bind(displayNumber: Int, channel: Channel, isPlaying: Boolean) {
            indexText.text = String.format(java.util.Locale.US, "%d", displayNumber)
            nameText.text = channel.name
            itemView.isActivated = isPlaying
            playingBadge.visibility = if (isPlaying) View.VISIBLE else View.GONE
        }
    }
}
