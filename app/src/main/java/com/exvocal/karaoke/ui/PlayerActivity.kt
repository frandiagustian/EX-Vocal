package com.exvocal.karaoke.ui

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.recyclerview.widget.LinearLayoutManager
import com.exvocal.karaoke.data.KaraokeRepository
import com.exvocal.karaoke.databinding.ActivityPlayerBinding
import com.exvocal.karaoke.lyrics.LrcParser
import com.exvocal.karaoke.lyrics.LyricLine
import com.exvocal.karaoke.model.Song
import com.exvocal.karaoke.model.SongSource
import com.exvocal.karaoke.remote.QrRemoteServer
import com.exvocal.karaoke.youtube.YouTubeKaraokeSearch
import com.exvocal.karaoke.youtube.YouTubeStreamResolver
import kotlinx.coroutines.launch
import java.io.File

class PlayerActivity : AppCompatActivity(), QrRemoteServer.RemoteCommandListener {

    companion object {
        const val EXTRA_SONG = "extra_song"
    }

    private lateinit var binding: ActivityPlayerBinding
    private var exoPlayer: ExoPlayer? = null
    private var currentSong: Song? = null
    private var isYouTubeMode = false
    private var isYouTubePlaying = false

    private var lyrics: List<LyricLine> = emptyList()
    private lateinit var pauseQueueAdapter: QueueAdapter
    private lateinit var sidebarQueueAdapter: QueueAdapter
    private lateinit var searchResultAdapter: SongAdapter

    private val handler = Handler(Looper.getMainLooper())

    private val heartbeatRunnable = object : Runnable {
        override fun run() {
            KaraokeRepository.sendHeartbeat(this@PlayerActivity, currentSong?.title ?: "Memutar Lagu")
            handler.postDelayed(this, 10000L)
        }
    }

    private val queueListener: () -> Unit = {
        runOnUiThread { refreshQueueAdapters() }
    }

    private val lyricsRunnable = object : Runnable {
        override fun run() {
            val p = exoPlayer
            if (p != null && !isYouTubeMode && lyrics.isNotEmpty()) {
                val pos = p.currentPosition.coerceAtLeast(0L)
                val idx = LrcParser.findActiveIndex(lyrics, pos)
                if (idx >= 0) {
                    binding.tvLyricPrev.text = if (idx > 0) lyrics[idx - 1].text else ""
                    binding.tvLyricCurrent.text = lyrics[idx].text
                    binding.tvLyricNext.text = if (idx + 1 < lyrics.size) lyrics[idx + 1].text else ""
                }
            }
            handler.postDelayed(this, 250L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        @Suppress("DEPRECATION")
        val initialSong = intent.getSerializableExtra(EXTRA_SONG) as? Song
        if (initialSong == null) {
            finish()
            return
        }

        setupAdapters()
        setupOverlayButtons()
        setupWebView()
        initExoPlayer()

        KaraokeRepository.addQueueListener(queueListener)
        QrRemoteServer.setListener(this)
        refreshQueueAdapters()

        playSong(initialSong)
    }

    override fun onResume() {
        super.onResume()
        handler.removeCallbacks(heartbeatRunnable)
        handler.post(heartbeatRunnable)
    }

    override fun onStop() {
        super.onStop()
        handler.removeCallbacks(heartbeatRunnable)
        if (!isChangingConfigurations) {
            KaraokeRepository.sendOffline(this)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        KaraokeRepository.removeQueueListener(queueListener)
        exoPlayer?.release()
        exoPlayer = null
        binding.youtubeWebView.destroy()
    }

    private fun setupAdapters() {
        pauseQueueAdapter = QueueAdapter(
            onPlayClick = { song, idx ->
                KaraokeRepository.removeFromQueue(idx)
                playSong(song)
            },
            onRemoveClick = { idx -> KaraokeRepository.removeFromQueue(idx) }
        )
        binding.rvPauseQueue.layoutManager = LinearLayoutManager(this)
        binding.rvPauseQueue.adapter = pauseQueueAdapter

        sidebarQueueAdapter = QueueAdapter(
            onPlayClick = { song, idx ->
                KaraokeRepository.removeFromQueue(idx)
                playSong(song)
            },
            onRemoveClick = { idx -> KaraokeRepository.removeFromQueue(idx) }
        )
        binding.rvSidebarQueue.layoutManager = LinearLayoutManager(this)
        binding.rvSidebarQueue.adapter = sidebarQueueAdapter

        searchResultAdapter = SongAdapter(
            onPlayClick = { song, _ -> playSong(song) },
            onSecondaryClick = { song, _ ->
                KaraokeRepository.addToQueue(song)
                Toast.makeText(this, "+ Antrian: ${song.title}", Toast.LENGTH_SHORT).show()
            }
        )
        binding.rvPlayerSearchResults.layoutManager = LinearLayoutManager(this)
        binding.rvPlayerSearchResults.adapter = searchResultAdapter
    }

    private fun setupOverlayButtons() {
        binding.btnPauseResume.setOnClickListener { togglePlayPause() }
        binding.btnPauseNext.setOnClickListener { playNextInQueueOrStay() }
        binding.btnPauseSearch.setOnClickListener { showBackSearchSidebar(true) }
        binding.btnPauseExit.setOnClickListener { finish() }

        binding.btnOverlayClose.setOnClickListener { showBackSearchSidebar(false) }
        binding.btnOverlayExitHome.setOnClickListener { finish() }
        binding.btnOverlayPlayPause.setOnClickListener { togglePlayPause() }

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

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        binding.youtubeWebView.apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            webChromeClient = WebChromeClient()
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
                        for (delay in listOf(800L, 1600L, 2600L, 4000L)) {
                            handler.postDelayed({
                                if (isYouTubeMode && binding.youtubeWebView.visibility == View.VISIBLE) {
                                    binding.youtubeWebView.evaluateJavascript(buildCleanWatchJs(), null)
                                }
                            }, delay)
                        }
                    }
                }
            }
            addJavascriptInterface(YouTubeJsBridge(), "AndroidBridge")
        }
    }

    private fun initExoPlayer() {
        exoPlayer = ExoPlayer.Builder(this).build().also { exo ->
            binding.playerView.player = exo
            exo.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    binding.playerLoading.visibility =
                        if (playbackState == Player.STATE_BUFFERING) View.VISIBLE else View.GONE
                    if (playbackState == Player.STATE_ENDED) {
                        playNextInQueueOrFinish()
                    }
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    if (!isYouTubeMode) {
                        onPlaybackStateUpdated(isPlaying)
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    Toast.makeText(this@PlayerActivity, "Error: ${error.localizedMessage}", Toast.LENGTH_SHORT).show()
                }
            })
        }
        handler.post(lyricsRunnable)
    }

    private fun playSong(song: Song) {
        currentSong = song
        KaraokeRepository.currentPlayingSong = song
        KaraokeRepository.sendHeartbeat(this, song.title)

        // Hide all overlays immediately -> Fullscreen!
        binding.pauseQueueOverlay.visibility = View.GONE
        binding.backSidebarOverlay.visibility = View.GONE

        if (song.source == SongSource.YOUTUBE && !song.youtubeVideoId.isNullOrBlank()) {
            binding.playerLoading.visibility = View.VISIBLE
            exoPlayer?.pause()

            lifecycleScope.launch {
                val resolved = YouTubeStreamResolver.resolvePlayableUrl(song.youtubeVideoId)
                if (resolved != null) {
                    // Play directly in native ExoPlayer (100% fullscreen, no Error 152-4!)
                    isYouTubeMode = false
                    binding.youtubeWebView.loadUrl("about:blank")
                    binding.youtubeWebView.visibility = View.GONE
                    binding.playerView.visibility = View.VISIBLE
                    binding.lyricsContainer.visibility = View.GONE

                    val dataSourceFactory = DefaultHttpDataSource.Factory()
                        .setUserAgent(resolved.userAgent)
                        .setAllowCrossProtocolRedirects(true)
                    val mediaSource = DefaultMediaSourceFactory(dataSourceFactory)
                        .createMediaSource(MediaItem.fromUri(resolved.videoUrl))

                    exoPlayer?.apply {
                        setMediaSource(mediaSource)
                        prepare()
                        playWhenReady = true
                    }
                } else {
                    // Fallback to YouTube mobile watch page in WebView (not /embed/)
                    isYouTubeMode = true
                    binding.playerView.visibility = View.GONE
                    binding.lyricsContainer.visibility = View.GONE
                    binding.youtubeWebView.visibility = View.VISIBLE
                    binding.youtubeWebView.loadUrl("https://m.youtube.com/watch?v=${song.youtubeVideoId}")
                    binding.playerLoading.visibility = View.GONE
                }
            }
        } else {
            isYouTubeMode = false
            binding.youtubeWebView.loadUrl("about:blank")
            binding.youtubeWebView.visibility = View.GONE
            binding.playerView.visibility = View.VISIBLE
            loadLyrics(song)

            exoPlayer?.apply {
                setMediaItem(MediaItem.fromUri(song.mediaUri))
                prepare()
                playWhenReady = true
            }
        }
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
            if (isPlaying) {
                // Play -> Fullscreen!
                binding.pauseQueueOverlay.visibility = View.GONE
            } else {
                // Pause -> Show Antrian Lagu!
                if (binding.backSidebarOverlay.visibility != View.VISIBLE) {
                    showPauseQueueOverlay(true)
                }
            }
        }
    }

    private fun showPauseQueueOverlay(show: Boolean) {
        if (show) {
            refreshQueueAdapters()
            binding.tvPausedSongName.text = currentSong?.title.orEmpty()
            binding.pauseQueueOverlay.visibility = View.VISIBLE
            binding.btnPauseResume.requestFocus()
        } else {
            binding.pauseQueueOverlay.visibility = View.GONE
        }
    }

    private fun showBackSearchSidebar(show: Boolean) {
        if (show) {
            refreshQueueAdapters()
            binding.pauseQueueOverlay.visibility = View.GONE
            binding.backSidebarOverlay.visibility = View.VISIBLE
            binding.etPlayerSearch.requestFocus()
        } else {
            binding.backSidebarOverlay.visibility = View.GONE
        }
    }

    private fun togglePlayPause() {
        if (isYouTubeMode) {
            val js = if (isYouTubePlaying) {
                "var v=document.querySelector('video');if(v)v.pause();"
            } else {
                "var v=document.querySelector('video');if(v)v.play();"
            }
            binding.youtubeWebView.evaluateJavascript(js, null)
        } else {
            val p = exoPlayer ?: return
            if (p.isPlaying) p.pause() else p.play()
        }
    }

    private fun replayCurrent() {
        if (isYouTubeMode) {
            binding.youtubeWebView.evaluateJavascript(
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
            playSong(next)
        } else {
            Toast.makeText(this, "Tidak ada lagu di antrian", Toast.LENGTH_SHORT).show()
        }
    }

    private fun playNextInQueueOrFinish() {
        val next = KaraokeRepository.popNextFromQueue()
        if (next != null) {
            playSong(next)
        } else {
            finish()
        }
    }

    private fun performOverlaySearch() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(binding.etPlayerSearch.windowToken, 0)
        binding.etPlayerSearch.clearFocus()

        val raw = binding.etPlayerSearch.text?.toString()?.trim().orEmpty()
        if (raw.isEmpty()) return
        binding.pbPlayerSearch.visibility = View.VISIBLE
        lifecycleScope.launch {
            try {
                val results = YouTubeKaraokeSearch.search(raw, 15)
                binding.pbPlayerSearch.visibility = View.GONE
                searchResultAdapter.submitList(results, queueMode = false)
            } catch (e: Exception) {
                binding.pbPlayerSearch.visibility = View.GONE
                Toast.makeText(this@PlayerActivity, "Gagal mencari: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun refreshQueueAdapters() {
        val q = KaraokeRepository.getQueue()
        pauseQueueAdapter.submitList(q)
        sidebarQueueAdapter.submitList(q)
        binding.tvSidebarQueueHeader.text = "☰ Antrian Lagu (${q.size})"
        binding.tvPauseQueueEmpty.visibility = if (q.isEmpty()) View.VISIBLE else View.GONE
    }

    override fun onRemotePlaySong(song: Song) {
        runOnUiThread { playSong(song) }
    }

    override fun onRemoteControl(command: String) {
        runOnUiThread {
            when (command) {
                "play_pause" -> togglePlayPause()
                "next" -> playNextInQueueOrStay()
                "replay" -> replayCurrent()
                "toggle_queue" -> {
                    val isOpen = binding.backSidebarOverlay.visibility == View.VISIBLE
                    showBackSearchSidebar(!isOpen)
                }
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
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
                // Back 1x during playback opens Search + Queue Sidebar!
                showBackSearchSidebar(true)
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                togglePlayPause()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_NEXT -> {
                playNextInQueueOrStay()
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
        return super.onKeyDown(keyCode, event)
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
            // 1 = PLAYING, 2 = PAUSED, 0 = ENDED
            when (state) {
                1 -> {
                    isYouTubePlaying = true
                    runOnUiThread { binding.playerLoading.visibility = View.GONE }
                    onPlaybackStateUpdated(true)
                }
                2 -> {
                    isYouTubePlaying = false
                    onPlaybackStateUpdated(false)
                }
                0 -> {
                    isYouTubePlaying = false
                    runOnUiThread { playNextInQueueOrFinish() }
                }
            }
        }

        @JavascriptInterface
        fun tapElementAt(cssX: Float, cssY: Float) {
            runOnUiThread {
                val wv = binding.youtubeWebView
                if (wv.visibility != View.VISIBLE) return@runOnUiThread
                val density = resources.displayMetrics.density
                val px = (cssX * density).coerceIn(1f, (wv.width - 1).coerceAtLeast(1).toFloat())
                val py = (cssY * density).coerceIn(1f, (wv.height - 1).coerceAtLeast(1).toFloat())
                val downTime = SystemClock.uptimeMillis()
                val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, px, py, 0)
                val up = MotionEvent.obtain(downTime, downTime + 40, MotionEvent.ACTION_UP, px, py, 0)
                wv.dispatchTouchEvent(down)
                wv.dispatchTouchEvent(up)
                down.recycle()
                up.recycle()
            }
        }

        @JavascriptInterface
        fun onPlayerError(code: Int) {
            runOnUiThread {
                binding.playerLoading.visibility = View.GONE
                Toast.makeText(
                    this@PlayerActivity,
                    "Video YouTube tidak dapat diputar (kode $code). Coba video lain.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun performTrustedTapOnWebView() {
        val wv = binding.youtubeWebView
        if (wv.visibility != View.VISIBLE) return
        val downTime = SystemClock.uptimeMillis()
        val x = 150f
        val y = 140f
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(downTime, downTime + 50, MotionEvent.ACTION_UP, x, y, 0)
        wv.dispatchTouchEvent(down)
        wv.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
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
              .ytp-chrome-top, .ytp-chrome-bottom, .ytp-gradient-top, .ytp-gradient-bottom,
              .ytp-watermark, .ytp-youtube-button, .ytp-title, .ytp-title-channel,
              .branding-img, .branding-img-container, .iv-branding,
              .ytm-unmute-button, .ytp-unmute, ytm-unmute-button,
              .player-controls-top, .player-controls-middle, .player-controls-bottom,
              ytm-player-overlay-renderer, .ytm-bottom-sheet-renderer,
              [class*="promo"], [class*="upsell"], [class*="open-app"], [class*="topbar"],
              [class*="watermark"], [class*="branding"] {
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
                v.addEventListener('play', function() { v.__exVocalUserPaused = false; AndroidBridge.onStateChanged(1); });
                v.addEventListener('pause', function() { v.__exVocalUserPaused = true; AndroidBridge.onStateChanged(2); });
                v.addEventListener('ended', function() { AndroidBridge.onStateChanged(0); });
                AndroidBridge.onPlayerReady();
              }
            }
            var unmutes = document.querySelectorAll('.ytp-unmute, .ytm-unmute-button, ytm-unmute-button, [aria-label*="Unmute" i], [aria-label*="unmute" i], [aria-label*="suara" i], [aria-label*="Aktifkan" i], [class*="unmute"]');
            unmutes.forEach(function(btn) {
              var r = btn.getBoundingClientRect();
              if (r.width > 0 && r.height > 0 && !btn.__exTapped) {
                btn.__exTapped = true;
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
            window.__exVocalLoop = setInterval(hookVideo, 400);
          }
          hookVideo();
        })();
    """.trimIndent()

    private fun buildYouTubeEmbedHtml(videoId: String): String = """
        <!DOCTYPE html>
        <html>
        <head>
        <meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1">
        <style>html,body,#player{margin:0;padding:0;width:100%;height:100%;background:#000;overflow:hidden}</style>
        </head>
        <body>
        <div id="player"></div>
        <script src="https://www.youtube.com/iframe_api"></script>
        <script>
        var player;
        function onYouTubeIframeAPIReady() {
          player = new YT.Player('player', {
            width: '100%',
            height: '100%',
            videoId: '$videoId',
            playerVars: {
              'autoplay': 1,
              'controls': 0,
              'rel': 0,
              'playsinline': 1,
              'fs': 1,
              'iv_load_policy': 3
            },
            events: {
              'onReady': function(e) { AndroidBridge.onPlayerReady(); e.target.playVideo(); },
              'onStateChange': function(e) { AndroidBridge.onStateChanged(e.data); },
              'onError': function(e) { AndroidBridge.onPlayerError(e.data); }
            }
          });
        }
        </script>
        </body>
        </html>
    """.trimIndent()
}
