package com.toongod.mobile.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.toongod.mobile.data.model.ChapterInfo
import com.toongod.mobile.data.model.SeriesDetails
import com.toongod.mobile.databinding.ItemChapterBinding
import com.toongod.mobile.databinding.ItemDetailsHeaderBinding

/**
 * Single vertically scrolling adapter for phone Series Details (header card + chapters list).
 */
class DetailsAdapter(
    private val onStartContinue: () -> Unit,
    private val onToggleFavorite: () -> Unit,
    private val onOpenComments: () -> Unit,
    private val onToggleSort: () -> Unit,
    private val onChapterClick: (ChapterInfo) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var title: String = ""
    private var coverUrl: String = ""
    private var details: SeriesDetails? = null
    private var displayedChapters: List<ChapterInfo> = emptyList()
    private var readKeys: Set<String> = emptySet()
    private var resumeChapterKey: String? = null
    private var resumeChapterTitle: String? = null
    private var isFavorite: Boolean = false
    private var sortDescending: Boolean = true
    private var synopsisExpanded: Boolean = false

    fun setInitialPreview(title: String, coverUrl: String) {
        this.title = title
        this.coverUrl = coverUrl
        notifyItemChanged(0)
    }

    fun updateState(
        details: SeriesDetails?,
        displayedChapters: List<ChapterInfo>,
        readKeys: Set<String>,
        resumeChapterKey: String?,
        resumeChapterTitle: String?,
        isFavorite: Boolean,
        sortDescending: Boolean
    ) {
        this.details = details
        if (details != null) {
            this.title = details.title
            if (details.coverUrl.isNotBlank()) this.coverUrl = details.coverUrl
        }
        this.displayedChapters = displayedChapters
        this.readKeys = readKeys
        this.resumeChapterKey = resumeChapterKey
        this.resumeChapterTitle = resumeChapterTitle
        this.isFavorite = isFavorite
        this.sortDescending = sortDescending
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = 1 + displayedChapters.size

    override fun getItemViewType(position: Int): Int =
        if (position == 0) TYPE_HEADER else TYPE_CHAPTER

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_HEADER) {
            HeaderViewHolder(ItemDetailsHeaderBinding.inflate(inflater, parent, false))
        } else {
            ChapterListAdapter.ChapterViewHolder(ItemChapterBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        if (holder is HeaderViewHolder) {
            holder.bind()
        } else if (holder is ChapterListAdapter.ChapterViewHolder) {
            val chapter = displayedChapters[position - 1]
            ChapterListAdapter.bindChapterRow(
                binding = holder.binding,
                chapter = chapter,
                readKeys = readKeys,
                resumeChapterKey = resumeChapterKey,
                onClick = onChapterClick
            )
        }
    }

    inner class HeaderViewHolder(
        private val binding: ItemDetailsHeaderBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind() {
            val loaded = details
            binding.tvDetailTitle.text = loaded?.title ?: title
            val activeCover = loaded?.coverUrl?.ifBlank { coverUrl } ?: coverUrl
            if (activeCover.isNotBlank()) {
                binding.ivDetailCover.load(activeCover) { crossfade(true) }
            }

            val genres = loaded?.genres.orEmpty()
            binding.tvDetailGenres.text = genres.joinToString(" • ")
            binding.tvDetailGenres.visibility = if (genres.isEmpty()) View.GONE else View.VISIBLE

            val metaParts = buildList {
                loaded?.status?.takeIf { it.isNotBlank() }?.let { add("Status: $it") }
                loaded?.author?.takeIf { it.isNotBlank() }?.let { add("Author: $it") }
            }
            binding.tvDetailMeta.text = metaParts.joinToString("\n")
            binding.tvDetailMeta.visibility = if (metaParts.isEmpty()) View.GONE else View.VISIBLE

            binding.btnReadAction.isEnabled = displayedChapters.isNotEmpty()
            binding.btnReadAction.alpha = if (displayedChapters.isNotEmpty()) 1f else 0.5f
            binding.btnReadAction.text = if (!resumeChapterTitle.isNullOrBlank()) {
                "Continue: $resumeChapterTitle"
            } else {
                "Start Reading"
            }
            binding.btnReadAction.setOnClickListener { onStartContinue() }

            binding.btnToggleFavorite.text = if (isFavorite) "★ Favorited" else "Add to Favorites"
            binding.btnToggleFavorite.isSelected = isFavorite
            binding.btnToggleFavorite.setOnClickListener { onToggleFavorite() }

            binding.btnSeriesComments.setOnClickListener { onOpenComments() }

            val summary = loaded?.summary.orEmpty()
            binding.tvDetailSynopsis.text = summary.ifBlank { "" }
            binding.tvDetailSynopsis.visibility = if (summary.isBlank()) View.GONE else View.VISIBLE
            binding.tvDetailSynopsis.maxLines = if (synopsisExpanded) Int.MAX_VALUE else 4
            binding.tvDetailSynopsis.setOnClickListener {
                synopsisExpanded = !synopsisExpanded
                binding.tvDetailSynopsis.maxLines = if (synopsisExpanded) Int.MAX_VALUE else 4
            }

            binding.tvChapterCount.text = "Chapters (${displayedChapters.size})"
            binding.btnSortChapters.text = if (sortDescending) "Newest First" else "Oldest First"
            binding.btnSortChapters.setOnClickListener { onToggleSort() }
        }
    }

    companion object {
        private const val TYPE_HEADER = 0
        private const val TYPE_CHAPTER = 1
    }
}
