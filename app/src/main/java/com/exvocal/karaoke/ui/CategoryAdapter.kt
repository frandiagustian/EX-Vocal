package com.exvocal.karaoke.ui

import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.exvocal.karaoke.R
import com.exvocal.karaoke.data.KaraokeRepository

class CategoryAdapter(
    private val categories: List<KaraokeRepository.Category>,
    private val onClick: (KaraokeRepository.Category) -> Unit
) : RecyclerView.Adapter<CategoryAdapter.CatViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CatViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_category, parent, false)
        return CatViewHolder(view)
    }

    override fun onBindViewHolder(holder: CatViewHolder, position: Int) {
        holder.bind(categories[position])
    }

    override fun getItemCount(): Int = categories.size

    inner class CatViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val card: FrameLayout = itemView.findViewById(R.id.categoryCard)
        private val tvName: TextView = itemView.findViewById(R.id.tvCategoryName)

        fun bind(cat: KaraokeRepository.Category) {
            tvName.text = cat.name
            val radius = itemView.resources.displayMetrics.density * 14f

            val normal = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(cat.startColor, cat.endColor)
            ).apply {
                cornerRadius = radius
            }

            val focused = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(cat.startColor, cat.endColor)
            ).apply {
                cornerRadius = radius
                setStroke((itemView.resources.displayMetrics.density * 3).toInt(), 0xFFFFFFFF.toInt())
            }

            val states = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), focused)
                addState(intArrayOf(), normal)
            }
            card.background = states
            card.setOnClickListener { onClick(cat) }
        }
    }
}
