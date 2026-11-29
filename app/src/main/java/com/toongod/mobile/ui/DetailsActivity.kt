package com.toongod.mobile.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.toongod.mobile.ToonGodMobileApp
import com.toongod.mobile.data.db.HistoryEntity
import com.toongod.mobile.data.model.ChapterInfo
import com.toongod.mobile.data.model.SeriesDetails
import com.toongod.mobile.data.model.VerificationRequiredException
import com.toongod.mobile.data.util.UrlHelper
import com.toongod.mobile.databinding.ActivityDetailsBinding
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Phone webtoon details screen using a single smooth scrolling list for metadata,
 * Start/Continue, Favorites, Series Comments, and Chapters.
 */
class DetailsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDetailsBinding
    private lateinit var app: ToonGodMobileApp
    private lateinit var detailsAdapter: DetailsAdapter

    private var seriesUrl: String = ""
    private var initialTitle: String = ""
    private var initialCoverUrl: String = ""

    private var details: SeriesDetails? = null
    private var history: HistoryEntity? = null
    private var readKeys: Set<String> = emptySet()
    private var isFavorite = false
    private var autoLaunchedVerify = false

    private val verifyLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            autoLaunchedVerify = false
            loadDetails()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDetailsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        app = application as ToonGodMobileApp
        UiHelpers.applyRotationPreference(this, app.prefs)

        seriesUrl = intent.getStringExtra(EXTRA_SERIES_URL).orEmpty()
        initialTitle = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        initialCoverUrl = intent.getStringExtra(EXTRA_COVER_URL).orEmpty()

        binding.tvDetailsTopTitle.text = initialTitle
        binding.btnDetailsBack.setOnClickListener { finish() }

        detailsAdapter = DetailsAdapter(
            onStartContinue = { startOrContinueReading() },
            onToggleFavorite = {
                val loaded = details ?: return@DetailsAdapter
                lifecycleScope.launch { app.repository.toggleFavorite(loaded) }
            },
            onOpenComments = { openSeriesComments() },
            onToggleSort = {
                app.prefs.chapterSortDescending = !app.prefs.chapterSortDescending
                refreshUi()
            },
            onChapterClick = { chapter -> openChapter(chapter) }
        )
        detailsAdapter.setInitialPreview(initialTitle, initialCoverUrl)

        binding.recyclerDetails.layoutManager = LinearLayoutManager(this)
        binding.recyclerDetails.adapter = detailsAdapter

        binding.btnDetailsRetry.setOnClickListener {
            autoLaunchedVerify = false
            loadDetails()
        }
        binding.btnDetailsVerify.setOnClickListener {
            val target = UrlHelper.reanchorToBase(seriesUrl, app.prefs.baseUrl)
            verifyLauncher.launch(VerifyActivity.createIntent(this, target))
        }

        observePersistence()
        loadDetails()
    }

    override fun onResume() {
        super.onResume()
        UiHelpers.applyRotationPreference(this, app.prefs)
        lifecycleScope.launch {
            history = app.repository.getHistoryForSeries(seriesUrl)
            refreshUi()
        }
    }

    private fun observePersistence() {
        lifecycleScope.launch {
            app.repository.observeIsFavorite(seriesUrl).collectLatest { fav ->
                isFavorite = fav
                refreshUi()
            }
        }
        lifecycleScope.launch {
            app.repository.observeReadChapterKeys(seriesUrl).collectLatest { keys ->
                readKeys = keys
                refreshUi()
            }
        }
    }

    private fun loadDetails() {
        showLoading("Loading series & chapters…")
        lifecycleScope.launch {
            try {
                history = app.repository.getHistoryForSeries(seriesUrl)
                val fetched = app.repository.fetchSeriesDetails(seriesUrl)
                details = fetched
                binding.tvDetailsTopTitle.text = fetched.title

                if (fetched.chaptersAscending.isEmpty()) {
                    showError("No chapters found on this page.", canVerify = true)
                } else {
                    hideStatus()
                }
                refreshUi()
            } catch (v: VerificationRequiredException) {
                if (!autoLaunchedVerify) {
                    autoLaunchedVerify = true
                    verifyLauncher.launch(VerifyActivity.createIntent(this@DetailsActivity, v.targetUrl))
                }
                showError("Verification required to load chapters.", canVerify = true)
            } catch (e: Exception) {
                showError("Failed to load details: ${e.localizedMessage ?: "Network error"}", canVerify = true)
            }
        }
    }

    private fun refreshUi() {
        val loaded = details
        val chaptersAsc = loaded?.chaptersAscending.orEmpty()
        val desc = app.prefs.chapterSortDescending
        val displayList = if (desc) chaptersAsc.reversed() else chaptersAsc
        val resumeKey = history?.lastChapterKey
        val resumeChapter = chaptersAsc.firstOrNull { UrlHelper.pathKey(it.url) == resumeKey }

        detailsAdapter.updateState(
            details = loaded,
            displayedChapters = displayList,
            readKeys = readKeys,
            resumeChapterKey = resumeKey,
            resumeChapterTitle = resumeChapter?.title,
            isFavorite = isFavorite,
            sortDescending = desc
        )
    }

    private fun startOrContinueReading() {
        val loaded = details ?: return
        val chapters = loaded.chaptersAscending
        if (chapters.isEmpty()) return
        val resumeKey = history?.lastChapterKey
        val target = chapters.firstOrNull { UrlHelper.pathKey(it.url) == resumeKey } ?: chapters.first()
        openChapter(target)
    }

    private fun openSeriesComments() {
        val targetUrl = details?.url ?: UrlHelper.reanchorToBase(seriesUrl, app.prefs.baseUrl)
        val title = details?.title ?: initialTitle
        startActivity(
            CommentsActivity.createIntent(
                context = this,
                url = targetUrl,
                heading = "Series Comments — $title"
            )
        )
    }

    private fun openChapter(chapter: ChapterInfo) {
        val loaded = details ?: return
        val chaptersAsc = loaded.chaptersAscending
        val isResumeChapter = UrlHelper.pathKey(chapter.url) == history?.lastChapterKey

        startActivity(
            ReaderActivity.createIntent(
                context = this,
                seriesUrl = loaded.url,
                seriesTitle = loaded.title,
                coverUrl = loaded.coverUrl,
                chapterUrl = chapter.url,
                chapterTitle = chapter.title,
                chapterUrls = ArrayList(chaptersAsc.map { it.url }),
                chapterTitles = ArrayList(chaptersAsc.map { it.title }),
                resumeImageIndex = if (isResumeChapter) history?.scrollImageIndex ?: 0 else 0,
                resumeImageProgress = if (isResumeChapter) history?.scrollImageProgress ?: 0f else 0f
            )
        )
    }

    private fun showLoading(msg: String) {
        binding.detailsStatusBox.visibility = View.VISIBLE
        binding.detailsProgress.visibility = View.VISIBLE
        binding.detailsErrorButtons.visibility = View.GONE
        binding.tvDetailsStatus.text = msg
    }

    private fun showError(msg: String, canVerify: Boolean) {
        binding.detailsStatusBox.visibility = View.VISIBLE
        binding.detailsProgress.visibility = View.GONE
        binding.detailsErrorButtons.visibility = View.VISIBLE
        binding.btnDetailsVerify.visibility = if (canVerify) View.VISIBLE else View.GONE
        binding.tvDetailsStatus.text = msg
    }

    private fun hideStatus() {
        binding.detailsStatusBox.visibility = View.GONE
    }

    companion object {
        private const val EXTRA_SERIES_URL = "extra_series_url"
        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_COVER_URL = "extra_cover_url"

        fun createIntent(
            context: Context,
            seriesUrl: String,
            title: String,
            coverUrl: String
        ): Intent {
            return Intent(context, DetailsActivity::class.java).apply {
                putExtra(EXTRA_SERIES_URL, seriesUrl)
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_COVER_URL, coverUrl)
            }
        }
    }
}
