package com.exvocal.karaoke.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.exvocal.karaoke.R
import com.exvocal.karaoke.model.Song

class QueueAdapter(
    private val onPlayClick: (Song, Int) -> Unit,
    private val onRemoveClick: (Int) -> Unit
) : RecyclerView.Adapter<QueueAdapter.QViewHolder>() {

    private val items = mutableListOf<Song>()

    fun submitList(newItems: List<Song>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): QViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_queue, parent, false)
        return QViewHolder(view)
    }

    override fun onBindViewHolder(holder: QViewHolder, position: Int) {
        holder.bind(items[position], position)
    }

    override fun getItemCount(): Int = items.size

    inner class QViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvIndex: TextView = itemView.findViewById(R.id.tvQIndex)
        private val tvTitle: TextView = itemView.findViewById(R.id.tvQTitle)
        private val tvArtist: TextView = itemView.findViewById(R.id.tvQArtist)
        private val btnPlay: Button = itemView.findViewById(R.id.btnQPlay)
        private val btnRemove: Button = itemView.findViewById(R.id.btnQRemove)

        fun bind(song: Song, position: Int) {
            tvIndex.text = "#${position + 1}"
            tvTitle.text = song.title
            tvArtist.text = song.artist
            btnPlay.setOnClickListener { onPlayClick(song, position) }
            btnRemove.setOnClickListener { onRemoveClick(position) }
        }
    }
}
