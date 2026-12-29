package com.exvocal.karaoke.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.exvocal.karaoke.R
import com.exvocal.karaoke.model.Song
import com.exvocal.karaoke.model.SongSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL

class SongAdapter(
    private val onPlayClick: (Song, Int) -> Unit,
    private val onSecondaryClick: (Song, Int) -> Unit
) : RecyclerView.Adapter<SongAdapter.SongViewHolder>() {

    companion object {
        private val thumbCache = LruCache<String, Bitmap>(80)
    }

    private val items = mutableListOf<Song>()
    private val adapterScope = CoroutineScope(Dispatchers.Main)
    var isQueueMode: Boolean = false

    fun submitList(newItems: List<Song>, queueMode: Boolean = false) {
        isQueueMode = queueMode
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SongViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_song, parent, false)
        return SongViewHolder(view)
    }

    override fun onBindViewHolder(holder: SongViewHolder, position: Int) {
        holder.bind(items[position], position)
    }

    override fun getItemCount(): Int = items.size

    inner class SongViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val ivThumbnail: ImageView = itemView.findViewById(R.id.ivThumbnail)
        private val tvBadge: TextView = itemView.findViewById(R.id.tvBadge)
        private val tvTitle: TextView = itemView.findViewById(R.id.tvTitle)
        private val tvArtist: TextView = itemView.findViewById(R.id.tvArtist)
        private val btnPlay: Button = itemView.findViewById(R.id.btnPlay)
        private val btnSecondary: Button = itemView.findViewById(R.id.btnSecondary)
        private var thumbJob: Job? = null

        fun bind(song: Song, position: Int) {
            tvBadge.text = if (isQueueMode) "#${position + 1}" else song.badge
            tvTitle.text = song.title
            tvArtist.text = song.artist

            btnPlay.text = itemView.context.getString(R.string.play_now)
            btnSecondary.text = if (isQueueMode) "Hapus" else itemView.context.getString(R.string.add_queue)

            btnPlay.setOnClickListener { onPlayClick(song, position) }
            btnSecondary.setOnClickListener { onSecondaryClick(song, position) }

            thumbJob?.cancel()
            val videoId = song.youtubeVideoId
            if (song.source == SongSource.YOUTUBE && !videoId.isNullOrBlank()) {
                val cached = thumbCache.get(videoId)
                if (cached != null) {
                    ivThumbnail.setImageBitmap(cached)
                } else {
                    ivThumbnail.setImageResource(R.drawable.ic_app_logo)
                    thumbJob = adapterScope.launch {
                        val bmp = withContext(Dispatchers.IO) {
                            try {
                                val url = URL("https://i.ytimg.com/vi/$videoId/mqdefault.jpg")
                                url.openStream().use { BitmapFactory.decodeStream(it) }
                            } catch (_: Exception) {
                                null
                            }
                        }
                        if (bmp != null) {
                            thumbCache.put(videoId, bmp)
                            ivThumbnail.setImageBitmap(bmp)
                        }
                    }
                }
            } else {
                ivThumbnail.setImageResource(R.drawable.ic_app_logo)
            }
        }
    }
}
