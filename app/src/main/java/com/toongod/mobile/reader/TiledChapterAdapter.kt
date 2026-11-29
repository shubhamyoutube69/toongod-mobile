package com.toongod.mobile.reader

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.toongod.mobile.databinding.ItemChapterFooterBinding
import com.toongod.mobile.databinding.ItemStripPlaceholderBinding
import com.toongod.mobile.databinding.ItemStripTileBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.max

/**
 * Seamless 0px-gap RecyclerView adapter rendering full-width phone comic slices
 * plus a touch-friendly end-of-chapter footer.
 */
class TiledChapterAdapter(
    private val scope: CoroutineScope,
    private val tileCache: TileBitmapCache,
    initialViewportWidthPx: Int,
    private val onRetryImage: (imageIndex: Int) -> Unit,
    private val onPrevChapter: () -> Unit,
    private val onNextChapter: () -> Unit,
    private val onOpenChapters: () -> Unit,
    private val onOpenComments: () -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    sealed class ReaderItem {
        data class PendingImage(
            val imageIndex: Int,
            val imageUrl: String,
            val errorMessage: String? = null
        ) : ReaderItem()

        data class TileSlice(
            val imageIndex: Int,
            val slice: StripTilePlanner.SourceSlice,
            val file: File
        ) : ReaderItem()

        data class ChapterFooter(
            val chapterTitle: String,
            val hasPrev: Boolean,
            val hasNext: Boolean
        ) : ReaderItem()
    }

    data class ScrollSnapshot(
        val imageIndex: Int,
        val imageProgress: Float
    )

    private val items = mutableListOf<ReaderItem>()
    var viewportWidthPx: Int = initialViewportWidthPx
        private set

    fun setChapterSkeleton(
        imageUrls: List<String>,
        chapterTitle: String,
        hasPrev: Boolean,
        hasNext: Boolean
    ) {
        items.clear()
        imageUrls.forEachIndexed { index, url ->
            items.add(ReaderItem.PendingImage(imageIndex = index, imageUrl = url))
        }
        items.add(ReaderItem.ChapterFooter(chapterTitle = chapterTitle, hasPrev = hasPrev, hasNext = hasNext))
        notifyDataSetChanged()
    }

    fun updateViewportWidth(newWidthPx: Int) {
        if (newWidthPx <= 0 || viewportWidthPx == newWidthPx) return
        viewportWidthPx = newWidthPx
        if (items.isNotEmpty()) {
            notifyItemRangeChanged(0, items.size)
        }
    }

    fun replacePendingWithSlices(
        imageIndex: Int,
        file: File,
        slices: List<StripTilePlanner.SourceSlice>
    ): Int {
        val pendingPos = items.indexOfFirst { it is ReaderItem.PendingImage && it.imageIndex == imageIndex }
        if (pendingPos < 0) return -1

        val sliceItems = slices.map { ReaderItem.TileSlice(imageIndex, it, file) }
        items.removeAt(pendingPos)
        items.addAll(pendingPos, sliceItems)

        if (sliceItems.size == 1) {
            notifyItemChanged(pendingPos)
        } else {
            notifyItemRemoved(pendingPos)
            notifyItemRangeInserted(pendingPos, sliceItems.size)
        }
        return pendingPos
    }

    fun markPendingError(imageIndex: Int, message: String) {
        val pendingPos = items.indexOfFirst { it is ReaderItem.PendingImage && it.imageIndex == imageIndex }
        if (pendingPos < 0) return
        val current = items[pendingPos] as ReaderItem.PendingImage
        items[pendingPos] = current.copy(errorMessage = message)
        notifyItemChanged(pendingPos)
    }

    fun clearPendingError(imageIndex: Int) {
        val pendingPos = items.indexOfFirst { it is ReaderItem.PendingImage && it.imageIndex == imageIndex }
        if (pendingPos < 0) return
        val current = items[pendingPos] as ReaderItem.PendingImage
        items[pendingPos] = current.copy(errorMessage = null)
        notifyItemChanged(pendingPos)
    }

    fun findAdapterTargetForImageProgress(
        targetImageIndex: Int,
        imageProgress: Float
    ): Pair<Int, Int>? {
        val matchingIndices = mutableListOf<Int>()
        val matchingSlices = mutableListOf<StripTilePlanner.SourceSlice>()
        items.forEachIndexed { idx, item ->
            if (item is ReaderItem.TileSlice && item.imageIndex == targetImageIndex) {
                matchingIndices.add(idx)
                matchingSlices.add(item.slice)
            }
        }
        if (matchingSlices.isEmpty()) return null

        val (localSliceIdx, offsetPx) = StripTilePlanner.findScrollTargetWithinImage(
            matchingSlices,
            imageProgress,
            viewportWidthPx
        ) ?: return null
        val adapterPos = matchingIndices.getOrNull(localSliceIdx) ?: return null
        return adapterPos to offsetPx
    }

    fun hasLoadedImage(imageIndex: Int): Boolean =
        items.any { it is ReaderItem.TileSlice && it.imageIndex == imageIndex }

    fun captureScrollSnapshot(layoutManager: LinearLayoutManager): ScrollSnapshot? {
        val firstPos = layoutManager.findFirstVisibleItemPosition()
        if (firstPos == RecyclerView.NO_POSITION || firstPos !in items.indices) return null

        val firstView = layoutManager.findViewByPosition(firstPos) ?: return null
        val scrolledIntoFirst = (-firstView.top).coerceAtLeast(0)

        return when (val item = items[firstPos]) {
            is ReaderItem.TileSlice -> {
                val imageSlices = items.filterIsInstance<ReaderItem.TileSlice>()
                    .filter { it.imageIndex == item.imageIndex }
                var totalHeight = 0
                var yBeforeCurrentSlice = 0
                for (s in imageSlices) {
                    val h = s.slice.computeDestHeightPx(viewportWidthPx)
                    if (s.slice.sliceIndex < item.slice.sliceIndex) {
                        yBeforeCurrentSlice += h
                    }
                    totalHeight += h
                }
                val progress = if (totalHeight > 0) {
                    (yBeforeCurrentSlice + scrolledIntoFirst).toFloat() / totalHeight.toFloat()
                } else {
                    0f
                }
                ScrollSnapshot(
                    imageIndex = item.imageIndex,
                    imageProgress = progress.coerceIn(0f, 1f)
                )
            }
            is ReaderItem.PendingImage -> ScrollSnapshot(
                imageIndex = item.imageIndex,
                imageProgress = 0f
            )
            is ReaderItem.ChapterFooter -> {
                val lastSlice = items.filterIsInstance<ReaderItem.TileSlice>().lastOrNull()
                ScrollSnapshot(
                    imageIndex = lastSlice?.imageIndex ?: 0,
                    imageProgress = 1f
                )
            }
        }
    }

    fun getReadProgressPercent(layoutManager: LinearLayoutManager): Int {
        if (items.isEmpty()) return 0
        val lastVisible = layoutManager.findLastVisibleItemPosition()
        if (lastVisible == RecyclerView.NO_POSITION) return 0
        if (items.getOrNull(lastVisible) is ReaderItem.ChapterFooter) return 100
        return ((lastVisible + 1) * 100 / max(1, items.size - 1)).coerceIn(0, 100)
    }

    override fun getItemCount(): Int = items.size

    override fun getItemViewType(position: Int): Int = when (items[position]) {
        is ReaderItem.TileSlice -> TYPE_TILE
        is ReaderItem.PendingImage -> TYPE_PENDING
        is ReaderItem.ChapterFooter -> TYPE_FOOTER
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_TILE -> TileViewHolder(ItemStripTileBinding.inflate(inflater, parent, false))
            TYPE_PENDING -> PendingViewHolder(ItemStripPlaceholderBinding.inflate(inflater, parent, false))
            else -> FooterViewHolder(ItemChapterFooterBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = items[position]) {
            is ReaderItem.TileSlice -> (holder as TileViewHolder).bind(item, viewportWidthPx)
            is ReaderItem.PendingImage -> (holder as PendingViewHolder).bind(item)
            is ReaderItem.ChapterFooter -> (holder as FooterViewHolder).bind(item)
        }
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        super.onViewRecycled(holder)
        if (holder is TileViewHolder) {
            holder.unbind()
        }
    }

    inner class TileViewHolder(
        private val binding: ItemStripTileBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        private var decodeJob: Job? = null
        private var boundCacheKey: String? = null

        fun bind(item: ReaderItem.TileSlice, widthPx: Int) {
            val destHeight = item.slice.computeDestHeightPx(widthPx)
            val lp = binding.tileImage.layoutParams
            if (lp.width != ViewGroup.LayoutParams.MATCH_PARENT || lp.height != destHeight) {
                lp.width = ViewGroup.LayoutParams.MATCH_PARENT
                lp.height = destHeight
                binding.tileImage.layoutParams = lp
            }
            binding.tileImage.scaleType = ImageView.ScaleType.FIT_XY

            val cacheKey = tileCache.buildCacheKey(item.file, item.slice, widthPx)
            if (boundCacheKey == cacheKey && binding.tileImage.drawable != null) {
                return
            }

            decodeJob?.cancel()
            boundCacheKey = cacheKey

            val cached = tileCache.getCached(cacheKey)
            if (cached != null) {
                binding.tileImage.setImageBitmap(cached)
                binding.tileImage.setBackgroundColor(Color.BLACK)
                return
            }

            binding.tileImage.setImageBitmap(null)
            binding.tileImage.setBackgroundColor(PLACEHOLDER_DARK)

            decodeJob = scope.launch {
                val bmp = tileCache.decodeSlice(item.file, item.slice, widthPx)
                if (boundCacheKey == cacheKey && bmp != null) {
                    binding.tileImage.setImageBitmap(bmp)
                    binding.tileImage.setBackgroundColor(Color.BLACK)
                }
            }
        }

        fun unbind() {
            decodeJob?.cancel()
            decodeJob = null
            boundCacheKey = null
            binding.tileImage.setImageBitmap(null)
        }
    }

    inner class PendingViewHolder(
        private val binding: ItemStripPlaceholderBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: ReaderItem.PendingImage) {
            if (item.errorMessage != null) {
                binding.progressBar.visibility = View.GONE
                binding.errorGroup.visibility = View.VISIBLE
                binding.tvPendingInfo.text = "Page ${item.imageIndex + 1}: ${item.errorMessage}"
                binding.btnRetryImage.setOnClickListener { onRetryImage(item.imageIndex) }
            } else {
                binding.progressBar.visibility = View.VISIBLE
                binding.errorGroup.visibility = View.GONE
                binding.tvPendingInfo.text = "Loading page ${item.imageIndex + 1}…"
            }
        }
    }

    inner class FooterViewHolder(
        private val binding: ItemChapterFooterBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: ReaderItem.ChapterFooter) {
            binding.tvFooterChapterTitle.text = item.chapterTitle

            binding.btnFooterPrev.isEnabled = item.hasPrev
            binding.btnFooterPrev.alpha = if (item.hasPrev) 1f else 0.35f
            binding.btnFooterPrev.setOnClickListener { onPrevChapter() }

            binding.btnFooterNext.isEnabled = item.hasNext
            binding.btnFooterNext.alpha = if (item.hasNext) 1f else 0.35f
            binding.btnFooterNext.setOnClickListener { onNextChapter() }

            binding.btnFooterChapters.setOnClickListener { onOpenChapters() }
            binding.btnFooterComments.setOnClickListener { onOpenComments() }
        }
    }

    companion object {
        private const val TYPE_TILE = 1
        private const val TYPE_PENDING = 2
        private const val TYPE_FOOTER = 3
        private val PLACEHOLDER_DARK = Color.parseColor("#08080A")
    }
}
