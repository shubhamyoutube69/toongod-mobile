package com.toongod.mobile.data.parser

import com.toongod.mobile.data.network.CloudflareDetector
import com.toongod.mobile.data.util.UrlHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToonGodParserTest {

    @Test
    fun `parses latest grid updates and next page flag`() {
        val html = """
            <html><body>
              <div class="page-item-detail">
                <div class="item-thumb">
                  <a href="https://toongod.org/webtoon/alpha-title/">
                    <img data-src="  https://cdn.example.com/covers/alpha.jpg  " />
                  </a>
                </div>
                <div class="item-summary">
                  <div class="post-title"><h3><a href="/webtoon/alpha-title/">Alpha Title</a></h3></div>
                  <div class="list-chapter">
                    <div class="chapter-item"><a href="/webtoon/alpha-title/chapter-45/">Chapter 45</a></div>
                  </div>
                </div>
              </div>
              <div class="wp-pagenavi">
                <span class="pages">Page 1 of 4</span>
                <a class="nextpostslink" href="/page/2/">Next</a>
              </div>
            </body></html>
        """.trimIndent()

        val result = ToonGodParser.parseSeriesList(html, page = 1, baseUrl = "https://toongod.org")
        assertEquals(1, result.items.size)
        assertTrue(result.hasNextPage)
        assertEquals("Alpha Title", result.items[0].title)
        assertEquals("https://toongod.org/webtoon/alpha-title/", result.items[0].url)
        assertEquals("https://cdn.example.com/covers/alpha.jpg", result.items[0].coverUrl)
        assertEquals("Chapter 45", result.items[0].latestChapter)
    }

    @Test
    fun `parses series details and normalizes descending chapters to ascending order`() {
        val html = """
            <html><body>
              <div class="post-title"><h1><span class="manga-title-badges">HOT</span> Beta Story</h1></div>
              <div class="summary_image"><img data-lazy-src="//cdn.example.com/beta.webp" /></div>
              <div class="summary__content"><p>First paragraph.</p><p>Second paragraph.</p></div>
              <div class="post-content_item">
                <div class="summary-heading">Author(s)</div>
                <div class="summary-content">Jane Doe</div>
              </div>
              <div class="post-content_item">
                <div class="summary-heading">Status</div>
                <div class="summary-content">OnGoing</div>
              </div>
              <div class="genres-content"><a href="/genre/action/">Action</a><a href="/genre/fantasy/">Fantasy</a></div>
              <ul class="main">
                <li class="wp-manga-chapter">
                  <a href="https://toongod.org/webtoon/beta/chapter-3/">Chapter 3</a>
                  <span class="chapter-release-date">Today</span>
                </li>
                <li class="wp-manga-chapter">
                  <a href="https://toongod.org/webtoon/beta/chapter-2/">Chapter 2</a>
                </li>
                <li class="wp-manga-chapter">
                  <a href="https://toongod.org/webtoon/beta/chapter-1/">Chapter 1</a>
                </li>
              </ul>
            </body></html>
        """.trimIndent()

        val details = ToonGodParser.parseSeriesDetails(
            html = html,
            seriesUrl = "https://toongod.org/webtoon/beta/",
            baseUrl = "https://toongod.org"
        )
        assertEquals("Beta Story", details.title)
        assertEquals("https://cdn.example.com/beta.webp", details.coverUrl)
        assertEquals("First paragraph.\n\nSecond paragraph.", details.summary)
        assertEquals("Jane Doe", details.author)
        assertEquals("OnGoing", details.status)
        assertEquals(listOf("Action", "Fantasy"), details.genres)
        assertEquals(listOf("Chapter 1", "Chapter 2", "Chapter 3"), details.chaptersAscending.map { it.title })
    }

    @Test
    fun `parses chapter images skipping placeholders and extracts prev next links`() {
        val html = """
            <html><body>
              <h1 id="chapter-heading">Chapter 2</h1>
              <div class="reading-content">
                <div class="page-break"><img src="data:image/gif;base64,R0lGODlhAQAB" data-src="
                  https://img.example.com/01.jpg
                " /></div>
                <div class="page-break"><img data-lazy-src="https://img.example.com/02.jpg" /></div>
              </div>
              <div class="nav-links">
                <div class="nav-previous"><a class="prev_page" href="/webtoon/beta/chapter-1/">Prev</a></div>
                <div class="nav-next"><a class="next_page" href="/webtoon/beta/chapter-3/">Next</a></div>
              </div>
            </body></html>
        """.trimIndent()

        val data = ToonGodParser.parseChapterImages(
            html = html,
            chapterUrl = "https://toongod.org/webtoon/beta/chapter-2/",
            baseUrl = "https://toongod.org"
        )
        assertEquals("Chapter 2", data.chapterTitle)
        assertEquals(
            listOf("https://img.example.com/01.jpg", "https://img.example.com/02.jpg"),
            data.imageUrls
        )
        assertEquals("https://toongod.org/webtoon/beta/chapter-1/", data.prevChapterUrl)
        assertEquals("https://toongod.org/webtoon/beta/chapter-3/", data.nextChapterUrl)
    }

    @Test
    fun `reanchors stored series path to updated domain while preserving external cover CDN`() {
        val updatedSeries = UrlHelper.reanchorToBase(
            "https://toongod.org/webtoon/beta/",
            "https://toongod.tv"
        )
        assertEquals("https://toongod.tv/webtoon/beta/", updatedSeries)

        val cdnCover = UrlHelper.resolveCoverForDisplay(
            coverUrl = "https://cdn.example.com/beta.jpg",
            seriesUrl = "https://toongod.org/webtoon/beta/",
            activeBaseUrl = "https://toongod.tv"
        )
        assertEquals("https://cdn.example.com/beta.jpg", cdnCover)
    }

    @Test
    fun `detects cloudflare challenge responses accurately`() {
        assertTrue(CloudflareDetector.isChallengeResponse(403, "challenge", ""))
        assertTrue(CloudflareDetector.isChallengeResponse(403, null, "<title>Just a moment...</title>"))
        assertFalse(CloudflareDetector.isChallengeResponse(200, null, "<html><body>Normal page</body></html>"))
    }
}
