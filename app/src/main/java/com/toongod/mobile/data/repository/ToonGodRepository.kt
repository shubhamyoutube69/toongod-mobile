package com.toongod.mobile.data.repository

import com.toongod.mobile.data.db.AppDao
import com.toongod.mobile.data.db.FavoriteEntity
import com.toongod.mobile.data.db.HistoryEntity
import com.toongod.mobile.data.db.ReadChapterEntity
import com.toongod.mobile.data.model.PagedSeriesResult
import com.toongod.mobile.data.model.ReaderChapterData
import com.toongod.mobile.data.model.SeriesDetails
import com.toongod.mobile.data.model.SeriesSummary
import com.toongod.mobile.data.model.VerificationRequiredException
import com.toongod.mobile.data.network.NetworkClient
import com.toongod.mobile.data.parser.ToonGodParser
import com.toongod.mobile.data.prefs.AppPrefs
import com.toongod.mobile.data.util.UrlHelper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.net.URLEncoder

/**
 * Coordinates live ToonGod scraping, active domain re-anchoring, and local Room persistence.
 */
class ToonGodRepository(
    private val prefs: AppPrefs,
    private val networkClient: NetworkClient,
    private val dao: AppDao
) {

    fun activeBaseUrl(): String = prefs.baseUrl

    suspend fun fetchLatestUpdates(page: Int): PagedSeriesResult {
        val base = prefs.baseUrl
        val url = if (page <= 1) {
            "$base/?s=&post_type=wp-manga&m_orderby=latest"
        } else {
            "$base/page/$page/?s=&post_type=wp-manga&m_orderby=latest"
        }
        val html = networkClient.getHtml(url, "$base/")
        var parsed = ToonGodParser.parseSeriesList(html, page, base)
        if (parsed.items.isEmpty() && page == 1) {
            val homeHtml = networkClient.getHtml("$base/", "$base/")
            parsed = ToonGodParser.parseSeriesList(homeHtml, page, base)
        }
        return parsed
    }

    suspend fun searchSeries(query: String, page: Int): PagedSeriesResult {
        val base = prefs.baseUrl
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val url = if (page <= 1) {
            "$base/?s=$encoded&post_type=wp-manga"
        } else {
            "$base/page/$page/?s=$encoded&post_type=wp-manga"
        }
        val html = networkClient.getHtml(url, "$base/")
        return ToonGodParser.parseSeriesList(html, page, base)
    }

    suspend fun fetchSeriesDetails(rawSeriesUrl: String): SeriesDetails {
        val base = prefs.baseUrl
        val seriesUrl = UrlHelper.reanchorToBase(rawSeriesUrl, base)
        val html = networkClient.getHtml(seriesUrl, "$base/")
        var details = ToonGodParser.parseSeriesDetails(html, seriesUrl, base)

        if (details.chaptersAscending.isEmpty()) {
            val ajaxUrl = "${seriesUrl.trimEnd('/')}/ajax/chapters/"
            val ajaxHtml = try {
                networkClient.postAjaxHtml(ajaxUrl, seriesUrl)
            } catch (v: VerificationRequiredException) {
                throw v
            } catch (_: Exception) {
                ""
            }
            if (ajaxHtml.isNotBlank()) {
                details = ToonGodParser.parseSeriesDetails(html, seriesUrl, base, ajaxHtml)
            }
        }

        if (details.chaptersAscending.isEmpty()) {
            val mangaId = ToonGodParser.extractMangaId(html)
            if (!mangaId.isNullOrBlank()) {
                val adminAjax = "$base/wp-admin/admin-ajax.php"
                val ajaxHtml = try {
                    networkClient.postAjaxHtml(
                        url = adminAjax,
                        referer = seriesUrl,
                        formParams = mapOf("action" to "manga_get_chapters", "manga" to mangaId)
                    )
                } catch (v: VerificationRequiredException) {
                    throw v
                } catch (_: Exception) {
                    ""
                }
                if (ajaxHtml.isNotBlank()) {
                    details = ToonGodParser.parseSeriesDetails(html, seriesUrl, base, ajaxHtml)
                }
            }
        }

        return details
    }

    suspend fun fetchChapter(rawChapterUrl: String, refererSeriesUrl: String? = null): ReaderChapterData {
        val base = prefs.baseUrl
        val chapterUrl = UrlHelper.reanchorToBase(rawChapterUrl, base)
        val referer = refererSeriesUrl?.let { UrlHelper.reanchorToBase(it, base) } ?: "$base/"
        val html = networkClient.getHtml(chapterUrl, referer)
        return ToonGodParser.parseChapterImages(html, chapterUrl, base)
    }

    fun observeFavorites(): Flow<List<SeriesSummary>> =
        dao.observeFavorites().map { entities ->
            val base = prefs.baseUrl
            entities.map { entity ->
                val activeUrl = UrlHelper.reanchorToBase(entity.seriesKey, base)
                SeriesSummary(
                    url = activeUrl,
                    title = entity.title,
                    coverUrl = UrlHelper.resolveCoverForDisplay(entity.coverUrl, entity.seriesUrl, base),
                    latestChapter = entity.latestChapter,
                    badgeText = "Favorite"
                )
            }
        }

    fun observeIsFavorite(seriesUrl: String): Flow<Boolean> =
        dao.observeIsFavorite(UrlHelper.pathKey(seriesUrl))

    suspend fun toggleFavorite(details: SeriesDetails): Boolean {
        val key = UrlHelper.pathKey(details.url)
        val currentlyFav = dao.isFavorite(key)
        if (currentlyFav) {
            dao.deleteFavorite(key)
            return false
        } else {
            dao.upsertFavorite(
                FavoriteEntity(
                    seriesKey = key,
                    seriesUrl = details.url,
                    title = details.title,
                    coverUrl = details.coverUrl,
                    latestChapter = details.chaptersAscending.lastOrNull()?.title.orEmpty(),
                    addedAt = System.currentTimeMillis()
                )
            )
            return true
        }
    }

    fun observeHistory(): Flow<List<HistoryEntity>> = dao.observeHistory()

    fun observeLatestHistory(): Flow<HistoryEntity?> = dao.observeLatestHistory()

    suspend fun getHistoryForSeries(seriesUrl: String): HistoryEntity? =
        dao.getHistoryForSeries(UrlHelper.pathKey(seriesUrl))

    suspend fun removeFromHistory(seriesUrl: String) {
        dao.deleteHistory(UrlHelper.pathKey(seriesUrl))
    }

    suspend fun clearAllFavorites() {
        dao.clearAllFavorites()
    }

    suspend fun clearAllHistory() {
        dao.clearAllHistory()
        dao.clearAllReadChapters()
    }

    fun observeReadChapterKeys(seriesUrl: String): Flow<Set<String>> =
        dao.observeReadChapterKeys(UrlHelper.pathKey(seriesUrl)).map { it.toSet() }

    suspend fun saveReadingProgress(
        seriesUrl: String,
        seriesTitle: String,
        coverUrl: String,
        chapterUrl: String,
        chapterTitle: String,
        scrollImageIndex: Int,
        scrollImageProgress: Float
    ) {
        val now = System.currentTimeMillis()
        val seriesKey = UrlHelper.pathKey(seriesUrl)
        val chapterKey = UrlHelper.pathKey(chapterUrl)

        dao.upsertHistory(
            HistoryEntity(
                seriesKey = seriesKey,
                seriesUrl = seriesUrl,
                seriesTitle = seriesTitle,
                coverUrl = coverUrl,
                lastChapterKey = chapterKey,
                lastChapterUrl = chapterUrl,
                lastChapterTitle = chapterTitle,
                scrollImageIndex = scrollImageIndex,
                scrollImageProgress = scrollImageProgress.coerceIn(0f, 1f),
                updatedAt = now
            )
        )
        dao.markChapterRead(
            ReadChapterEntity(
                chapterKey = chapterKey,
                seriesKey = seriesKey,
                readAt = now
            )
        )
    }
}
