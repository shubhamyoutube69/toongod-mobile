package com.toongod.mobile.data.model

/**
 * Lightweight webtoon card used in Latest Updates, Search, Favorites, and History grids.
 */
data class SeriesSummary(
    val url: String,
    val title: String,
    val coverUrl: String,
    val latestChapter: String = "",
    val rating: String = "",
    val badgeText: String = ""
)

/**
 * Full metadata and ascending-ordered chapter list (oldest/Ch.1 -> latest) for a webtoon.
 */
data class SeriesDetails(
    val url: String,
    val title: String,
    val coverUrl: String,
    val summary: String,
    val status: String,
    val author: String,
    val genres: List<String>,
    val chaptersAscending: List<ChapterInfo>
)

/**
 * Single chapter entry belonging to a series.
 */
data class ChapterInfo(
    val url: String,
    val title: String,
    val releaseDate: String = ""
)

/**
 * Ordered image URLs and fallback HTML navigation links for a chapter.
 */
data class ReaderChapterData(
    val chapterUrl: String,
    val chapterTitle: String,
    val imageUrls: List<String>,
    val prevChapterUrl: String? = null,
    val nextChapterUrl: String? = null
)

/**
 * Paginated browse or search result returned from ToonGod.
 */
data class PagedSeriesResult(
    val items: List<SeriesSummary>,
    val page: Int,
    val hasNextPage: Boolean
)

/**
 * Hands-free auto-scroll presets selectable from the reader double-tap overlay menu.
 */
enum class AutoScrollSpeed(val pxPerSecond: Float, val label: String) {
    OFF(0f, "Off"),
    SLOW(95f, "Slow"),
    MEDIUM(175f, "Medium"),
    FAST(280f, "Fast");

    companion object {
        fun fromName(name: String?): AutoScrollSpeed =
            entries.firstOrNull { it.name == name } ?: OFF
    }
}

/**
 * Thrown when ToonGod returns an interactive Cloudflare or anti-bot gate
 * requiring user verification in the visible WebView screen.
 */
class VerificationRequiredException(
    val targetUrl: String,
    message: String = "Verification required in browser view"
) : Exception(message)
