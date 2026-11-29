package com.toongod.mobile.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.toongod.mobile.R
import com.toongod.mobile.data.model.ChapterInfo
import com.toongod.mobile.data.util.UrlHelper
import com.toongod.mobile.databinding.ItemChapterBinding

/**
 * Shared touch chapter row adapter and binder used in Chapter Picker and Series Details.
 */
class ChapterListAdapter(
    private val onChapterClick: (ChapterInfo) -> Unit
) : RecyclerView.Adapter<ChapterListAdapter.ChapterViewHolder>() {

    private var chapters: List<ChapterInfo> = emptyList()
    private var readKeys: Set<String> = emptySet()
    private var resumeChapterKey: String? = null

    fun submitData(
        chapters: List<ChapterInfo>,
        readKeys: Set<String>,
        resumeChapterKey: String?
    ) {
        this.chapters = chapters
        this.readKeys = readKeys
        this.resumeChapterKey = resumeChapterKey
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = chapters.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChapterViewHolder {
        val binding = ItemChapterBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ChapterViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ChapterViewHolder, position: Int) {
        bindChapterRow(holder.binding, chapters[position], readKeys, resumeChapterKey, onChapterClick)
    }

    class ChapterViewHolder(val binding: ItemChapterBinding) : RecyclerView.ViewHolder(binding.root)

    companion object {
        fun bindChapterRow(
            binding: ItemChapterBinding,
            chapter: ChapterInfo,
            readKeys: Set<String>,
            resumeChapterKey: String?,
            onClick: (ChapterInfo) -> Unit
        ) {
            val context = binding.root.context
            val key = UrlHelper.pathKey(chapter.url)
            val isResume = key == resumeChapterKey
            val isRead = key in readKeys

            binding.tvChapterTitle.text = chapter.title
            binding.tvChapterDate.text = chapter.releaseDate
            binding.tvChapterDate.visibility =
                if (chapter.releaseDate.isBlank()) View.GONE else View.VISIBLE

            when {
                isResume -> {
                    binding.tvChapterTitle.setTextColor(ContextCompat.getColor(context, R.color.mob_accent))
                    binding.tvChapterBadge.visibility = View.VISIBLE
                    binding.tvChapterBadge.text = "RESUME"
                    binding.tvChapterBadge.setTextColor(ContextCompat.getColor(context, R.color.mob_accent))
                }
                isRead -> {
                    binding.tvChapterTitle.setTextColor(ContextCompat.getColor(context, R.color.mob_read_text))
                    binding.tvChapterBadge.visibility = View.VISIBLE
                    binding.tvChapterBadge.text = "READ"
                    binding.tvChapterBadge.setTextColor(ContextCompat.getColor(context, R.color.mob_read_text))
                }
                else -> {
                    binding.tvChapterTitle.setTextColor(ContextCompat.getColor(context, R.color.mob_text_primary))
                    binding.tvChapterBadge.visibility = View.GONE
                }
            }

            binding.root.setOnClickListener { onClick(chapter) }
        }
    }
}
