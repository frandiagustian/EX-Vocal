package com.exvocal.karaoke.ui

import android.Manifest
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.exvocal.karaoke.BuildConfig
import com.exvocal.karaoke.data.KaraokeRepository
import com.exvocal.karaoke.databinding.ActivityMainBinding
import com.exvocal.karaoke.model.Song
import com.exvocal.karaoke.remote.QrCodeGenerator
import com.exvocal.karaoke.remote.QrRemoteServer
import com.exvocal.karaoke.updater.GitHubUpdater
import com.exvocal.karaoke.updater.ReleaseInfo
import com.exvocal.karaoke.updater.UpdateCheckResult
import com.exvocal.karaoke.youtube.YouTubeKaraokeSearch
import kotlinx.coroutines.launch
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
    private lateinit var categoryAdapter: CategoryAdapter

    private var currentTab = Tab.HOME
    private var isOpeningPlayer = false
    private val clockFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val clockHandler = Handler(Looper.getMainLooper())

    private val heartbeatRunnable = object : Runnable {
        override fun run() {
            KaraokeRepository.sendHeartbeat(this@MainActivity, "Beranda")
            clockHandler.postDelayed(this, 10000L)
        }
    }

    private val clockRunnable = object : Runnable {
        override fun run() {
            binding.tvClock.text = clockFormat.format(Date())
            clockHandler.postDelayed(this, 1000L)
        }
    }

    private val queueListener: () -> Unit = {
        runOnUiThread { refreshQueuePanel() }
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

        setupCategories()
        setupSongList()
        setupQueuePanel()
        setupNavigationAndActions()
        applyResponsiveLayout()

        KaraokeRepository.addQueueListener(queueListener)
        refreshQueuePanel()
        showTab(Tab.HOME)

        QrRemoteServer.start()
        QrRemoteServer.setListener(this)
        clockHandler.post(clockRunnable)

        binding.navHome.requestFocus()
        checkForUpdates(manual = false)
    }

    override fun onResume() {
        super.onResume()
        isOpeningPlayer = false
        QrRemoteServer.setListener(this)
        refreshQueuePanel()
        updateMiniPlayerBar()
        clockHandler.removeCallbacks(heartbeatRunnable)
        clockHandler.post(heartbeatRunnable)
    }

    override fun onStop() {
        super.onStop()
        clockHandler.removeCallbacks(heartbeatRunnable)
        if (!isOpeningPlayer && !isChangingConfigurations) {
            KaraokeRepository.sendOffline(this)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        clockHandler.removeCallbacksAndMessages(null)
        KaraokeRepository.removeQueueListener(queueListener)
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

    private fun setupSongList() {
        songAdapter = SongAdapter(
            onPlayClick = { song, _ -> openPlayer(song) },
            onSecondaryClick = { song, _ ->
                KaraokeRepository.addToQueue(song)
                Toast.makeText(this, "+ Antrian: ${song.title}", Toast.LENGTH_SHORT).show()
            }
        )
        binding.rvSongs.layoutManager = LinearLayoutManager(this)
        binding.rvSongs.adapter = songAdapter
    }

    private fun setupQueuePanel() {
        queueAdapter = QueueAdapter(
            onPlayClick = { song, idx ->
                KaraokeRepository.removeFromQueue(idx)
                openPlayer(song)
            },
            onRemoveClick = { idx ->
                KaraokeRepository.removeFromQueue(idx)
            }
        )
        binding.rvQueue.layoutManager = LinearLayoutManager(this)
        binding.rvQueue.adapter = queueAdapter
    }

    private fun setupNavigationAndActions() {
        binding.navHome.setOnClickListener { showTab(Tab.HOME) }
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
        binding.btnBackHome.setOnClickListener { showTab(Tab.HOME) }

        binding.btnQueueClear.setOnClickListener {
            KaraokeRepository.clearQueue()
            Toast.makeText(this, "Antrian dikosongkan", Toast.LENGTH_SHORT).show()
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

        binding.btnMiniPlay.setOnClickListener {
            val next = KaraokeRepository.currentPlayingSong ?: KaraokeRepository.popNextFromQueue()
            if (next != null) {
                openPlayer(next)
            } else {
                Toast.makeText(this, "Cari lagu untuk mulai bernyanyi", Toast.LENGTH_SHORT).show()
            }
        }
        binding.btnMiniNext.setOnClickListener {
            val next = KaraokeRepository.popNextFromQueue()
            if (next != null) openPlayer(next)
            else Toast.makeText(this, "Antrian kosong", Toast.LENGTH_SHORT).show()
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
        binding.navTopIndo.isSelected = tab == Tab.TOP_INDO
        binding.navTopDunia.isSelected = tab == Tab.TOP_DUNIA
        binding.navLocal.isSelected = tab == Tab.LOCAL

        if (tab == Tab.HOME) {
            binding.homeContainer.visibility = View.VISIBLE
            binding.listContainer.visibility = View.GONE
        } else {
            binding.homeContainer.visibility = View.GONE
            binding.listContainer.visibility = View.VISIBLE
        }
    }

    private fun refreshQueuePanel() {
        val queue = KaraokeRepository.getQueue()
        binding.tvQueueCountBadge.text = "${queue.size} Lagu"
        queueAdapter.submitList(queue)
        binding.emptyQueueState.visibility = if (queue.isEmpty()) View.VISIBLE else View.GONE
        binding.rvQueue.visibility = if (queue.isEmpty()) View.GONE else View.VISIBLE
        updateMiniPlayerBar()
    }

    private fun updateMiniPlayerBar() {
        val current = KaraokeRepository.currentPlayingSong
        if (current != null) {
            binding.tvMiniStatus.text = "Terakhir"
            binding.tvMiniTitle.text = current.title
            binding.tvMiniSub.text = current.artist
        } else {
            binding.tvMiniStatus.text = "Standby"
            binding.tvMiniTitle.text = "Belum ada lagu dipilih"
            binding.tvMiniSub.text = "Cari lagu untuk mulai bernyanyi"
        }
    }

    private fun openPlayer(song: Song) {
        isOpeningPlayer = true
        KaraokeRepository.currentPlayingSong = song
        val intent = Intent(this, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_SONG, song)
        }
        startActivity(intent)
    }

    override fun onRemotePlaySong(song: Song) {
        runOnUiThread { openPlayer(song) }
    }

    override fun onRemoteControl(command: String) {
        runOnUiThread {
            when (command) {
                "next", "play_pause" -> {
                    val next = KaraokeRepository.popNextFromQueue() ?: KaraokeRepository.currentPlayingSong
                    if (next != null) {
                        openPlayer(next)
                    } else {
                        Toast.makeText(this, "Antrian kosong", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun showQrRemoteDialog() {
        val dialogView = layoutInflater.inflate(com.exvocal.karaoke.R.layout.dialog_qr_remote, null)
        val ivQr = dialogView.findViewById<ImageView>(com.exvocal.karaoke.R.id.ivQrCode)
        val tvUrl = dialogView.findViewById<TextView>(com.exvocal.karaoke.R.id.tvQrUrl)

        val remoteUrl = QrRemoteServer.getRemoteUrl()
        tvUrl.text = remoteUrl
        ivQr.setImageBitmap(QrCodeGenerator.generate(remoteUrl, 440))

        AlertDialog.Builder(this, com.exvocal.karaoke.R.style.Theme_ExVocal_Dialog)
            .setTitle("QR Remote Control")
            .setView(dialogView)
            .setPositiveButton("Tutup", null)
            .show()
    }

    private fun showDonateDialog() {
        val dialogView = layoutInflater.inflate(com.exvocal.karaoke.R.layout.dialog_donate, null)
        AlertDialog.Builder(this, com.exvocal.karaoke.R.style.Theme_ExVocal_Dialog)
            .setView(dialogView)
            .setPositiveButton("Tutup", null)
            .show()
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
                        AlertDialog.Builder(this@MainActivity, com.exvocal.karaoke.R.style.Theme_ExVocal_Dialog)
                            .setTitle("Ex-Vocal Sudah Terbaru")
                            .setMessage("Anda menggunakan versi terbaru (v${result.currentVersion}).")
                            .setPositiveButton("OK", null)
                            .show()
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
        val dialogView = layoutInflater.inflate(com.exvocal.karaoke.R.layout.dialog_update, null)
        val tvMsg = dialogView.findViewById<TextView>(com.exvocal.karaoke.R.id.tvUpdateMessage)
        val pb = dialogView.findViewById<ProgressBar>(com.exvocal.karaoke.R.id.pbUpdateDownload)
        val tvProg = dialogView.findViewById<TextView>(com.exvocal.karaoke.R.id.tvDownloadProgress)

        val sizeMb = if (release.apkSizeBytes > 0) {
            String.format("%.1f MB", release.apkSizeBytes / (1024f * 1024f))
        } else {
            "ukuran tidak diketahui"
        }

        tvMsg.text = "Versi baru ${release.tagName} (${release.releaseName}) tersedia ($sizeMb).\n\nCatatan rilis:\n${release.changelog}"

        val dialog = AlertDialog.Builder(this, com.exvocal.karaoke.R.style.Theme_ExVocal_Dialog)
            .setTitle("Update Ex-Vocal Tersedia")
            .setView(dialogView)
            .setPositiveButton("Update Sekarang", null)
            .setNegativeButton("Nanti", null)
            .create()

        dialog.setOnShowListener {
            val btnUpdate = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            val btnCancel = dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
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
}
