package com.exvocal.karaoke.youtube

import com.exvocal.karaoke.model.Song
import com.exvocal.karaoke.model.SongSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

object YouTubeKaraokeSearch {

    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    fun buildKaraokeQuery(rawQuery: String): String {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return "Karaoke Indonesia Populer"
        return if (trimmed.contains("karaoke", ignoreCase = true)) {
            trimmed
        } else {
            "Karaoke $trimmed"
        }
    }

    suspend fun search(rawQuery: String, limit: Int = 20): List<Song> = withContext(Dispatchers.IO) {
        val effectiveQuery = buildKaraokeQuery(rawQuery)
        val encoded = URLEncoder.encode(effectiveQuery, "UTF-8")
        val searchUrl = "https://www.youtube.com/results?search_query=$encoded&hl=id&gl=ID"

        val conn = (URL(searchUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12_000
            readTimeout = 12_000
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept-Language", "id-ID,id;q=0.9,en-US;q=0.8,en;q=0.7")
        }

        val html = conn.inputStream.bufferedReader().use { it.readText() }
        val jsonStr = extractYtInitialData(html) ?: return@withContext emptyList()
        parseVideosFromInitialData(jsonStr, limit)
    }

    private fun extractYtInitialData(html: String): String? {
        val markers = listOf("var ytInitialData = ", "window[\"ytInitialData\"] = ")
        for (marker in markers) {
            val startIdx = html.indexOf(marker)
            if (startIdx != -1) {
                val jsonStart = startIdx + marker.length
                val endIdx = html.indexOf(";</script>", jsonStart)
                if (endIdx != -1) {
                    return html.substring(jsonStart, endIdx)
                }
            }
        }
        return null
    }

    private fun parseVideosFromInitialData(jsonStr: String, limit: Int): List<Song> {
        val results = mutableListOf<Song>()
        try {
            val root = JSONObject(jsonStr)
            val sections = root
                .optJSONObject("contents")
                ?.optJSONObject("twoColumnSearchResultsRenderer")
                ?.optJSONObject("primaryContents")
                ?.optJSONObject("sectionListRenderer")
                ?.optJSONArray("contents") ?: return emptyList()

            for (i in 0 until sections.length()) {
                val itemSection = sections.optJSONObject(i)
                    ?.optJSONObject("itemSectionRenderer")
                    ?.optJSONArray("contents") ?: continue

                for (j in 0 until itemSection.length()) {
                    val video = itemSection.optJSONObject(j)?.optJSONObject("videoRenderer") ?: continue
                    val videoId = video.optString("videoId", "")
                    if (videoId.isBlank()) continue

                    val title = readTextRuns(video.optJSONObject("title"))
                    if (title.isBlank()) continue

                    val channel = readTextRuns(video.optJSONObject("ownerText"))
                        .ifBlank { readTextRuns(video.optJSONObject("longBylineText")) }
                        .ifBlank { "YouTube Karaoke" }

                    val duration = video.optJSONObject("lengthText")?.optString("simpleText", "").orEmpty()
                    if (duration.isBlank()) continue // skip live streams/shorts without duration

                    results.add(
                        Song(
                            id = "yt_$videoId",
                            title = title,
                            artist = channel,
                            mediaUri = "https://www.youtube.com/watch?v=$videoId",
                            youtubeVideoId = videoId,
                            durationText = duration,
                            source = SongSource.YOUTUBE,
                            badge = duration.ifBlank { "YOUTUBE" }
                        )
                    )
                    if (results.size >= limit) return results
                }
            }
        } catch (_: Exception) {
        }
        return results
    }

    private fun readTextRuns(obj: JSONObject?): String {
        if (obj == null) return ""
        val simple = obj.optString("simpleText", "")
        if (simple.isNotBlank()) return simple
        val runs: JSONArray = obj.optJSONArray("runs") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            sb.append(runs.optJSONObject(i)?.optString("text", "").orEmpty())
        }
        return sb.toString().trim()
    }
}
