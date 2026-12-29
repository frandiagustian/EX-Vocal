package com.exvocal.karaoke.youtube

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object YouTubeStreamResolver {

    private const val INNERTUBE_URL = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"
    private const val VR_USER_AGENT =
        "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"

    data class ResolvedStream(
        val url: String,
        val userAgent: String = VR_USER_AGENT
    )

    suspend fun resolvePlayableUrl(videoId: String): ResolvedStream? = withContext(Dispatchers.IO) {
        try {
            val payload = JSONObject().apply {
                put("context", JSONObject().apply {
                    put("client", JSONObject().apply {
                        put("clientName", "ANDROID_VR")
                        put("clientVersion", "1.60.19")
                        put("deviceMake", "Oculus")
                        put("deviceModel", "Quest 3")
                        put("androidSdkVersion", 32)
                        put("hl", "id")
                        put("gl", "ID")
                    })
                })
                put("videoId", videoId)
                put("contentCheckOk", true)
                put("racyCheckOk", true)
            }

            val conn = (URL(INNERTUBE_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("User-Agent", VR_USER_AGENT)
            }

            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }

            if (conn.responseCode !in 200..299) return@withContext null

            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val streamingData = json.optJSONObject("streamingData") ?: return@withContext null

            // Prefer progressive MP4 with both audio & video (itag 22 = 720p, itag 18 = 360p)
            val formats = streamingData.optJSONArray("formats")
            var bestUrl: String? = null
            var bestHeight = 0

            if (formats != null) {
                for (i in 0 until formats.length()) {
                    val fmt = formats.optJSONObject(i) ?: continue
                    val url = fmt.optString("url", "")
                    val mime = fmt.optString("mimeType", "")
                    val height = fmt.optInt("height", 0)
                    if (url.isNotBlank() && mime.contains("video/mp4", ignoreCase = true)) {
                        if (height >= bestHeight) {
                            bestHeight = height
                            bestUrl = url
                        }
                    }
                }
            }

            if (!bestUrl.isNullOrBlank()) {
                return@withContext ResolvedStream(bestUrl, VR_USER_AGENT)
            }

            val hlsUrl = streamingData.optString("hlsManifestUrl", "")
            if (hlsUrl.isNotBlank()) {
                return@withContext ResolvedStream(hlsUrl, VR_USER_AGENT)
            }

            null
        } catch (_: Exception) {
            null
        }
    }
}
