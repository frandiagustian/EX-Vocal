package com.exvocal.karaoke.data

import android.content.Context
import android.os.Environment
import com.exvocal.karaoke.model.Song
import com.exvocal.karaoke.model.SongSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

object KaraokeRepository {

    private const val PREFS_NAME = "exvocal_prefs"
    private const val KEY_CUSTOM_SONGS = "custom_songs_json"

    private val queue = mutableListOf<Song>()
    private val queueListeners = mutableListOf<() -> Unit>()
    var currentPlayingSong: Song? = null

    data class Category(val name: String, val query: String, val startColor: Int, val endColor: Int)

    fun getCategories(): List<Category> = listOf(
        Category("Dangdut", "Karaoke Dangdut Rhoma Irama", 0xFFEA580C.toInt(), 0xFFDC2626.toInt()),
        Category("Koplo", "Karaoke Dangdut Koplo", 0xFFDB2777.toInt(), 0xFF9333EA.toInt()),
        Category("Nostalgia", "Karaoke Lagu Nostalgia Indonesia", 0xFF0D9488.toInt(), 0xFF0284C7.toInt()),
        Category("Duet", "Karaoke Duet Indonesia", 0xFF4F46E5.toInt(), 0xFF2563EB.toInt()),
        Category("Pop Indo", "Karaoke Pop Indonesia Hits", 0xFF7C3AED.toInt(), 0xFFEC4899.toInt()),
        Category("Jawa", "Karaoke Lagu Jawa Campursari", 0xFFD97706.toInt(), 0xFFB45309.toInt()),
        Category("Batak", "Karaoke Lagu Batak Populer", 0xFFBE123C.toInt(), 0xFF9F1239.toInt()),
        Category("Rock", "Karaoke Rock Indonesia", 0xFF334155.toInt(), 0xFF0F766E.toInt())
    )

    fun getQueue(): List<Song> = queue.toList()

    fun addToQueue(song: Song) {
        queue.add(song)
        notifyQueueChanged()
    }

    fun removeFromQueue(index: Int) {
        if (index in queue.indices) {
            queue.removeAt(index)
            notifyQueueChanged()
        }
    }

    fun popNextFromQueue(): Song? {
        if (queue.isEmpty()) return null
        val next = queue.removeAt(0)
        notifyQueueChanged()
        return next
    }

    fun clearQueue() {
        queue.clear()
        notifyQueueChanged()
    }

    fun addQueueListener(listener: () -> Unit) {
        if (!queueListeners.contains(listener)) {
            queueListeners.add(listener)
        }
    }

    fun removeQueueListener(listener: () -> Unit) {
        queueListeners.remove(listener)
    }

    private fun notifyQueueChanged() {
        queueListeners.forEach { it.invoke() }
    }

    fun getBuiltInSongs(): List<Song> = listOf(
        Song(
            id = "builtin_1",
            title = "Ex-Vocal Stage Demo (HD Video)",
            artist = "Ex-Vocal Test Stage",
            mediaUri = "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/ForBiggerBlazes.mp4",
            lrcContent = """
                [00:01.00]Selamat datang di Ex-Vocal STB Karaoke
                [00:04.50]Siapkan mikrofon Anda dan mulai bernyanyi
                [00:08.00]Gunakan tombol arah remote untuk kontrol pemutar
                [00:11.50]Tekan OK untuk Pause atau Play lagu
                [00:14.00]Selamat menikmati karaoke di layar TV Anda!
            """.trimIndent(),
            source = SongSource.BUILT_IN,
            badge = "DEMO HD"
        ),
        Song(
            id = "builtin_2",
            title = "Neon Night Karaoke (Audio + Lirik)",
            artist = "SoundHelix Instrumental",
            mediaUri = "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-1.mp3",
            lrcContent = """
                [00:02.00]Malam ini lampu panggung mulai menyala
                [00:07.00]Irama musik mengalun mengisi ruang keluarga
                [00:12.50]Pegang mic erat-erat, jangan ragu bersuara
                [00:18.00]Satu nada membawa kita ke suasana ceria
                [00:24.00]Tambahkan lagu favoritmu dari USB atau URL
                [00:30.00]Ex-Vocal siap menemani malam karaoke Anda
            """.trimIndent(),
            source = SongSource.BUILT_IN,
            badge = "MP3 + LRC"
        ),
        Song(
            id = "builtin_3",
            title = "Acoustic Sunset (Audio + Lirik)",
            artist = "SoundHelix Instrumental",
            mediaUri = "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-2.mp3",
            lrcContent = """
                [00:02.00]Senja perlahan turun di ufuk barat
                [00:08.00]Angin berhembus membawa rindu yang hangat
                [00:14.00]Nyanyikan lagu ini bersama sahabat dekat
                [00:20.00]Setiap lirik terasa indah dan penuh semangat
            """.trimIndent(),
            source = SongSource.BUILT_IN,
            badge = "MP3 + LRC"
        )
    )

    fun getCustomSongs(context: Context): List<Song> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val json = prefs.getString(KEY_CUSTOM_SONGS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(json)
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                Song(
                    id = obj.getString("id"),
                    title = obj.getString("title"),
                    artist = obj.optString("artist", "Custom URL"),
                    mediaUri = obj.getString("mediaUri"),
                    source = SongSource.CUSTOM_URL,
                    badge = "URL"
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveCustomSong(context: Context, title: String, artist: String, url: String): Song {
        val existing = getCustomSongs(context).toMutableList()
        val newSong = Song(
            id = "url_${UUID.randomUUID()}",
            title = title.ifBlank { "Lagu Karaoke" },
            artist = artist.ifBlank { "Custom Stream" },
            mediaUri = url.trim(),
            source = SongSource.CUSTOM_URL,
            badge = "URL"
        )
        existing.add(0, newSong)
        val arr = JSONArray()
        existing.forEach { song ->
            arr.put(JSONObject().apply {
                put("id", song.id)
                put("title", song.title)
                put("artist", song.artist)
                put("mediaUri", song.mediaUri)
            })
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CUSTOM_SONGS, arr.toString())
            .apply()
        return newSong
    }

    suspend fun scanLocalAndUsbSongs(): List<Song> = withContext(Dispatchers.IO) {
        val supportedExts = setOf("mp4", "mkv", "webm", "avi", "mp3", "m4a", "wav", "flac")
        val found = mutableListOf<Song>()
        val seenPaths = mutableSetOf<String>()

        val rootsToScan = mutableListOf<File>()
        @Suppress("DEPRECATION")
        val extStorage = Environment.getExternalStorageDirectory()
        if (extStorage != null && extStorage.exists()) {
            rootsToScan.add(File(extStorage, "Music"))
            rootsToScan.add(File(extStorage, "Movies"))
            rootsToScan.add(File(extStorage, "Download"))
            rootsToScan.add(File(extStorage, "Karaoke"))
        }

        // Scan mounted USB drives under /storage (excluding emulated & self)
        val storageRoot = File("/storage")
        if (storageRoot.exists() && storageRoot.isDirectory) {
            storageRoot.listFiles()?.forEach { dir ->
                if (dir.isDirectory && dir.name != "emulated" && dir.name != "self" && dir.canRead()) {
                    rootsToScan.add(dir)
                }
            }
        }

        fun scanDir(dir: File, depth: Int) {
            if (depth > 4 || !dir.exists() || !dir.isDirectory || !dir.canRead()) return
            val files = dir.listFiles() ?: return
            for (file in files) {
                if (file.isDirectory) {
                    if (!file.name.startsWith(".")) {
                        scanDir(file, depth + 1)
                    }
                } else {
                    val ext = file.extension.lowercase()
                    if (ext in supportedExts && seenPaths.add(file.absolutePath)) {
                        val baseName = file.nameWithoutExtension
                        val parts = baseName.split(" - ", limit = 2)
                        val artist = if (parts.size == 2) parts[0].trim() else "Lokal / USB"
                        val title = if (parts.size == 2) parts[1].trim() else baseName

                        val lrcFile = File(file.parentFile, "$baseName.lrc")
                        val lrcPath = if (lrcFile.exists() && lrcFile.canRead()) lrcFile.absolutePath else null

                        found.add(
                            Song(
                                id = "local_${file.absolutePath.hashCode()}",
                                title = title,
                                artist = artist,
                                mediaUri = file.toURI().toString(),
                                lrcPath = lrcPath,
                                source = SongSource.LOCAL,
                                badge = ext.uppercase()
                            )
                        )
                    }
                }
            }
        }

        rootsToScan.forEach { scanDir(it, 0) }
        found.sortedBy { it.title.lowercase() }
    }

    private fun getOrCreateDeviceId(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existing = prefs.getString("device_id", null)
        if (!existing.isNullOrBlank()) return existing
        val created = "ev_" + UUID.randomUUID().toString().replace("-", "").take(16)
        prefs.edit().putString("device_id", created).apply()
        return created
    }

    fun sendHeartbeat(context: Context, status: String = "Beranda") {
        val appCtx = context.applicationContext
        val deviceId = getOrCreateDeviceId(appCtx)
        val model = android.os.Build.MODEL ?: "Android TV"
        val ver = try {
            appCtx.packageManager.getPackageInfo(appCtx.packageName, 0).versionName ?: ""
        } catch (_: Exception) {
            ""
        }
        Thread {
            var conn: java.net.HttpURLConnection? = null
            try {
                val url = "https://extv.kantai.web.id/vocal_ping.php?id=${java.net.URLEncoder.encode(deviceId, "UTF-8")}" +
                    "&model=${java.net.URLEncoder.encode(model, "UTF-8")}" +
                    "&v=${java.net.URLEncoder.encode(ver, "UTF-8")}" +
                    "&ch=${java.net.URLEncoder.encode(status, "UTF-8")}"
                conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 4000
                    readTimeout = 4000
                    useCaches = false
                }
                conn.responseCode
            } catch (_: Exception) {
            } finally {
                conn?.disconnect()
            }
        }.start()
    }

    fun sendOffline(context: Context) {
        val appCtx = context.applicationContext
        val deviceId = getOrCreateDeviceId(appCtx)
        Thread {
            var conn: java.net.HttpURLConnection? = null
            try {
                val url = "https://extv.kantai.web.id/vocal_ping.php?action=leave&id=${java.net.URLEncoder.encode(deviceId, "UTF-8")}"
                conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 3000
                    readTimeout = 3000
                    useCaches = false
                }
                conn.responseCode
            } catch (_: Exception) {
            } finally {
                conn?.disconnect()
            }
        }.start()
    }
}
