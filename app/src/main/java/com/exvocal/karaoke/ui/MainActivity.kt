package com.exvocal.karaoke.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.exvocal.karaoke.BuildConfig
import com.exvocal.karaoke.R
import com.exvocal.karaoke.data.KaraokeRepository
import com.exvocal.karaoke.databinding.ActivityMainBinding
import com.exvocal.karaoke.lyrics.LrcParser
import com.exvocal.karaoke.lyrics.LyricLine
import com.exvocal.karaoke.model.Song
import com.exvocal.karaoke.model.SongSource
import com.exvocal.karaoke.remote.QrCodeGenerator
import com.exvocal.karaoke.remote.QrRemoteServer
import com.exvocal.karaoke.updater.GitHubUpdater
import com.exvocal.karaoke.updater.ReleaseInfo
import com.exvocal.karaoke.updater.UpdateCheckResult
import com.exvocal.karaoke.youtube.YouTubeKaraokeSearch
import com.exvocal.karaoke.youtube.YouTubeStreamResolver
import kotlinx.coroutines.launch
import java.io.ByteArrayInputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity(), QrRemoteServer.RemoteCommandListener {

    private enum class Tab {
        HOME, SEARCH, TOP_INDO, TOP_DUNIA, LOCAL
    }

    private lateinit var binding: ActivityMainBinding
    private lateinit var songAdapter: SongAdapter
    private lateinit var queueAdapter: QueueAdapter
    private lateinit var pauseQueueAdapter: QueueAdapter
    private lateinit var sidebarQueueAdapter: QueueAdapter
    private lateinit var overlaySearchAdapter: SongAdapter
    private lateinit var categoryAdapter: CategoryAdapter

    private lateinit var youtubeWebView: WebView
    private lateinit var playerView: PlayerView
    private var exoPlayer: ExoPlayer? = null

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private var currentTab = Tab.HOME
    private var currentSong: Song? = null
    private var isYouTubeMode = false
    private var isCurrentlyPlaying = false
    private var isFullscreenMode = false
    private var isReparenting = false
    private var lyrics: List<LyricLine> = emptyList()

    private val clockFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val mainHandler = Handler(Looper.getMainLooper())

    private val clockRunnable = object : Runnable {
        override fun run() {
            binding.tvClock.text = clockFormat.format(Date())
            mainHandler.postDelayed(this, 1000L)
        }
    }

    private val lyricsRunnable = object : Runnable {
        override fun run() {
            val p = exoPlayer
            if (p != null && !isYouTubeMode && lyrics.isNotEmpty() && isFullscreenMode) {
                val pos = p.currentPosition.coerceAtLeast(0L)
                val idx = LrcParser.findActiveIndex(lyrics, pos)
                if (idx >= 0) {
                    binding.tvLyricPrev.text = if (idx > 0) lyrics[idx - 1].text else ""
                    binding.tvLyricCurrent.text = lyrics[idx].text
                    binding.tvLyricNext.text = if (idx + 1 < lyrics.size) lyrics[idx + 1].text else ""
                }
            }
            mainHandler.postDelayed(this, 250L)
        }
    }

    private val queueListener: () -> Unit = {
        runOnUiThread { refreshQueuePanels() }
    }

    private val storagePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.any { it }) {
            scanLocalFiles()
        } else {
            Toast.makeText(this, "Izin penyimpanan diperlukan untuk scan USB/Lokal.", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.tvSubtitle.text = "by Frandi Agustian"
        binding.tvTopVersion.text = "v${BuildConfig.VERSION_NAME}"

        initPlayerViews()
        setupCategories()
        setupSongLists()
        setupQueuePanels()
        setupNavigationAndActions()
        applyResponsiveLayout()

        KaraokeRepository.addQueueListener(queueListener)
        refreshQueuePanels()
        showTab(Tab.HOME)

        QrRemoteServer.start()
        QrRemoteServer.setListener(this)
        mainHandler.post(clockRunnable)
        mainHandler.post(lyricsRunnable)

        binding.navHome.requestFocus()
        checkForUpdates(manual = false)
    }

    override fun onResume() {
        super.onResume()
        QrRemoteServer.setListener(this)
        refreshQueuePanels()
        updateMiniPlayerBar()
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacksAndMessages(null)
        KaraokeRepository.removeQueueListener(queueListener)
        exoPlayer?.release()
        exoPlayer = null
        youtubeWebView.destroy()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun initPlayerViews() {
        youtubeWebView = WebView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            visibility = View.GONE
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            webChromeClient = object : WebChromeClient() {
                override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                    if (view == null) return
                    customView?.let { binding.customFullscreenContainer.removeView(it) }
                    customView = view
                    customViewCallback = callback
                    binding.customFullscreenContainer.addView(view)
                    binding.customFullscreenContainer.visibility = View.VISIBLE
                }

                override fun onHideCustomView() {
                    customView?.let { binding.customFullscreenContainer.removeView(it) }
                    customView = null
                    binding.customFullscreenContainer.visibility = View.GONE
                    customViewCallback?.onCustomViewHidden()
                    customViewCallback = null
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val url = request?.url?.toString()?.lowercase().orEmpty()
                    if (url.contains("doubleclick.net") ||
                        url.contains("googlesyndication.com") ||
                        url.contains("googleadservices.com") ||
                        url.contains("/pagead/") ||
                        url.contains("/api/stats/ads") ||
                        url.contains("/ptracking")
                    ) {
                        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                    }
                    return super.shouldInterceptRequest(view, request)
                }

                override fun onPageCommitVisible(view: WebView?, url: String?) {
                    super.onPageCommitVisible(view, url)
                    if (url != null && url.contains("youtube.com/watch")) {
                        view?.evaluateJavascript(buildCleanWatchJs(), null)
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (url != null && url.contains("youtube.com/watch")) {
                        view?.evaluateJavascript(buildCleanWatchJs(), null)
                        for (delay in listOf(700L, 1500L, 2500L, 4000L)) {
                            mainHandler.postDelayed({
                                if (isYouTubeMode && currentSong != null) {
                                    youtubeWebView.evaluateJavascript(buildCleanWatchJs(), null)
                                }
                            }, delay)
                        }
                    }
                }
            }
            addJavascriptInterface(YouTubeJsBridge(), "AndroidBridge")
        }

        playerView = PlayerView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            useController = false
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            visibility = View.GONE
        }

        exoPlayer = ExoPlayer.Builder(this).build().also { exo ->
            playerView.player = exo
            exo.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    binding.playerLoading.visibility =
                        if (playbackState == Player.STATE_BUFFERING && isFullscreenMode) View.VISIBLE else View.GONE
                    if (playbackState == Player.STATE_ENDED) {
                        playNextInQueueOrStop()
                    }
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    if (!isYouTubeMode) {
                        onPlaybackStateUpdated(isPlaying)
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    Toast.makeText(this@MainActivity, "Error: ${error.localizedMessage}", Toast.LENGTH_SHORT).show()
                }
            })
        }

        binding.fullscreenVideoSlot.addView(youtubeWebView)
        binding.fullscreenVideoSlot.addView(playerView)
        binding.heroVideoSlot.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (!isFullscreenMode && currentSong != null && currentTab == Tab.HOME) {
                positionMiniVideoOverHero()
            }
        }
    }

    private fun hideSystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun showSystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.show(WindowInsetsCompat.Type.systemBars())
    }

    private fun positionMiniVideoOverHero() {
        if (isFullscreenMode || currentSong == null || currentTab != Tab.HOME) return
        val w = binding.heroVideoSlot.width
        val h = binding.heroVideoSlot.height
        if (w <= 0 || h <= 0) return

        val heroLoc = IntArray(2)
        val layerLoc = IntArray(2)
        binding.heroVideoSlot.getLocationInWindow(heroLoc)
        binding.fullscreenPlayerLayer.getLocationInWindow(layerLoc)

        val lp = FrameLayout.LayoutParams(w, h).apply {
            leftMargin = heroLoc[0] - layerLoc[0]
            topMargin = heroLoc[1] - layerLoc[1]
        }
        binding.fullscreenVideoSlot.layoutParams = lp
    }

    private fun applyResponsiveLayout() {
        val screenWidthDp = resources.configuration.screenWidthDp
        val isCompactPhone = screenWidthDp < 640
        binding.rightQueuePanel.visibility = if (isCompactPhone) View.GONE else View.VISIBLE
        binding.rvCategories.layoutManager = GridLayoutManager(this, 4)
    }

    private fun setupCategories() {
        categoryAdapter = CategoryAdapter(KaraokeRepository.getCategories()) { category ->
            binding.etSearch.setText(category.name)
            performYouTubeSearch(category.query, "Kategori: ${category.name}")
        }
        binding.rvCategories.layoutManager = GridLayoutManager(this, 4)
        binding.rvCategories.adapter = categoryAdapter
    }

    private fun setupSongLists() {
        songAdapter = SongAdapter(
            onPlayClick = { song, _ -> playSongFullscreen(song) },
            onSecondaryClick = { song, _ ->
                KaraokeRepository.addToQueue(song)
            }
        )
        binding.rvSongs.layoutManager = LinearLayoutManager(this)
        binding.rvSongs.adapter = songAdapter

        overlaySearchAdapter = SongAdapter(
            onPlayClick = { song, _ -> playSongFullscreen(song) },
            onSecondaryClick = { song, _ ->
                KaraokeRepository.addToQueue(song)
            }
        )
        binding.rvPlayerSearchResults.layoutManager = LinearLayoutManager(this)
        binding.rvPlayerSearchResults.adapter = overlaySearchAdapter
    }

    private fun setupQueuePanels() {
        queueAdapter = QueueAdapter(
            onPlayClick = { song, idx ->
                KaraokeRepository.removeFromQueue(idx)
                playSongFullscreen(song)
            },
            onRemoveClick = { idx -> KaraokeRepository.removeFromQueue(idx) }
        )
        binding.rvQueue.layoutManager = LinearLayoutManager(this)
        binding.rvQueue.adapter = queueAdapter

        pauseQueueAdapter = QueueAdapter(
            onPlayClick = { song, idx ->
                KaraokeRepository.removeFromQueue(idx)
                playSongFullscreen(song)
            },
            onRemoveClick = { idx -> KaraokeRepository.removeFromQueue(idx) }
        )
        binding.rvPauseQueue.layoutManager = LinearLayoutManager(this)
        binding.rvPauseQueue.adapter = pauseQueueAdapter

        sidebarQueueAdapter = QueueAdapter(
            onPlayClick = { song, idx ->
                KaraokeRepository.removeFromQueue(idx)
                playSongFullscreen(song)
            },
            onRemoveClick = { idx -> KaraokeRepository.removeFromQueue(idx) }
        )
        binding.rvSidebarQueue.layoutManager = LinearLayoutManager(this)
        binding.rvSidebarQueue.adapter = sidebarQueueAdapter
    }

    private fun setupNavigationAndActions() {
        binding.navHome.setOnClickListener {
            binding.etSearch.setText("")
            showTab(Tab.HOME)
        }
        binding.navSearch.setOnClickListener {
            showTab(Tab.SEARCH)
            binding.etSearch.requestFocus()
        }
        binding.navTopIndo.setOnClickListener {
            showTab(Tab.TOP_INDO)
            performYouTubeSearch("Karaoke Pop Indonesia Terpopuler", "Top Karaoke Indonesia")
        }
        binding.navTopDunia.setOnClickListener {
            showTab(Tab.TOP_DUNIA)
            performYouTubeSearch("Karaoke English Pop Hits World", "Top Karaoke Dunia")
        }
        binding.navLocal.setOnClickListener {
            showTab(Tab.LOCAL)
            requestStorageAndScan()
        }

        binding.btnTopQr.setOnClickListener { showQrRemoteDialog() }
        binding.btnTopDonate.setOnClickListener { showDonateDialog() }
        binding.btnTopUpdate.setOnClickListener { checkForUpdates(manual = true) }
        binding.btnBackHome.setOnClickListener {
            binding.etSearch.setText("")
            showTab(Tab.HOME)
        }

        binding.btnQueueClear.setOnClickListener {
            KaraokeRepository.clearQueue()
        }

        binding.btnSearchGo.setOnClickListener { triggerSearchFromInput() }
        binding.etSearch.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                triggerSearchFromInput()
                true
            } else {
                false
            }
        }

        binding.heroRightContainer.setOnClickListener {
            if (currentSong != null) {
                enterFullscreenMode()
            }
        }

        binding.btnMiniPlay.setOnClickListener {
            if (currentSong != null) {
                togglePlayPause()
            } else {
                val next = KaraokeRepository.popNextFromQueue()
                if (next != null) {
                    playSongFullscreen(next)
                } else {
                    Toast.makeText(this, "Cari lagu untuk mulai bernyanyi", Toast.LENGTH_SHORT).show()
                }
            }
        }

        binding.btnMiniStop.setOnClickListener {
            stopPlayback()
        }

        binding.btnMiniNext.setOnClickListener {
            val next = KaraokeRepository.popNextFromQueue()
            if (next != null) {
                playSongFullscreen(next)
            } else {
                Toast.makeText(this, "Antrian kosong", Toast.LENGTH_SHORT).show()
            }
        }

        // Fullscreen Overlays
        binding.btnPauseResume.setOnClickListener { togglePlayPause() }
        binding.btnPauseNext.setOnClickListener { playNextInQueueOrStay() }
        binding.btnPauseSearch.setOnClickListener { showBackSearchSidebar(true) }
        binding.btnPauseExit.setOnClickListener { minimizeToBeranda() }

        binding.btnOverlayClose.setOnClickListener { showBackSearchSidebar(false) }
        binding.btnOverlayExitHome.setOnClickListener { minimizeToBeranda() }
        binding.btnPlayerSearchClear.setOnClickListener {
            binding.etPlayerSearch.setText("")
            binding.etPlayerSearch.requestFocus()
        }
        binding.btnPlayerSearchGo.setOnClickListener { performOverlaySearch() }
        binding.etPlayerSearch.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                performOverlaySearch()
                true
            } else {
                false
            }
        }
    }

    private fun triggerSearchFromInput() {
        hideKeyboard(binding.etSearch)
        binding.etSearch.clearFocus()
        val raw = binding.etSearch.text?.toString()?.trim().orEmpty()
        if (raw.isEmpty()) {
            Toast.makeText(this, "Ketik judul lagu atau nama penyanyi", Toast.LENGTH_SHORT).show()
            return
        }
        val effective = YouTubeKaraokeSearch.buildKaraokeQuery(raw)
        performYouTubeSearch(raw, "Hasil Pencarian : \"$effective\"")
    }

    private fun performOverlaySearch() {
        hideKeyboard(binding.etPlayerSearch)
        binding.etPlayerSearch.clearFocus()
        val raw = binding.etPlayerSearch.text?.toString()?.trim().orEmpty()
        if (raw.isEmpty()) return
        binding.pbPlayerSearch.visibility = View.VISIBLE
        lifecycleScope.launch {
            try {
                val results = YouTubeKaraokeSearch.search(raw, 15)
                binding.pbPlayerSearch.visibility = View.GONE
                overlaySearchAdapter.submitList(results, queueMode = false)
            } catch (e: Exception) {
                binding.pbPlayerSearch.visibility = View.GONE
                Toast.makeText(this@MainActivity, "Gagal mencari: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun hideKeyboard(view: View) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(view.windowToken, 0)
    }

    private fun performYouTubeSearch(rawQuery: String, headerTitle: String) {
        showTab(Tab.SEARCH)
        binding.tvListTitle.text = headerTitle
        binding.pbSearchLoading.visibility = View.VISIBLE
        binding.tvEmptyList.visibility = View.GONE

        lifecycleScope.launch {
            try {
                val results = YouTubeKaraokeSearch.search(rawQuery, 20)
                binding.pbSearchLoading.visibility = View.GONE
                songAdapter.submitList(results, queueMode = false)
                if (results.isEmpty()) {
                    binding.tvEmptyList.visibility = View.VISIBLE
                    binding.tvEmptyList.text = "Tidak ada hasil YouTube untuk \"$rawQuery\"."
                } else {
                    binding.tvEmptyList.visibility = View.GONE
                }
            } catch (e: Exception) {
                binding.pbSearchLoading.visibility = View.GONE
                binding.tvEmptyList.visibility = View.VISIBLE
                binding.tvEmptyList.text = "Gagal mencari di YouTube: ${e.localizedMessage}"
            }
        }
    }

    private fun showTab(tab: Tab) {
        currentTab = tab
        binding.navHome.isSelected = tab == Tab.HOME
        binding.navSearch.isSelected = tab == Tab.SEARCH
        binding.navTopIndo.isSelected = tab == Tab.TOP_INDO
        binding.navTopDunia.isSelected = tab == Tab.TOP_DUNIA
        binding.navLocal.isSelected = tab == Tab.LOCAL

        if (tab == Tab.HOME) {
            binding.homeContainer.visibility = View.VISIBLE
            binding.listContainer.visibility = View.GONE
            if (!isFullscreenMode && currentSong != null) {
                binding.fullscreenPlayerLayer.visibility = View.VISIBLE
                binding.heroVideoSlot.post { positionMiniVideoOverHero() }
            }
        } else {
            binding.homeContainer.visibility = View.GONE
            binding.listContainer.visibility = View.VISIBLE
            if (!isFullscreenMode) {
                binding.fullscreenPlayerLayer.visibility = View.GONE
            }
        }
    }

    private fun playSongFullscreen(song: Song) {
        currentSong = song
        isCurrentlyPlaying = true
        KaraokeRepository.currentPlayingSong = song
        enterFullscreenMode()

        binding.pauseQueueOverlay.visibility = View.GONE
        binding.backSidebarOverlay.visibility = View.GONE
        updateHeroAndMiniBar()

        if (song.source == SongSource.YOUTUBE && !song.youtubeVideoId.isNullOrBlank()) {
            binding.playerLoading.visibility = View.VISIBLE
            exoPlayer?.pause()

            lifecycleScope.launch {
                val resolved = YouTubeStreamResolver.resolvePlayableUrl(song.youtubeVideoId)
                if (resolved != null) {
                    isYouTubeMode = false
                    youtubeWebView.loadUrl("about:blank")
                    youtubeWebView.visibility = View.GONE
                    playerView.visibility = View.VISIBLE
                    binding.lyricsContainer.visibility = View.GONE

                    val dataSourceFactory = DefaultHttpDataSource.Factory()
                        .setUserAgent(resolved.userAgent)
                        .setAllowCrossProtocolRedirects(true)
                    val mediaFactory = DefaultMediaSourceFactory(dataSourceFactory)
                    val mediaSource = if (!resolved.audioUrl.isNullOrBlank()) {
                        val videoSrc = mediaFactory.createMediaSource(MediaItem.fromUri(resolved.videoUrl))
                        val audioSrc = mediaFactory.createMediaSource(MediaItem.fromUri(resolved.audioUrl))
                        MergingMediaSource(videoSrc, audioSrc)
                    } else {
                        mediaFactory.createMediaSource(MediaItem.fromUri(resolved.videoUrl))
                    }

                    exoPlayer?.apply {
                        setMediaSource(mediaSource)
                        prepare()
                        playWhenReady = true
                    }
                } else {
                    isYouTubeMode = true
                    playerView.visibility = View.GONE
                    binding.lyricsContainer.visibility = View.GONE
                    youtubeWebView.visibility = View.VISIBLE
                    youtubeWebView.loadUrl("https://m.youtube.com/watch?v=${song.youtubeVideoId}")
                    binding.playerLoading.visibility = View.GONE
                }
            }
        } else {
            isYouTubeMode = false
            youtubeWebView.loadUrl("about:blank")
            youtubeWebView.visibility = View.GONE
            playerView.visibility = View.VISIBLE
            loadLyrics(song)

            exoPlayer?.apply {
                setMediaItem(MediaItem.fromUri(song.mediaUri))
                prepare()
                playWhenReady = true
            }
        }
    }

    private fun enterFullscreenMode() {
        isFullscreenMode = true
        hideSystemBars()
        binding.heroVideoSlot.visibility = View.GONE
        binding.heroDefaultBrand.visibility = View.VISIBLE
        binding.fullscreenPlayerLayer.setBackgroundColor(Color.BLACK)
        binding.fullscreenPlayerLayer.isClickable = true
        binding.fullscreenVideoSlot.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
        binding.fullscreenVideoSlot.setOnClickListener(null)
        binding.fullscreenVideoSlot.isClickable = false
        binding.fullscreenPlayerLayer.visibility = View.VISIBLE
        binding.pauseQueueOverlay.visibility = View.GONE
        binding.backSidebarOverlay.visibility = View.GONE
    }

    private fun minimizeToBeranda() {
        isFullscreenMode = false
        showSystemBars()
        binding.pauseQueueOverlay.visibility = View.GONE
        binding.backSidebarOverlay.visibility = View.GONE
        binding.lyricsContainer.visibility = View.GONE
        binding.playerLoading.visibility = View.GONE
        binding.etSearch.setText("")

        if (currentSong != null) {
            binding.fullscreenPlayerLayer.setBackgroundColor(Color.TRANSPARENT)
            binding.fullscreenPlayerLayer.isClickable = false
            binding.fullscreenPlayerLayer.visibility = View.VISIBLE
            binding.heroDefaultBrand.visibility = View.GONE
            binding.heroVideoSlot.visibility = View.VISIBLE
            binding.fullscreenVideoSlot.setOnClickListener { enterFullscreenMode() }
            binding.fullscreenVideoSlot.isClickable = true
        } else {
            binding.fullscreenPlayerLayer.visibility = View.GONE
        }
        showTab(Tab.HOME)
        binding.heroVideoSlot.post { positionMiniVideoOverHero() }
        updateHeroAndMiniBar()
    }

    private fun stopPlayback() {
        isCurrentlyPlaying = false
        isFullscreenMode = false
        showSystemBars()
        currentSong = null
        KaraokeRepository.currentPlayingSong = null

        exoPlayer?.stop()
        exoPlayer?.clearMediaItems()
        youtubeWebView.loadUrl("about:blank")
        youtubeWebView.visibility = View.GONE
        playerView.visibility = View.GONE

        binding.fullscreenPlayerLayer.visibility = View.GONE
        binding.fullscreenPlayerLayer.setBackgroundColor(Color.BLACK)
        binding.heroVideoSlot.visibility = View.GONE
        binding.heroDefaultBrand.visibility = View.VISIBLE
        updateHeroAndMiniBar()
    }

    private fun loadLyrics(song: Song) {
        val raw = when {
            !song.lrcContent.isNullOrBlank() -> song.lrcContent
            !song.lrcPath.isNullOrBlank() -> try { File(song.lrcPath).readText() } catch (_: Exception) { null }
            else -> null
        }
        lyrics = LrcParser.parse(raw)
        binding.lyricsContainer.visibility = if (lyrics.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun onPlaybackStateUpdated(isPlaying: Boolean) {
        runOnUiThread {
            if (!isPlaying && isReparenting) return@runOnUiThread
            isCurrentlyPlaying = isPlaying
            updateHeroAndMiniBar()
            if (isFullscreenMode) {
                if (isPlaying) {
                    binding.pauseQueueOverlay.visibility = View.GONE
                } else if (binding.backSidebarOverlay.visibility != View.VISIBLE) {
                    showPauseQueueOverlay(true)
                }
            }
        }
    }

    private fun showPauseQueueOverlay(show: Boolean) {
        if (show) {
            refreshQueuePanels()
            binding.tvPausedSongName.text = currentSong?.title.orEmpty()
            binding.pauseQueueOverlay.visibility = View.VISIBLE
            binding.btnPauseResume.requestFocus()
        } else {
            binding.pauseQueueOverlay.visibility = View.GONE
        }
    }

    private fun showBackSearchSidebar(show: Boolean) {
        if (show) {
            refreshQueuePanels()
            binding.pauseQueueOverlay.visibility = View.GONE
            binding.backSidebarOverlay.visibility = View.VISIBLE
            binding.etPlayerSearch.requestFocus()
        } else {
            binding.backSidebarOverlay.visibility = View.GONE
        }
    }

    private fun togglePlayPause() {
        if (isYouTubeMode) {
            val js = if (isCurrentlyPlaying) {
                "var v=document.querySelector('video');if(v)v.pause();"
            } else {
                "var v=document.querySelector('video');if(v)v.play();"
            }
            youtubeWebView.evaluateJavascript(js, null)
        } else {
            val p = exoPlayer ?: return
            if (p.isPlaying) p.pause() else p.play()
        }
    }

    private fun replayCurrent() {
        if (isYouTubeMode) {
            youtubeWebView.evaluateJavascript(
                "var v=document.querySelector('video');if(v){v.currentTime=0;v.play();}",
                null
            )
        } else {
            exoPlayer?.seekTo(0)
            exoPlayer?.play()
        }
    }

    private fun playNextInQueueOrStay() {
        val next = KaraokeRepository.popNextFromQueue()
        if (next != null) {
            playSongFullscreen(next)
        } else {
            Toast.makeText(this, "Tidak ada lagu di antrian", Toast.LENGTH_SHORT).show()
        }
    }

    private fun playNextInQueueOrStop() {
        val next = KaraokeRepository.popNextFromQueue()
        if (next != null) {
            playSongFullscreen(next)
        } else {
            stopPlayback()
        }
    }

    private fun refreshQueuePanels() {
        val queue = KaraokeRepository.getQueue()
        binding.tvQueueCountBadge.text = "${queue.size} Lagu"
        queueAdapter.submitList(queue)
        pauseQueueAdapter.submitList(queue)
        sidebarQueueAdapter.submitList(queue)
        binding.tvSidebarQueueHeader.text = "☰ Antrian Lagu (${queue.size})"
        binding.emptyQueueState.visibility = if (queue.isEmpty()) View.VISIBLE else View.GONE
        binding.rvQueue.visibility = if (queue.isEmpty()) View.GONE else View.VISIBLE
        binding.tvPauseQueueEmpty.visibility = if (queue.isEmpty()) View.VISIBLE else View.GONE
        updateMiniPlayerBar()
    }

    private fun updateHeroAndMiniBar() {
        val song = currentSong
        if (song != null) {
            binding.tvHeroTitle.text = if (isCurrentlyPlaying) "♪ Sedang Memutar" else "⏸ Dijeda"
            binding.tvHeroSub.text = "${song.title} — ${song.artist}\nKlik video di kanan untuk kembali ke layar penuh."
        } else {
            binding.tvHeroTitle.text = "Selamat Datang di Ex-Vocal Karaoke"
            binding.tvHeroSub.text = "Silahkan ketik Nama Penyanyi atau Judul Lagu Favorit Anda"
        }
        updateMiniPlayerBar()
    }

    private fun updateMiniPlayerBar() {
        val song = currentSong
        if (song != null) {
            binding.tvMiniStatus.text = if (isCurrentlyPlaying) "Playing" else "Paused"
            binding.tvMiniTitle.text = song.title
            binding.tvMiniSub.text = song.artist
            binding.btnMiniPlay.text = if (isCurrentlyPlaying) "⏸" else "▶"
            binding.btnMiniStop.visibility = View.VISIBLE
        } else {
            binding.tvMiniStatus.text = "Standby"
            binding.tvMiniTitle.text = "Belum ada lagu dipilih"
            binding.tvMiniSub.text = "Cari lagu untuk mulai bernyanyi"
            binding.btnMiniPlay.text = "▶"
            binding.btnMiniStop.visibility = View.GONE
        }
    }

    override fun onRemotePlaySong(song: Song) {
        runOnUiThread { playSongFullscreen(song) }
    }

    override fun onRemoteControl(command: String) {
        runOnUiThread {
            when (command) {
                "play_pause" -> {
                    if (currentSong != null) togglePlayPause()
                    else KaraokeRepository.popNextFromQueue()?.let { playSongFullscreen(it) }
                }
                "next" -> playNextInQueueOrStay()
                "replay" -> replayCurrent()
                "toggle_queue" -> {
                    if (isFullscreenMode) {
                        showBackSearchSidebar(binding.backSidebarOverlay.visibility != View.VISIBLE)
                    }
                }
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (isFullscreenMode) {
            when (keyCode) {
                KeyEvent.KEYCODE_BACK -> {
                    if (binding.backSidebarOverlay.visibility == View.VISIBLE) {
                        showBackSearchSidebar(false)
                        return true
                    }
                    if (binding.pauseQueueOverlay.visibility == View.VISIBLE) {
                        togglePlayPause()
                        return true
                    }
                    showBackSearchSidebar(true)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    if (binding.backSidebarOverlay.visibility != View.VISIBLE &&
                        binding.pauseQueueOverlay.visibility != View.VISIBLE
                    ) {
                        togglePlayPause()
                        return true
                    }
                }
            }
        }
        when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                if (currentSong != null) togglePlayPause()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_NEXT -> {
                playNextInQueueOrStay()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun showQrRemoteDialog() {
        val dialogView = layoutInflater.inflate(R.layout.dialog_qr_remote, null)
        val ivQr = dialogView.findViewById<ImageView>(R.id.ivQrCode)
        val tvUrl = dialogView.findViewById<TextView>(R.id.tvQrUrl)

        val remoteUrl = QrRemoteServer.getRemoteUrl()
        tvUrl.text = remoteUrl
        ivQr.setImageBitmap(QrCodeGenerator.generate(remoteUrl, 400))

        val dialog = AlertDialog.Builder(this, R.style.Theme_ExVocal_Dialog)
            .setTitle("QR Remote Control")
            .setView(dialogView)
            .setPositiveButton("Tutup", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(Color.WHITE)
        }
        dialog.show()
    }

    private fun showDonateDialog() {
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val view = layoutInflater.inflate(R.layout.dialog_donate, null)
        view.findViewById<Button>(R.id.btnDonateClose).setOnClickListener {
            dialog.dismiss()
        }
        dialog.setContentView(view)
        dialog.show()
    }

    private fun requestStorageAndScan() {
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO)
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        val granted = perms.any {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
        if (granted) scanLocalFiles() else storagePermissionLauncher.launch(perms)
    }

    private fun scanLocalFiles() {
        binding.tvListTitle.text = "Lagu Lokal & USB STB"
        binding.pbSearchLoading.visibility = View.VISIBLE
        lifecycleScope.launch {
            val local = KaraokeRepository.scanLocalAndUsbSongs()
            binding.pbSearchLoading.visibility = View.GONE
            songAdapter.submitList(local, queueMode = false)
            if (local.isEmpty()) {
                binding.tvEmptyList.visibility = View.VISIBLE
                binding.tvEmptyList.text = "Belum ada file video/audio di Storage atau USB."
            } else {
                binding.tvEmptyList.visibility = View.GONE
            }
        }
    }

    private fun checkForUpdates(manual: Boolean) {
        lifecycleScope.launch {
            when (val result = GitHubUpdater.checkForUpdate()) {
                is UpdateCheckResult.UpdateAvailable -> showUpdateDialog(result.release)
                is UpdateCheckResult.UpToDate -> {
                    if (manual) {
                        val d = AlertDialog.Builder(this@MainActivity, R.style.Theme_ExVocal_Dialog)
                            .setTitle("Ex-Vocal Sudah Terbaru")
                            .setMessage("Anda menggunakan versi terbaru (v${result.currentVersion}).")
                            .setPositiveButton("OK", null)
                            .create()
                        d.setOnShowListener {
                            d.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(Color.WHITE)
                        }
                        d.show()
                    }
                }
                is UpdateCheckResult.Error -> {
                    if (manual) {
                        Toast.makeText(this@MainActivity, "Gagal cek update: ${result.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun showUpdateDialog(release: ReleaseInfo) {
        val dialogView = layoutInflater.inflate(R.layout.dialog_update, null)
        val tvMsg = dialogView.findViewById<TextView>(R.id.tvUpdateMessage)
        val pb = dialogView.findViewById<ProgressBar>(R.id.pbUpdateDownload)
        val tvProg = dialogView.findViewById<TextView>(R.id.tvDownloadProgress)

        val sizeMb = if (release.apkSizeBytes > 0) {
            String.format("%.1f MB", release.apkSizeBytes / (1024f * 1024f))
        } else {
            "ukuran tidak diketahui"
        }

        tvMsg.text = "Versi baru ${release.tagName} (${release.releaseName}) tersedia ($sizeMb).\n\nCatatan rilis:\n${release.changelog}"

        val dialog = AlertDialog.Builder(this, R.style.Theme_ExVocal_Dialog)
            .setTitle("Update Ex-Vocal Tersedia")
            .setView(dialogView)
            .setPositiveButton("Update Sekarang", null)
            .setNegativeButton("Nanti", null)
            .create()

        dialog.setOnShowListener {
            val btnUpdate = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            val btnCancel = dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
            btnUpdate.setTextColor(Color.WHITE)
            btnCancel.setTextColor(0xFFCBD5E1.toInt())
            btnUpdate.requestFocus()

            btnUpdate.setOnClickListener {
                if (!GitHubUpdater.canInstallPackages(this)) {
                    Toast.makeText(this, "Aktifkan izin 'Install unknown apps' untuk Ex-Vocal.", Toast.LENGTH_LONG).show()
                    startActivity(GitHubUpdater.createUnknownSourcesSettingsIntent(this))
                    return@setOnClickListener
                }
                btnUpdate.isEnabled = false
                btnCancel.isEnabled = false
                pb.visibility = View.VISIBLE
                tvProg.visibility = View.VISIBLE
                tvProg.text = "Mengunduh pembaruan..."

                lifecycleScope.launch {
                    try {
                        val apkFile = GitHubUpdater.downloadApk(
                            this@MainActivity,
                            release.apkDownloadUrl
                        ) { percent, downMb, totMb ->
                            pb.progress = percent
                            tvProg.text = String.format("Mengunduh: %d%% (%.1f / %.1f MB)", percent, downMb, totMb)
                        }
                        dialog.dismiss()
                        GitHubUpdater.installApk(this@MainActivity, apkFile)
                    } catch (e: Exception) {
                        btnUpdate.isEnabled = true
                        btnCancel.isEnabled = true
                        tvProg.text = "Gagal mengunduh: ${e.localizedMessage}"
                    }
                }
            }
        }
        dialog.show()
    }

    inner class YouTubeJsBridge {
        @JavascriptInterface
        fun onPlayerReady() {
            runOnUiThread {
                binding.playerLoading.visibility = View.GONE
            }
        }

        @JavascriptInterface
        fun onStateChanged(state: Int) {
            when (state) {
                1 -> {
                    runOnUiThread { binding.playerLoading.visibility = View.GONE }
                    onPlaybackStateUpdated(true)
                }
                2 -> onPlaybackStateUpdated(false)
                0 -> runOnUiThread { playNextInQueueOrStop() }
            }
        }

        @JavascriptInterface
        fun tapElementAt(cssX: Float, cssY: Float) {
            runOnUiThread {
                if (youtubeWebView.visibility != View.VISIBLE) return@runOnUiThread
                val density = resources.displayMetrics.density
                val px = (cssX * density).coerceIn(1f, (youtubeWebView.width - 1).coerceAtLeast(1).toFloat())
                val py = (cssY * density).coerceIn(1f, (youtubeWebView.height - 1).coerceAtLeast(1).toFloat())
                val downTime = SystemClock.uptimeMillis()
                val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, px, py, 0)
                val up = MotionEvent.obtain(downTime, downTime + 40, MotionEvent.ACTION_UP, px, py, 0)
                youtubeWebView.dispatchTouchEvent(down)
                youtubeWebView.dispatchTouchEvent(up)
                down.recycle()
                up.recycle()
            }
        }
    }

    private fun buildCleanWatchJs(): String = """
        (function() {
          function ensureStyle() {
            if (document.getElementById('exvocal-style')) return;
            var target = document.head || document.documentElement;
            if (!target) return;
            var style = document.createElement('style');
            style.id = 'exvocal-style';
            style.innerHTML = `
              html, body, ytm-app { background: #000 !important; overflow: hidden !important; margin: 0 !important; padding: 0 !important; }
              ytm-mobile-topbar-renderer, header, .mobile-topbar-header, ytm-header-bar-renderer,
              #header-bar, ytm-mealbar-promo-renderer, ytm-upsell-dialog-renderer,
              .open-app-button, ytm-pivot-bar-renderer, .ytm-autonav-bar,
              #below, ytm-watch-next-secondary-results-renderer,
              ytm-single-column-watch-next-results-renderer > *:not(.player-container):not(#player-container-id),
              .ytp-chrome-top, .ytp-watermark, .ytp-youtube-button,
              .player-controls-top, .ytm-bottom-sheet-renderer,
              [class*="promo"], [class*="upsell"], [class*="open-app"], [class*="topbar"] {
                display: none !important;
                visibility: hidden !important;
                height: 0 !important;
                max-height: 0 !important;
                opacity: 0 !important;
                pointer-events: none !important;
              }
              .player-container, #player-container-id, #player, #movie_player, .html5-video-player {
                position: fixed !important;
                top: 0 !important;
                left: 0 !important;
                width: 100vw !important;
                height: 100vh !important;
                max-width: 100vw !important;
                max-height: 100vh !important;
                z-index: 2147483647 !important;
                background: #000 !important;
              }
              video, .html5-main-video {
                position: fixed !important;
                top: 0 !important;
                left: 0 !important;
                width: 100vw !important;
                height: 100vh !important;
                object-fit: contain !important;
                background: #000 !important;
              }
            `;
            target.appendChild(style);
          }

          function removeClutter() {
            var selectors = 'ytm-mobile-topbar-renderer, header, .mobile-topbar-header, ytm-header-bar-renderer, #header-bar, ytm-mealbar-promo-renderer, .open-app-button, ytm-pivot-bar-renderer';
            document.querySelectorAll(selectors).forEach(function(el) { el.remove(); });
          }

          function hookVideo() {
            ensureStyle();
            removeClutter();
            var v = document.querySelector('video');
            if (v) {
              var adShowing = document.querySelector('#movie_player.ad-showing, .ad-interrupting');
              if (adShowing) {
                v.muted = true;
                if (isFinite(v.duration) && v.duration > 0) {
                  v.currentTime = v.duration;
                } else {
                  v.playbackRate = 16.0;
                }
              } else {
                if (v.playbackRate !== 1.0) v.playbackRate = 1.0;
                if (v.muted) v.muted = false;
                if (v.volume < 1.0) v.volume = 1.0;
                if (v.paused && !v.__exVocalUserPaused) {
                  v.play().catch(function(){});
                }
              }
              if (!v.__exVocalHooked) {
                v.__exVocalHooked = true;
                v.play().catch(function(){});
                if (!v.paused) {
                  v.__exVocalUserPaused = false;
                  AndroidBridge.onStateChanged(1);
                }
                v.addEventListener('play', function() { v.__exVocalUserPaused = false; AndroidBridge.onStateChanged(1); });
                v.addEventListener('pause', function() { v.__exVocalUserPaused = true; AndroidBridge.onStateChanged(2); });
                v.addEventListener('ended', function() { AndroidBridge.onStateChanged(0); });
                AndroidBridge.onPlayerReady();
              }
            }
            var unmutes = document.querySelectorAll('.ytp-unmute, .ytm-unmute-button, ytm-unmute-button, [aria-label*="Unmute" i], [aria-label*="unmute" i], [aria-label*="suara" i], [aria-label*="Aktifkan" i], [class*="unmute"]');
            unmutes.forEach(function(btn) {
              var r = btn.getBoundingClientRect();
              if (r.width > 0 && r.height > 0 && (!btn.__exTapCount || btn.__exTapCount < 3)) {
                btn.__exTapCount = (btn.__exTapCount || 0) + 1;
                AndroidBridge.tapElementAt(r.left + r.width / 2, r.top + r.height / 2);
              }
              try { btn.click(); } catch(e) {}
            });
            var playBtn = document.querySelector('.ytp-large-play-button, .player-control-play-pause-icon');
            if (playBtn && v && v.paused && !v.__exVocalUserPaused) playBtn.click();
            var skip = document.querySelector('.ytp-ad-skip-button, .ytp-skip-ad-button, .ytp-ad-skip-button-modern');
            if (skip) skip.click();
          }

          if (!window.__exVocalLoop) {
            window.__exVocalLoop = setInterval(hookVideo, 500);
          }
          hookVideo();
        })();
    """.trimIndent()
}
