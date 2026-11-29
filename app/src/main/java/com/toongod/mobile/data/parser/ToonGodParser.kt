package com.toongod.mobile.data.parser

import com.toongod.mobile.data.model.ChapterInfo
import com.toongod.mobile.data.model.PagedSeriesResult
import com.toongod.mobile.data.model.ReaderChapterData
import com.toongod.mobile.data.model.SeriesDetails
import com.toongod.mobile.data.model.SeriesSummary
import com.toongod.mobile.data.util.UrlHelper
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Jsoup HTML parser supporting WordPress Madara layouts used by ToonGod and compatible mirrors.
 */
object ToonGodParser {

    private val CHAPTER_NUMBER_REGEX = Regex("""(\d+(?:\.\d+)?)""")
    private val MANGA_ID_SCRIPT_REGEX = Regex("""manga_id["']?\s*[:=]\s*["']?(\d+)""")

    fun parseSeriesList(html: String, page: Int, baseUrl: String): PagedSeriesResult {
        val doc = Jsoup.parse(html, baseUrl)
        val seenKeys = LinkedHashSet<String>()
        val items = mutableListOf<SeriesSummary>()

        val searchCards = doc.select("div.c-tabs-item__content, div.row.c-tabs-item__content")
        for (card in searchCards) {
            parseSearchCard(card, baseUrl)?.let { summary ->
                val key = UrlHelper.pathKey(summary.url)
                if (seenKeys.add(key)) items.add(summary)
            }
        }

        if (items.isEmpty()) {
            val gridCards = doc.select("div.page-item-detail, div.manga__item")
            for (card in gridCards) {
                parseGridCard(card, baseUrl)?.let { summary ->
                    val key = UrlHelper.pathKey(summary.url)
                    if (seenKeys.add(key)) items.add(summary)
                }
            }
        }

        val hasNextPage = detectHasNextPage(doc, page, items.isNotEmpty())
        return PagedSeriesResult(items = items, page = page, hasNextPage = hasNextPage)
    }

    private fun parseSearchCard(card: Element, baseUrl: String): SeriesSummary? {
        val titleAnchor = card.selectFirst(".post-title h3 a, .post-title h4 a, .post-title a")
            ?: return null
        val url = UrlHelper.resolveUrl(titleAnchor.attr("href"), baseUrl)
        val title = titleAnchor.text().trim()
        if (url.isEmpty() || title.isEmpty()) return null

        val img = card.selectFirst(".tab-thumb img, img")
        val coverUrl = img?.let { extractImageUrl(it, baseUrl) }.orEmpty()
        val latestChapter = card.selectFirst(".meta-item.latest-chap .chapter a, .latest-chap .chapter a")
            ?.text()?.trim().orEmpty()
        val rating = card.selectFirst(".meta-item.rating .score, .score")?.text()?.trim().orEmpty()

        return SeriesSummary(
            url = url,
            title = title,
            coverUrl = coverUrl,
            latestChapter = latestChapter,
            rating = rating
        )
    }

    private fun parseGridCard(card: Element, baseUrl: String): SeriesSummary? {
        val titleAnchor = card.selectFirst(".post-title h3 a, .post-title h5 a, .post-title a")
            ?: return null
        val url = UrlHelper.resolveUrl(titleAnchor.attr("href"), baseUrl)
        val title = titleAnchor.text().trim()
        if (url.isEmpty() || title.isEmpty()) return null

        val img = card.selectFirst(".item-thumb img, img")
        val coverUrl = img?.let { extractImageUrl(it, baseUrl) }.orEmpty()
        val latestChapter = card.selectFirst(".list-chapter .chapter-item a, .chapter-item a, .chapter a")
            ?.text()?.trim().orEmpty()
        val rating = card.selectFirst(".post-total-rating .score, .score")?.text()?.trim().orEmpty()

        return SeriesSummary(
            url = url,
            title = title,
            coverUrl = coverUrl,
            latestChapter = latestChapter,
            rating = rating
        )
    }

    private fun detectHasNextPage(doc: Document, currentPage: Int, hasItems: Boolean): Boolean {
        if (!hasItems) return false
        if (doc.selectFirst("a.nextpostslink, a.next.page-numbers, .nav-previous a, .wp-pagenavi a.next, a[rel=next]") != null) {
            return true
        }
        val pagesLabel = doc.selectFirst(".wp-pagenavi span.pages")?.text().orEmpty()
        val match = Regex("""Page\s+(\d+)\s+of\s+(\d+)""", RegexOption.IGNORE_CASE).find(pagesLabel)
        if (match != null) {
            val cur = match.groupValues[1].toIntOrNull() ?: currentPage
            val total = match.groupValues[2].toIntOrNull() ?: currentPage
            return cur < total
        }
        return false
    }

    fun parseSeriesDetails(
        html: String,
        seriesUrl: String,
        baseUrl: String,
        ajaxChaptersHtml: String? = null
    ): SeriesDetails {
        val doc = Jsoup.parse(html, baseUrl)

        val titleEl = doc.selectFirst(".post-title h1, h1.entry-title, h1")
        val title = if (titleEl != null) {
            val clone = titleEl.clone()
            clone.select(".manga-title-badges, span.badge").remove()
            clone.text().trim()
        } else {
            doc.title().trim()
        }

        val coverEl = doc.selectFirst(".summary_image img, .tab-summary img")
        val coverUrl = coverEl?.let { extractImageUrl(it, baseUrl) }?.ifEmpty {
            UrlHelper.resolveUrl(doc.selectFirst("meta[property=og:image]")?.attr("content"), baseUrl)
        } ?: UrlHelper.resolveUrl(doc.selectFirst("meta[property=og:image]")?.attr("content"), baseUrl)

        val summaryParagraphs = doc.select(".summary__content p, .description-summary .summary__content p")
            .map { it.text().trim() }
            .filter { it.isNotEmpty() }
        val summary = if (summaryParagraphs.isNotEmpty()) {
            summaryParagraphs.joinToString("\n\n")
        } else {
            doc.selectFirst(".summary__content, .manga-excerpt")?.text()?.trim().orEmpty()
        }

        var author = ""
        var status = ""
        val genres = mutableListOf<String>()

        for (item in doc.select(".post-content_item")) {
            val heading = item.selectFirst(".summary-heading")?.text()?.trim()?.lowercase().orEmpty()
            val contentEl = item.selectFirst(".summary-content") ?: continue
            when {
                heading.contains("author") -> author = contentEl.text().trim()
                heading.contains("status") -> status = contentEl.text().trim()
                heading.contains("genre") -> {
                    genres.addAll(
                        contentEl.select("a").map { it.text().trim() }.filter { it.isNotEmpty() }
                    )
                }
            }
        }
        if (genres.isEmpty()) {
            genres.addAll(doc.select(".genres-content a").map { it.text().trim() }.filter { it.isNotEmpty() })
        }

        val rawChapters = parseChapterList(doc, baseUrl).ifEmpty {
            if (!ajaxChaptersHtml.isNullOrBlank()) {
                parseChapterList(Jsoup.parse(ajaxChaptersHtml, baseUrl), baseUrl)
            } else {
                emptyList()
            }
        }

        return SeriesDetails(
            url = UrlHelper.resolveUrl(seriesUrl, baseUrl),
            title = title.ifEmpty { "Unknown Series" },
            coverUrl = coverUrl,
            summary = summary,
            status = status,
            author = author,
            genres = genres.distinct(),
            chaptersAscending = normalizeAscendingChapters(rawChapters)
        )
    }

    fun parseChapterList(doc: Document, baseUrl: String): List<ChapterInfo> {
        val seenKeys = HashSet<String>()
        val chapters = mutableListOf<ChapterInfo>()

        val chapterNodes = doc.select("ul.main li.wp-manga-chapter, li.wp-manga-chapter, .listing-chapters_wrap li")
        for (li in chapterNodes) {
            val anchor = li.selectFirst("a") ?: continue
            val href = anchor.attr("href")
            val url = UrlHelper.resolveUrl(href, baseUrl)
            val title = anchor.text().trim()
            if (url.isEmpty() || title.isEmpty()) continue

            val key = UrlHelper.pathKey(url)
            if (!seenKeys.add(key)) continue

            val releaseDate = li.selectFirst(".chapter-release-date")?.text()?.trim().orEmpty()
            chapters.add(ChapterInfo(url = url, title = title, releaseDate = releaseDate))
        }
        return chapters
    }

    fun extractMangaId(html: String): String? {
        val doc = Jsoup.parse(html)
        val holderId = doc.selectFirst("#manga-chapters-holder[data-id]")?.attr("data-id")?.trim()
        if (!holderId.isNullOrEmpty()) return holderId
        val ratingId = doc.selectFirst("input.rating-post-id, [data-post]")?.let {
            it.attr("value").ifBlank { it.attr("data-post") }.trim()
        }
        if (!ratingId.isNullOrEmpty()) return ratingId
        return MANGA_ID_SCRIPT_REGEX.find(html)?.groupValues?.getOrNull(1)
    }

    fun normalizeAscendingChapters(chapters: List<ChapterInfo>): List<ChapterInfo> {
        if (chapters.size <= 1) return chapters
        val firstNum = extractChapterNumber(chapters.first().title)
        val lastNum = extractChapterNumber(chapters.last().title)
        return when {
            firstNum != null && lastNum != null && firstNum > lastNum -> chapters.reversed()
            firstNum != null && lastNum != null && firstNum < lastNum -> chapters
            else -> chapters.reversed()
        }
    }

    private fun extractChapterNumber(title: String): Double? =
        CHAPTER_NUMBER_REGEX.find(title)?.groupValues?.getOrNull(1)?.toDoubleOrNull()

    fun parseChapterImages(html: String, chapterUrl: String, baseUrl: String): ReaderChapterData {
        val doc = Jsoup.parse(html, baseUrl)

        val title = doc.selectFirst("h1#chapter-heading, .breadcrumb li.active, h1.entry-title")
            ?.text()?.trim()
            ?.ifEmpty { doc.title().trim() }
            ?: "Chapter"

        val imageElements = doc.select(
            ".reading-content .page-break img, .reading-content img.wp-manga-chapter-img, .reading-content img, #readerarea img"
        )
        val urls = mutableListOf<String>()
        for (img in imageElements) {
            val resolved = extractImageUrl(img, baseUrl)
            if (resolved.isNotEmpty() && urls.lastOrNull() != resolved) {
                urls.add(resolved)
            }
        }

        val prevUrl = doc.selectFirst(
            ".nav-links .nav-previous a, .nav-previous a.prev_page, a.btn.prev_page, a.prev_page"
        )?.attr("href")?.let { UrlHelper.resolveUrl(it, baseUrl) }?.ifEmpty { null }

        val nextUrl = doc.selectFirst(
            ".nav-links .nav-next a, .nav-next a.next_page, a.btn.next_page, a.next_page"
        )?.attr("href")?.let { UrlHelper.resolveUrl(it, baseUrl) }?.ifEmpty { null }

        return ReaderChapterData(
            chapterUrl = UrlHelper.resolveUrl(chapterUrl, baseUrl),
            chapterTitle = title,
            imageUrls = urls,
            prevChapterUrl = prevUrl,
            nextChapterUrl = nextUrl
        )
    }

    fun extractImageUrl(img: Element, baseUrl: String): String {
        val candidateAttrs = listOf(
            "data-src",
            "data-lazy-src",
            "data-original",
            "data-cfsrc",
            "data-srcset",
            "srcset",
            "src"
        )
        for (attr in candidateAttrs) {
            val raw = img.attr(attr).trim()
            if (raw.isEmpty()) continue
            val firstEntry = if (attr.endsWith("srcset")) {
                raw.split(",").firstOrNull()?.trim()?.split(Regex("\\s+"))?.firstOrNull().orEmpty()
            } else {
                raw
            }
            val resolved = UrlHelper.resolveUrl(firstEntry, baseUrl)
            if (resolved.isNotEmpty()) return resolved
        }
        return ""
    }
}
