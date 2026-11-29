package com.toongod.mobile.ui

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.toongod.mobile.ToonGodMobileApp
import com.toongod.mobile.data.model.AutoScrollSpeed
import com.toongod.mobile.data.model.ChapterInfo
import com.toongod.mobile.data.model.ReaderChapterData
import com.toongod.mobile.data.model.VerificationRequiredException
import com.toongod.mobile.data.util.UrlHelper
import com.toongod.mobile.databinding.ActivityReaderBinding
import com.toongod.mobile.reader.AutoScrollDriver
import com.toongod.mobile.reader.StripTilePlanner
import com.toongod.mobile.reader.TiledChapterAdapter
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File

/**
 * Touchscreen phone webtoon reader fitting every panel 100% edge-to-edge across the viewport
 * with zero zoom, 0px seamless vertical stitching, and middle-screen double-tap overlay controls.
 */
class ReaderActivity : AppCompatActivity() {

    private lateinit var binding: ActivityReaderBinding
    private lateinit var app: ToonGodMobileApp
    private lateinit var layoutManager: LinearLayoutManager
    private lateinit var adapter: TiledChapterAdapter
    private lateinit var autoScrollDriver: AutoScrollDriver
    private lateinit var gestureDetector: GestureDetector

    private var seriesUrl: String = ""
    private var seriesTitle: String = ""
    private var coverUrl: String = ""
    private var currentChapterUrl: String = ""
    private var currentChapterTitle: String = ""

    private val chaptersAscending = mutableListOf<ChapterInfo>()
    private var readKeys: Set<String> = emptySet()
    private var chapterData: ReaderChapterData? = null

    private var resumePending = false
    private var targetResumeImageIndex = 0
    private var targetResumeImageProgress = 0f

    private var loadChapterJob: Job? = null
    private var downloadJob: Job? = null
    private var lastSaveTimestampMs = 0L

    private val hudHandler = Handler(Looper.getMainLooper())
    private val hideHudRunnable = Runnable { binding.tvReaderHud.visibility = View.GONE }

    private val verifyLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            loadCurrentChapter(resetScroll = false)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityReaderBinding.inflate(layoutInflater)
        setContentView(binding.root)

        app = application as ToonGodMobileApp
        UiHelpers.applyRotationPreference(this, app.prefs)
        UiHelpers.enableReaderFullscreen(this)

        readIntentExtras()
        setupReaderList()
        setupOverlayMenu()
        setupStatusControls()
        observeReadChapters()
        ensureFullChapterListInBackground()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (binding.readerMenuOverlay.visibility == View.VISIBLE) {
                    hideOverlayMenu()
                } else {
                    persistProgressNow(force = true)
                    finish()
                }
            }
        })

        loadCurrentChapter(resetScroll = false)
    }

    override fun onResume() {
        super.onResume()
        UiHelpers.applyRotationPreference(this, app.prefs)
        UiHelpers.enableReaderFullscreen(this)
    }

    override fun onPause() {
        autoScrollDriver.stop()
        persistProgressNow(force = true)
        super.onPause()
    }

    override fun onDestroy() {
        hudHandler.removeCallbacks(hideHudRunnable)
        autoScrollDriver.stop()
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        binding.recyclerReader.post {
            val newWidth = binding.recyclerReader.width.takeIf { it > 0 }
                ?: resources.displayMetrics.widthPixels
            if (newWidth != adapter.viewportWidthPx) {
                val snapshot = adapter.captureScrollSnapshot(layoutManager)
                adapter.updateViewportWidth(newWidth)
                if (snapshot != null && adapter.hasLoadedImage(snapshot.imageIndex)) {
                    val target = adapter.findAdapterTargetForImageProgress(
                        snapshot.imageIndex,
                        snapshot.imageProgress
                    )
                    if (target != null) {
                        layoutManager.scrollToPositionWithOffset(target.first, target.second)
                    }
                }
            }
        }
    }

    private fun readIntentExtras() {
        seriesUrl = intent.getStringExtra(EXTRA_SERIES_URL).orEmpty()
        seriesTitle = intent.getStringExtra(EXTRA_SERIES_TITLE).orEmpty()
        coverUrl = intent.getStringExtra(EXTRA_COVER_URL).orEmpty()
        currentChapterUrl = intent.getStringExtra(EXTRA_CHAPTER_URL).orEmpty()
        currentChapterTitle = intent.getStringExtra(EXTRA_CHAPTER_TITLE).orEmpty()

        val urls = intent.getStringArrayListExtra(EXTRA_CHAPTER_URLS).orEmpty()
        val titles = intent.getStringArrayListExtra(EXTRA_CHAPTER_TITLES).orEmpty()
        chaptersAscending.clear()
        for (i in urls.indices) {
            chaptersAscending.add(
                ChapterInfo(
                    url = urls[i],
                    title = titles.getOrElse(i) { "Chapter ${i + 1}" }
                )
            )
        }

        targetResumeImageIndex = intent.getIntExtra(EXTRA_RESUME_IMG_INDEX, 0).coerceAtLeast(0)
        targetResumeImageProgress = intent.getFloatExtra(EXTRA_RESUME_IMG_PROGRESS, 0f).coerceIn(0f, 1f)
        resumePending = targetResumeImageIndex > 0 || targetResumeImageProgress > 0.01f
    }

    private fun setupReaderList() {
        val initialWidth = resources.displayMetrics.widthPixels.coerceAtLeast(1)
        layoutManager = LinearLayoutManager(this)
        adapter = TiledChapterAdapter(
            scope = lifecycleScope,
            tileCache = app.tileCache,
            initialViewportWidthPx = initialWidth,
            onRetryImage = { imageIndex -> retrySingleImage(imageIndex) },
            onPrevChapter = { navigateRelativeChapter(-1) },
            onNextChapter = { navigateRelativeChapter(+1) },
            onOpenChapters = { openChapterPicker() },
            onOpenComments = { openChapterComments() }
        )

        binding.recyclerReader.apply {
            layoutManager = this@ReaderActivity.layoutManager
            adapter = this@ReaderActivity.adapter
            itemAnimator = null
            overScrollMode = View.OVER_SCROLL_NEVER
            setItemViewCacheSize(8)
        }

        autoScrollDriver = AutoScrollDriver(binding.recyclerReader) {
            runOnUiThread {
                updateAutoScrollButtons(AutoScrollSpeed.OFF)
                app.prefs.autoScrollSpeed = AutoScrollSpeed.OFF
                showTransientHud("Auto-Scroll finished")
            }
        }
        val savedSpeed = app.prefs.autoScrollSpeed
        autoScrollDriver.setSpeed(savedSpeed)
        updateAutoScrollButtons(savedSpeed)

        gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                val h = binding.recyclerReader.height
                val w = binding.recyclerReader.width
                if (h <= 0 || w <= 0) return false
                val inMiddleVert = e.y in (h * 0.15f)..(h * 0.85f)
                val inMiddleHoriz = e.x in (w * 0.10f)..(w * 0.90f)
                if (inMiddleVert && inMiddleHoriz) {
                    toggleOverlayMenu()
                    return true
                }
                return false
            }
        })

        binding.recyclerReader.addOnItemTouchListener(object : RecyclerView.SimpleOnItemTouchListener() {
            override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
                gestureDetector.onTouchEvent(e)
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> autoScrollDriver.setPausedByTouch(true)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> autoScrollDriver.setPausedByTouch(false)
                }
                return false
            }
        })

        binding.recyclerReader.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                val now = System.currentTimeMillis()
                if (now - lastSaveTimestampMs > 2500L) {
                    persistProgressNow(force = false)
                }
            }
        })

        binding.recyclerReader.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            val newW = right - left
            val oldW = oldRight - oldLeft
            if (newW > 0 && newW != oldW && newW != adapter.viewportWidthPx) {
                binding.recyclerReader.post {
                    val snapshot = adapter.captureScrollSnapshot(layoutManager)
                    adapter.updateViewportWidth(newW)
                    if (snapshot != null && adapter.hasLoadedImage(snapshot.imageIndex)) {
                        val target = adapter.findAdapterTargetForImageProgress(
                            snapshot.imageIndex,
                            snapshot.imageProgress
                        )
                        if (target != null) {
                            layoutManager.scrollToPositionWithOffset(target.first, target.second)
                        }
                    }
                }
            }
        }
    }

    private fun setupOverlayMenu() {
        binding.readerMenuOverlay.setOnClickListener { hideOverlayMenu() }
        binding.btnMenuTopClose.setOnClickListener { hideOverlayMenu() }
        binding.btnMenuBack.setOnClickListener {
            persistProgressNow(force = true)
            finish()
        }

        binding.btnAutoOff.setOnClickListener { chooseAutoScroll(AutoScrollSpeed.OFF) }
        binding.btnAutoSlow.setOnClickListener { chooseAutoScroll(AutoScrollSpeed.SLOW) }
        binding.btnAutoMedium.setOnClickListener { chooseAutoScroll(AutoScrollSpeed.MEDIUM) }
        binding.btnAutoFast.setOnClickListener { chooseAutoScroll(AutoScrollSpeed.FAST) }

        binding.btnMenuPrev.setOnClickListener {
            hideOverlayMenu()
            navigateRelativeChapter(-1)
        }
        binding.btnMenuNext.setOnClickListener {
            hideOverlayMenu()
            navigateRelativeChapter(+1)
        }
        binding.btnMenuChapters.setOnClickListener {
            hideOverlayMenu()
            openChapterPicker()
        }
        binding.btnMenuComments.setOnClickListener {
            hideOverlayMenu()
            openChapterComments()
        }
    }

    private fun setupStatusControls() {
        binding.btnReaderRetry.setOnClickListener { loadCurrentChapter(resetScroll = false) }
        binding.btnReaderVerify.setOnClickListener {
            val url = UrlHelper.reanchorToBase(currentChapterUrl, app.prefs.baseUrl)
            verifyLauncher.launch(VerifyActivity.createIntent(this, url))
        }
    }

    private fun observeReadChapters() {
        if (seriesUrl.isBlank()) return
        lifecycleScope.launch {
            app.repository.observeReadChapterKeys(seriesUrl).collectLatest { keys ->
                readKeys = keys
            }
        }
    }

    private fun ensureFullChapterListInBackground() {
        if (chaptersAscending.size > 1 || seriesUrl.isBlank()) return
        lifecycleScope.launch {
            runCatching {
                val details = app.repository.fetchSeriesDetails(seriesUrl)
                if (details.chaptersAscending.isNotEmpty()) {
                    chaptersAscending.clear()
                    chaptersAscending.addAll(details.chaptersAscending)
                    refreshOverlayDetails()
                }
            }
        }
    }

    private fun loadCurrentChapter(resetScroll: Boolean) {
        loadChapterJob?.cancel()
        downloadJob?.cancel()
        autoScrollDriver.setPausedByOverlay(true)

        if (resetScroll) {
            targetResumeImageIndex = 0
            targetResumeImageProgress = 0f
            resumePending = false
        }

        showReaderLoading("Loading $currentChapterTitle…")
        loadChapterJob = lifecycleScope.launch {
            try {
                val data = app.repository.fetchChapter(currentChapterUrl, seriesUrl)
                chapterData = data
                if (data.chapterTitle.isNotBlank()) {
                    currentChapterTitle = data.chapterTitle
                }

                if (data.imageUrls.isEmpty()) {
                    showReaderError("No chapter images found on this page.", canVerify = true)
                    return@launch
                }

                hideReaderStatus()
                val (prevUrl, nextUrl) = resolvePrevNextUrls()
                adapter.setChapterSkeleton(
                    imageUrls = data.imageUrls,
                    chapterTitle = currentChapterTitle,
                    hasPrev = prevUrl != null,
                    hasNext = nextUrl != null
                )
                binding.recyclerReader.scrollToPosition(0)
                autoScrollDriver.setPausedByOverlay(false)
                refreshOverlayDetails()
                startDownloadingImages(data)
            } catch (v: VerificationRequiredException) {
                showReaderError("Verification required to load chapter.", canVerify = true)
                verifyLauncher.launch(VerifyActivity.createIntent(this@ReaderActivity, v.targetUrl))
            } catch (e: Exception) {
                showReaderError("Failed to load chapter: ${e.localizedMessage ?: "Network error"}", canVerify = true)
            }
        }
    }

    private fun startDownloadingImages(data: ReaderChapterData) {
        downloadJob?.cancel()
        val urls = data.imageUrls
        val referer = data.chapterUrl

        val orderedIndices = buildPriorityOrder(urls.size, targetResumeImageIndex)
        val semaphore = Semaphore(3)

        downloadJob = lifecycleScope.launch {
            var verifyTriggered = false
            for (idx in orderedIndices) {
                if (verifyTriggered) break
                launch {
                    semaphore.withPermit {
                        if (verifyTriggered) return@withPermit
                        try {
                            val stripped = try {
                                app.stripDownloader.downloadAndMeasure(urls[idx], referer)
                            } catch (v: VerificationRequiredException) {
                                throw v
                            } catch (_: Exception) {
                                delay(900L)
                                app.stripDownloader.downloadAndMeasure(urls[idx], referer)
                            }
                            val slices = StripTilePlanner.sliceImage(
                                imageIndex = idx,
                                srcWidth = stripped.width,
                                srcHeight = stripped.height,
                                supportsRegionDecoder = stripped.supportsRegionDecoder
                            )
                            applyDownloadedSlicesPreservingViewport(idx, stripped.file, slices)
                        } catch (v: VerificationRequiredException) {
                            verifyTriggered = true
                            showReaderError("Site check required for chapter images.", canVerify = true)
                            verifyLauncher.launch(VerifyActivity.createIntent(this@ReaderActivity, v.targetUrl))
                        } catch (e: Exception) {
                            adapter.markPendingError(idx, e.localizedMessage ?: "Load failed")
                        }
                    }
                }
            }
        }
    }

    private fun buildPriorityOrder(totalCount: Int, focusIdx: Int): List<Int> {
        if (focusIdx <= 0 || focusIdx >= totalCount) {
            return (0 until totalCount).toList()
        }
        val list = ArrayList<Int>(totalCount)
        val start = (focusIdx - 1).coerceAtLeast(0)
        for (i in start until totalCount) list.add(i)
        for (i in (start - 1) downTo 0) list.add(i)
        return list
    }

    private fun applyDownloadedSlicesPreservingViewport(
        imageIndex: Int,
        file: File,
        slices: List<StripTilePlanner.SourceSlice>
    ) {
        val firstVisibleBefore = layoutManager.findFirstVisibleItemPosition()
        val firstViewTopBefore = layoutManager.findViewByPosition(firstVisibleBefore)?.top ?: 0

        val replacedPos = adapter.replacePendingWithSlices(imageIndex, file, slices)
        if (replacedPos < 0) return

        if (resumePending && imageIndex == targetResumeImageIndex) {
            resumePending = false
            val target = adapter.findAdapterTargetForImageProgress(
                targetResumeImageIndex,
                targetResumeImageProgress
            )
            if (target != null) {
                layoutManager.scrollToPositionWithOffset(target.first, target.second)
                return
            }
        }

        if (firstVisibleBefore != RecyclerView.NO_POSITION &&
            replacedPos < firstVisibleBefore &&
            slices.size > 1
        ) {
            val netDelta = slices.size - 1
            layoutManager.scrollToPositionWithOffset(firstVisibleBefore + netDelta, firstViewTopBefore)
        }
    }

    private fun retrySingleImage(imageIndex: Int) {
        val data = chapterData ?: return
        val url = data.imageUrls.getOrNull(imageIndex) ?: return
        adapter.clearPendingError(imageIndex)
        lifecycleScope.launch {
            try {
                val stripped = app.stripDownloader.downloadAndMeasure(url, data.chapterUrl)
                val slices = StripTilePlanner.sliceImage(
                    imageIndex = imageIndex,
                    srcWidth = stripped.width,
                    srcHeight = stripped.height,
                    supportsRegionDecoder = stripped.supportsRegionDecoder
                )
                applyDownloadedSlicesPreservingViewport(imageIndex, stripped.file, slices)
            } catch (v: VerificationRequiredException) {
                verifyLauncher.launch(VerifyActivity.createIntent(this@ReaderActivity, v.targetUrl))
            } catch (e: Exception) {
                adapter.markPendingError(imageIndex, e.localizedMessage ?: "Retry failed")
            }
        }
    }

    private fun resolvePrevNextUrls(): Pair<String?, String?> {
        val curKey = UrlHelper.pathKey(currentChapterUrl)
        val idx = chaptersAscending.indexOfFirst { UrlHelper.pathKey(it.url) == curKey }
        val prevFromList = if (idx > 0) chaptersAscending[idx - 1].url else null
        val nextFromList = if (idx in 0 until chaptersAscending.lastIndex) chaptersAscending[idx + 1].url else null

        val prev = prevFromList ?: chapterData?.prevChapterUrl
        val next = nextFromList ?: chapterData?.nextChapterUrl
        return prev to next
    }

    private fun navigateRelativeChapter(offset: Int) {
        val (prevUrl, nextUrl) = resolvePrevNextUrls()
        val targetUrl = if (offset < 0) prevUrl else nextUrl
        if (targetUrl.isNullOrBlank()) {
            showTransientHud(if (offset < 0) "Already at first chapter" else "Already at latest chapter")
            return
        }

        persistProgressNow(force = true)
        val targetKey = UrlHelper.pathKey(targetUrl)
        val matched = chaptersAscending.firstOrNull { UrlHelper.pathKey(it.url) == targetKey }
        currentChapterUrl = targetUrl
        currentChapterTitle = matched?.title ?: "Chapter"
        loadCurrentChapter(resetScroll = true)
    }

    private fun openChapterPicker() {
        if (chaptersAscending.isEmpty()) {
            showTransientHud("Chapter list still loading…")
            return
        }
        autoScrollDriver.setPausedByOverlay(true)
        val dialog = ChapterPickerDialog(
            context = this,
            chaptersAscending = chaptersAscending,
            currentChapterUrl = currentChapterUrl,
            readKeys = readKeys
        ) { selected ->
            persistProgressNow(force = true)
            currentChapterUrl = selected.url
            currentChapterTitle = selected.title
            loadCurrentChapter(resetScroll = true)
        }
        dialog.setOnDismissListener {
            if (binding.readerMenuOverlay.visibility != View.VISIBLE) {
                autoScrollDriver.setPausedByOverlay(false)
            }
        }
        dialog.show()
    }

    private fun openChapterComments() {
        val url = UrlHelper.reanchorToBase(currentChapterUrl, app.prefs.baseUrl)
        val heading = if (seriesTitle.isNotBlank()) {
            "$seriesTitle — $currentChapterTitle Comments"
        } else {
            "$currentChapterTitle Comments"
        }
        startActivity(CommentsActivity.createIntent(this, url, heading))
    }

    private fun chooseAutoScroll(speed: AutoScrollSpeed) {
        app.prefs.autoScrollSpeed = speed
        autoScrollDriver.setSpeed(speed)
        updateAutoScrollButtons(speed)
        showTransientHud("Auto-Scroll: ${speed.label}")
        hideOverlayMenu()
    }

    private fun updateAutoScrollButtons(speed: AutoScrollSpeed) {
        binding.btnAutoOff.isSelected = speed == AutoScrollSpeed.OFF
        binding.btnAutoSlow.isSelected = speed == AutoScrollSpeed.SLOW
        binding.btnAutoMedium.isSelected = speed == AutoScrollSpeed.MEDIUM
        binding.btnAutoFast.isSelected = speed == AutoScrollSpeed.FAST
    }

    private fun toggleOverlayMenu() {
        if (binding.readerMenuOverlay.visibility == View.VISIBLE) {
            hideOverlayMenu()
        } else {
            showOverlayMenu()
        }
    }

    private fun showOverlayMenu() {
        autoScrollDriver.setPausedByOverlay(true)
        refreshOverlayDetails()
        binding.readerMenuOverlay.visibility = View.VISIBLE
    }

    private fun hideOverlayMenu() {
        binding.readerMenuOverlay.visibility = View.GONE
        autoScrollDriver.setPausedByOverlay(false)
        UiHelpers.enableReaderFullscreen(this)
    }

    private fun refreshOverlayDetails() {
        binding.tvMenuChapterTitle.text = currentChapterTitle
        val pct = adapter.getReadProgressPercent(layoutManager)
        binding.tvMenuSubtitle.text = "Progress: $pct% • Auto-Scroll: ${autoScrollDriver.getSpeed().label}"

        val (prevUrl, nextUrl) = resolvePrevNextUrls()
        binding.btnMenuPrev.isEnabled = prevUrl != null
        binding.btnMenuPrev.alpha = if (prevUrl != null) 1f else 0.4f
        binding.btnMenuNext.isEnabled = nextUrl != null
        binding.btnMenuNext.alpha = if (nextUrl != null) 1f else 0.4f
    }

    private fun showTransientHud(text: String) {
        binding.tvReaderHud.text = text
        binding.tvReaderHud.visibility = View.VISIBLE
        hudHandler.removeCallbacks(hideHudRunnable)
        hudHandler.postDelayed(hideHudRunnable, 1600L)
    }

    private fun persistProgressNow(force: Boolean) {
        if (seriesUrl.isBlank() || currentChapterUrl.isBlank()) return
        val snapshot = adapter.captureScrollSnapshot(layoutManager) ?: return
        if (!force && System.currentTimeMillis() - lastSaveTimestampMs < 2000L) return
        lastSaveTimestampMs = System.currentTimeMillis()

        lifecycleScope.launch {
            app.repository.saveReadingProgress(
                seriesUrl = seriesUrl,
                seriesTitle = seriesTitle.ifBlank { currentChapterTitle },
                coverUrl = coverUrl,
                chapterUrl = currentChapterUrl,
                chapterTitle = currentChapterTitle,
                scrollImageIndex = snapshot.imageIndex,
                scrollImageProgress = snapshot.imageProgress
            )
        }
    }

    private fun showReaderLoading(msg: String) {
        binding.readerStatusOverlay.visibility = View.VISIBLE
        binding.readerProgress.visibility = View.VISIBLE
        binding.readerStatusButtons.visibility = View.GONE
        binding.tvReaderStatus.text = msg
    }

    private fun showReaderError(msg: String, canVerify: Boolean) {
        binding.readerStatusOverlay.visibility = View.VISIBLE
        binding.readerProgress.visibility = View.GONE
        binding.readerStatusButtons.visibility = View.VISIBLE
        binding.btnReaderVerify.visibility = if (canVerify) View.VISIBLE else View.GONE
        binding.tvReaderStatus.text = msg
    }

    private fun hideReaderStatus() {
        binding.readerStatusOverlay.visibility = View.GONE
    }

    companion object {
        private const val EXTRA_SERIES_URL = "extra_series_url"
        private const val EXTRA_SERIES_TITLE = "extra_series_title"
        private const val EXTRA_COVER_URL = "extra_cover_url"
        private const val EXTRA_CHAPTER_URL = "extra_chapter_url"
        private const val EXTRA_CHAPTER_TITLE = "extra_chapter_title"
        private const val EXTRA_CHAPTER_URLS = "extra_chapter_urls"
        private const val EXTRA_CHAPTER_TITLES = "extra_chapter_titles"
        private const val EXTRA_RESUME_IMG_INDEX = "extra_resume_img_index"
        private const val EXTRA_RESUME_IMG_PROGRESS = "extra_resume_img_progress"

        fun createIntent(
            context: Context,
            seriesUrl: String,
            seriesTitle: String,
            coverUrl: String,
            chapterUrl: String,
            chapterTitle: String,
            chapterUrls: ArrayList<String>,
            chapterTitles: ArrayList<String>,
            resumeImageIndex: Int = 0,
            resumeImageProgress: Float = 0f
        ): Intent {
            return Intent(context, ReaderActivity::class.java).apply {
                putExtra(EXTRA_SERIES_URL, seriesUrl)
                putExtra(EXTRA_SERIES_TITLE, seriesTitle)
                putExtra(EXTRA_COVER_URL, coverUrl)
                putExtra(EXTRA_CHAPTER_URL, chapterUrl)
                putExtra(EXTRA_CHAPTER_TITLE, chapterTitle)
                putStringArrayListExtra(EXTRA_CHAPTER_URLS, chapterUrls)
                putStringArrayListExtra(EXTRA_CHAPTER_TITLES, chapterTitles)
                putExtra(EXTRA_RESUME_IMG_INDEX, resumeImageIndex)
                putExtra(EXTRA_RESUME_IMG_PROGRESS, resumeImageProgress)
            }
        }
    }
}
