package com.toongod.mobile.ui

import android.content.res.Configuration
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import com.toongod.mobile.R
import com.toongod.mobile.ToonGodMobileApp
import com.toongod.mobile.data.db.HistoryEntity
import com.toongod.mobile.data.model.SeriesSummary
import com.toongod.mobile.data.model.VerificationRequiredException
import com.toongod.mobile.data.prefs.AppPrefs
import com.toongod.mobile.data.util.UrlHelper
import com.toongod.mobile.databinding.ActivityMainBinding
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Main phone hub with bottom navigation for Latest Updates, Favorites, History, Search, and Settings.
 */
class MainActivity : AppCompatActivity() {

    private enum class Tab { LATEST, FAVORITES, HISTORY, SEARCH, SETTINGS }

    private lateinit var binding: ActivityMainBinding
    private lateinit var app: ToonGodMobileApp
    private lateinit var adapter: SeriesAdapter
    private lateinit var gridLayoutManager: GridLayoutManager

    private var currentTab = Tab.LATEST
    private val latestItems = mutableListOf<SeriesSummary>()
    private var latestPage = 0
    private var latestHasNext = true

    private val searchItems = mutableListOf<SeriesSummary>()
    private var searchPage = 0
    private var searchHasNext = false
    private var lastSearchQuery = ""

    private var favoriteItems: List<SeriesSummary> = emptyList()
    private var historyItems: List<HistoryEntity> = emptyList()
    private var latestHistory: HistoryEntity? = null

    private var isFetching = false
    private var fetchJob: Job? = null
    private var lastFailedVerifyUrl: String? = null
    private var autoLaunchedVerifyOnce = false

    private val verifyLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            autoLaunchedVerifyOnce = false
            when (currentTab) {
                Tab.LATEST -> reloadLatest()
                Tab.SEARCH -> if (lastSearchQuery.isNotBlank()) runSearch(lastSearchQuery, reset = true)
                else -> Unit
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        app = application as ToonGodMobileApp
        UiHelpers.applyRotationPreference(this, app.prefs)

        val spanCount = computeSpanCount()
        adapter = SeriesAdapter(
            spanCount = spanCount,
            onClick = { summary -> openSeriesDetails(summary) },
            onNearEnd = { loadNextPageIfEligible() }
        )

        gridLayoutManager = GridLayoutManager(this, spanCount)
        binding.recyclerSeries.layoutManager = gridLayoutManager
        binding.recyclerSeries.adapter = adapter

        setupBottomTabs()
        setupContinueBar()
        setupSearchControls()
        setupStatusControls()
        setupSettingsControls()
        observeLocalData()

        binding.tvActiveDomain.text = app.prefs.baseUrl
        selectTab(Tab.LATEST)
    }

    override fun onResume() {
        super.onResume()
        UiHelpers.applyRotationPreference(this, app.prefs)
        binding.tvActiveDomain.text = app.prefs.baseUrl
        refreshSettingsUi()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val span = computeSpanCount()
        gridLayoutManager.spanCount = span
        adapter.updateSpanCount(span)
    }

    private fun computeSpanCount(): Int {
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        return if (isLandscape) 5 else 3
    }

    private fun setupBottomTabs() {
        val tabs = listOf(
            binding.tabLatest to Tab.LATEST,
            binding.tabFavorites to Tab.FAVORITES,
            binding.tabHistory to Tab.HISTORY,
            binding.tabSearch to Tab.SEARCH,
            binding.tabSettings to Tab.SETTINGS
        )
        tabs.forEach { (button, tab) ->
            button.setOnClickListener { selectTab(tab) }
        }
    }

    private fun setupContinueBar() {
        val resumeClick = View.OnClickListener {
            val hist = latestHistory ?: return@OnClickListener
            val base = app.prefs.baseUrl
            val seriesUrl = UrlHelper.reanchorToBase(hist.seriesKey, base)
            val chapterUrl = UrlHelper.reanchorToBase(hist.lastChapterKey, base)
            val coverUrl = UrlHelper.resolveCoverForDisplay(hist.coverUrl, hist.seriesUrl, base)
            startActivity(
                ReaderActivity.createIntent(
                    context = this,
                    seriesUrl = seriesUrl,
                    seriesTitle = hist.seriesTitle,
                    coverUrl = coverUrl,
                    chapterUrl = chapterUrl,
                    chapterTitle = hist.lastChapterTitle,
                    chapterUrls = arrayListOf(chapterUrl),
                    chapterTitles = arrayListOf(hist.lastChapterTitle),
                    resumeImageIndex = hist.scrollImageIndex,
                    resumeImageProgress = hist.scrollImageProgress
                )
            )
        }
        binding.continueBar.setOnClickListener(resumeClick)
        binding.btnContinueResume.setOnClickListener(resumeClick)
    }

    private fun setupSearchControls() {
        binding.btnSearchSubmit.setOnClickListener {
            hideKeyboard()
            val query = binding.etSearchQuery.text?.toString()?.trim().orEmpty()
            if (query.isNotEmpty()) {
                autoLaunchedVerifyOnce = false
                runSearch(query, reset = true)
            }
        }
        binding.etSearchQuery.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_UP)
            ) {
                binding.btnSearchSubmit.performClick()
                true
            } else {
                false
            }
        }
    }

    private fun setupStatusControls() {
        binding.btnStatusRetry.setOnClickListener {
            autoLaunchedVerifyOnce = false
            when (currentTab) {
                Tab.LATEST -> reloadLatest()
                Tab.SEARCH -> if (lastSearchQuery.isNotBlank()) runSearch(lastSearchQuery, reset = true)
                else -> Unit
            }
        }

        binding.btnStatusVerify.setOnClickListener {
            val url = lastFailedVerifyUrl ?: app.prefs.baseUrl
            verifyLauncher.launch(VerifyActivity.createIntent(this, url, manualMode = false))
        }
    }

    private fun setupSettingsControls() {
        binding.btnSaveUrl.setOnClickListener {
            hideKeyboard()
            val input = binding.etBaseUrl.text?.toString().orEmpty()
            app.prefs.baseUrl = input
            binding.etBaseUrl.setText(app.prefs.baseUrl)
            binding.tvActiveDomain.text = app.prefs.baseUrl
            latestItems.clear()
            latestPage = 0
            latestHasNext = true
            autoLaunchedVerifyOnce = false
            Toast.makeText(this, "Saved domain: ${app.prefs.baseUrl}", Toast.LENGTH_SHORT).show()
        }

        binding.btnResetUrl.setOnClickListener {
            app.prefs.resetBaseUrl()
            binding.etBaseUrl.setText(app.prefs.baseUrl)
            binding.tvActiveDomain.text = app.prefs.baseUrl
            latestItems.clear()
            latestPage = 0
            latestHasNext = true
            Toast.makeText(this, "Reset to ${AppPrefs.DEFAULT_BASE_URL}", Toast.LENGTH_SHORT).show()
        }

        binding.rowAutoRotate.setOnClickListener {
            binding.switchAutoRotate.isChecked = !binding.switchAutoRotate.isChecked
        }

        binding.switchAutoRotate.setOnCheckedChangeListener { _, isChecked ->
            if (app.prefs.allowAutoRotate != isChecked) {
                app.prefs.allowAutoRotate = isChecked
                UiHelpers.applyRotationPreference(this, app.prefs)
            }
        }

        binding.btnOpenVerifyBrowser.setOnClickListener {
            verifyLauncher.launch(
                VerifyActivity.createIntent(this, app.prefs.baseUrl, manualMode = true)
            )
        }

        binding.btnClearImageCache.setOnClickListener {
            app.tileCache.clearAll()
            val freed = app.stripDownloader.clearDiskCache()
            val mb = freed / (1024f * 1024f)
            Toast.makeText(this, "Cleared %.1f MB image cache".format(mb), Toast.LENGTH_SHORT).show()
            refreshSettingsUi()
        }

        binding.btnClearHistory.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Clear Reading History")
                .setMessage("Delete all saved reading history and resume positions? Favorites will be kept.")
                .setPositiveButton("Clear History") { _, _ ->
                    lifecycleScope.launch {
                        app.repository.clearAllHistory()
                        Toast.makeText(this@MainActivity, "Reading history cleared", Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        binding.btnClearFavorites.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Clear Favorites")
                .setMessage("Remove all saved favorites? Reading history will be kept.")
                .setPositiveButton("Clear Favorites") { _, _ ->
                    lifecycleScope.launch {
                        app.repository.clearAllFavorites()
                        Toast.makeText(this@MainActivity, "Favorites cleared", Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun refreshSettingsUi() {
        binding.etBaseUrl.setText(app.prefs.baseUrl)
        binding.switchAutoRotate.isChecked = app.prefs.allowAutoRotate
        val mb = app.stripDownloader.getDiskCacheSizeBytes() / (1024f * 1024f)
        binding.tvSettingsCacheInfo.text = "Cached strip pages on disk: %.1f MB".format(mb)
    }

    private fun observeLocalData() {
        lifecycleScope.launch {
            app.repository.observeFavorites().collectLatest { list ->
                favoriteItems = list
                if (currentTab == Tab.FAVORITES) {
                    renderLocalList(favoriteItems, "No favorites yet. Open any webtoon and tap Add to Favorites.")
                }
            }
        }

        lifecycleScope.launch {
            app.repository.observeHistory().collectLatest { list ->
                historyItems = list
                if (currentTab == Tab.HISTORY) {
                    renderLocalList(historyToSummaries(historyItems), "No reading history yet.")
                }
            }
        }

        lifecycleScope.launch {
            app.repository.observeLatestHistory().collectLatest { latest ->
                latestHistory = latest
                updateContinueBarVisibility()
            }
        }
    }

    private fun historyToSummaries(list: List<HistoryEntity>): List<SeriesSummary> {
        val base = app.prefs.baseUrl
        return list.map { h ->
            SeriesSummary(
                url = UrlHelper.reanchorToBase(h.seriesKey, base),
                title = h.seriesTitle,
                coverUrl = UrlHelper.resolveCoverForDisplay(h.coverUrl, h.seriesUrl, base),
                latestChapter = h.lastChapterTitle,
                badgeText = "Resume"
            )
        }
    }

    private fun updateContinueBarVisibility() {
        val hist = latestHistory
        val show = hist != null && (currentTab == Tab.LATEST || currentTab == Tab.FAVORITES)
        binding.continueBar.visibility = if (show) View.VISIBLE else View.GONE
        if (hist != null) {
            binding.tvContinueSummary.text = "Continue: ${hist.seriesTitle} • ${hist.lastChapterTitle}"
        }
    }

    private fun selectTab(tab: Tab) {
        currentTab = tab
        binding.tabLatest.isSelected = tab == Tab.LATEST
        binding.tabFavorites.isSelected = tab == Tab.FAVORITES
        binding.tabHistory.isSelected = tab == Tab.HISTORY
        binding.tabSearch.isSelected = tab == Tab.SEARCH
        binding.tabSettings.isSelected = tab == Tab.SETTINGS

        binding.searchBarContainer.visibility = if (tab == Tab.SEARCH) View.VISIBLE else View.GONE
        binding.settingsScroll.visibility = if (tab == Tab.SETTINGS) View.VISIBLE else View.GONE
        binding.recyclerSeries.visibility = if (tab == Tab.SETTINGS) View.GONE else View.VISIBLE
        updateContinueBarVisibility()

        when (tab) {
            Tab.LATEST -> {
                hideStatus()
                if (latestItems.isEmpty()) {
                    reloadLatest()
                } else {
                    adapter.submitList(latestItems.toList())
                }
            }
            Tab.FAVORITES -> {
                fetchJob?.cancel()
                renderLocalList(favoriteItems, "No favorites yet. Open any webtoon and tap Add to Favorites.")
            }
            Tab.HISTORY -> {
                fetchJob?.cancel()
                renderLocalList(historyToSummaries(historyItems), "No reading history yet.")
            }
            Tab.SEARCH -> {
                fetchJob?.cancel()
                if (searchItems.isEmpty()) {
                    adapter.submitList(emptyList())
                    showEmptyStatus("Type a webtoon name above and tap Search.")
                } else {
                    hideStatus()
                    adapter.submitList(searchItems.toList())
                }
            }
            Tab.SETTINGS -> {
                fetchJob?.cancel()
                hideStatus()
                refreshSettingsUi()
            }
        }
    }

    private fun renderLocalList(items: List<SeriesSummary>, emptyMsg: String) {
        adapter.submitList(items)
        if (items.isEmpty()) showEmptyStatus(emptyMsg) else hideStatus()
    }

    private fun reloadLatest() {
        latestItems.clear()
        latestPage = 0
        latestHasNext = true
        adapter.submitList(emptyList())
        loadLatestNextPage()
    }

    private fun loadNextPageIfEligible() {
        if (isFetching) return
        when (currentTab) {
            Tab.LATEST -> if (latestHasNext) loadLatestNextPage()
            Tab.SEARCH -> if (searchHasNext && lastSearchQuery.isNotBlank()) runSearch(lastSearchQuery, reset = false)
            else -> Unit
        }
    }

    private fun loadLatestNextPage() {
        if (isFetching) return
        val nextPage = latestPage + 1
        isFetching = true
        if (latestItems.isEmpty()) showLoading("Loading latest updates from ${app.prefs.baseUrl}…")

        fetchJob?.cancel()
        fetchJob = lifecycleScope.launch {
            try {
                val res = app.repository.fetchLatestUpdates(nextPage)
                latestPage = res.page
                latestHasNext = res.hasNextPage
                val existingUrls = latestItems.map { UrlHelper.pathKey(it.url) }.toHashSet()
                val fresh = res.items.filter { existingUrls.add(UrlHelper.pathKey(it.url)) }
                latestItems.addAll(fresh)

                if (currentTab == Tab.LATEST) {
                    adapter.submitList(latestItems.toList())
                    if (latestItems.isEmpty()) {
                        showError(
                            "No webtoons parsed from ${app.prefs.baseUrl}. Check URL in Settings or open Browser Check.",
                            verifyUrl = app.prefs.baseUrl
                        )
                    } else {
                        hideStatus()
                    }
                }
            } catch (v: VerificationRequiredException) {
                lastFailedVerifyUrl = v.targetUrl
                if (currentTab == Tab.LATEST) {
                    if (!autoLaunchedVerifyOnce && latestItems.isEmpty()) {
                        autoLaunchedVerifyOnce = true
                        verifyLauncher.launch(VerifyActivity.createIntent(this@MainActivity, v.targetUrl))
                    }
                    showError(getString(R.string.btn_verify_needed), v.targetUrl)
                }
            } catch (e: Exception) {
                if (currentTab == Tab.LATEST && latestItems.isEmpty()) {
                    showError("Failed to load: ${e.localizedMessage ?: "Network error"}", app.prefs.baseUrl)
                }
            } finally {
                isFetching = false
            }
        }
    }

    private fun runSearch(query: String, reset: Boolean) {
        if (isFetching && !reset) return
        if (reset) {
            searchItems.clear()
            searchPage = 0
            searchHasNext = true
            lastSearchQuery = query
            adapter.submitList(emptyList())
        }
        val nextPage = searchPage + 1
        isFetching = true
        if (searchItems.isEmpty()) showLoading("Searching \"$query\"…")

        fetchJob?.cancel()
        fetchJob = lifecycleScope.launch {
            try {
                val res = app.repository.searchSeries(query, nextPage)
                searchPage = res.page
                searchHasNext = res.hasNextPage
                val existingUrls = searchItems.map { UrlHelper.pathKey(it.url) }.toHashSet()
                val fresh = res.items.filter { existingUrls.add(UrlHelper.pathKey(it.url)) }
                searchItems.addAll(fresh)

                if (currentTab == Tab.SEARCH) {
                    adapter.submitList(searchItems.toList())
                    if (searchItems.isEmpty()) {
                        showEmptyStatus("No webtoons found for \"$query\".")
                    } else {
                        hideStatus()
                    }
                }
            } catch (v: VerificationRequiredException) {
                lastFailedVerifyUrl = v.targetUrl
                if (currentTab == Tab.SEARCH) {
                    if (!autoLaunchedVerifyOnce && searchItems.isEmpty()) {
                        autoLaunchedVerifyOnce = true
                        verifyLauncher.launch(VerifyActivity.createIntent(this@MainActivity, v.targetUrl))
                    }
                    showError(getString(R.string.btn_verify_needed), v.targetUrl)
                }
            } catch (e: Exception) {
                if (currentTab == Tab.SEARCH && searchItems.isEmpty()) {
                    showError("Search failed: ${e.localizedMessage ?: "Network error"}", app.prefs.baseUrl)
                }
            } finally {
                isFetching = false
            }
        }
    }

    private fun openSeriesDetails(summary: SeriesSummary) {
        startActivity(
            DetailsActivity.createIntent(
                context = this,
                seriesUrl = summary.url,
                title = summary.title,
                coverUrl = summary.coverUrl
            )
        )
    }

    private fun showLoading(msg: String) {
        binding.statusContainer.visibility = View.VISIBLE
        binding.progressLoading.visibility = View.VISIBLE
        binding.statusButtons.visibility = View.GONE
        binding.tvStatusMessage.text = msg
    }

    private fun showEmptyStatus(msg: String) {
        binding.statusContainer.visibility = View.VISIBLE
        binding.progressLoading.visibility = View.GONE
        binding.statusButtons.visibility = View.GONE
        binding.tvStatusMessage.text = msg
    }

    private fun showError(msg: String, verifyUrl: String) {
        lastFailedVerifyUrl = verifyUrl
        binding.statusContainer.visibility = View.VISIBLE
        binding.progressLoading.visibility = View.GONE
        binding.statusButtons.visibility = View.VISIBLE
        binding.tvStatusMessage.text = msg
    }

    private fun hideStatus() {
        binding.statusContainer.visibility = View.GONE
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
        currentFocus?.windowToken?.let { imm.hideSoftInputFromWindow(it, 0) }
    }
}
