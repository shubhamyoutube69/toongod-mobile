package com.toongod.mobile.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.toongod.mobile.data.model.SeriesSummary
import com.toongod.mobile.databinding.ItemSeriesCardBinding

/**
 * Touch grid adapter for Latest Updates, Search Results, Favorites, and History.
 */
class SeriesAdapter(
    private var spanCount: Int,
    private val onClick: (SeriesSummary) -> Unit,
    private val onNearEnd: () -> Unit
) : ListAdapter<SeriesSummary, SeriesAdapter.SeriesViewHolder>(DIFF) {

    fun updateSpanCount(newSpanCount: Int) {
        spanCount = newSpanCount
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SeriesViewHolder {
        val binding = ItemSeriesCardBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return SeriesViewHolder(binding)
    }

    override fun onBindViewHolder(holder: SeriesViewHolder, position: Int) {
        holder.bind(getItem(position), position)
    }

    inner class SeriesViewHolder(
        private val binding: ItemSeriesCardBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: SeriesSummary, position: Int) {
            binding.tvTitle.text = item.title
            binding.tvSubtitle.text = item.latestChapter.ifEmpty { item.badgeText }

            val badge = item.badgeText.ifEmpty {
                if (item.rating.isNotEmpty()) "★ ${item.rating}" else ""
            }
            if (badge.isNotEmpty()) {
                binding.tvBadge.visibility = View.VISIBLE
                binding.tvBadge.text = badge
            } else {
                binding.tvBadge.visibility = View.GONE
            }

            binding.ivCover.load(item.coverUrl) {
                crossfade(true)
            }

            binding.root.setOnClickListener { onClick(item) }

            if (position >= itemCount - spanCount) {
                onNearEnd()
            }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<SeriesSummary>() {
            override fun areItemsTheSame(oldItem: SeriesSummary, newItem: SeriesSummary): Boolean =
                oldItem.url == newItem.url

            override fun areContentsTheSame(oldItem: SeriesSummary, newItem: SeriesSummary): Boolean =
                oldItem == newItem
        }
    }
}
