package com.exvocal.karaoke.youtube

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object YouTubeStreamResolver {

    private const val INNERTUBE_URL = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"
    private const val IOS_USER_AGENT =
        "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
    private const val VR_USER_AGENT =
        "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"

    data class ResolvedStream(
        val videoUrl: String,
        val audioUrl: String? = null,
        val userAgent: String = IOS_USER_AGENT
    )

    suspend fun resolvePlayableUrl(videoId: String): ResolvedStream? = withContext(Dispatchers.IO) {
        resolveWithIos(videoId) ?: resolveWithVr(videoId)
    }

    private fun resolveWithIos(videoId: String): ResolvedStream? {
        return try {
            val payload = JSONObject().apply {
                put("context", JSONObject().apply {
                    put("client", JSONObject().apply {
                        put("clientName", "IOS")
                        put("clientVersion", "20.10.4")
                        put("deviceMake", "Apple")
                        put("deviceModel", "iPhone16,2")
                        put("osName", "iPhone")
                        put("osVersion", "18.3.2.22D82")
                        put("hl", "id")
                        put("gl", "ID")
                    })
                })
                put("videoId", videoId)
                put("contentCheckOk", true)
                put("racyCheckOk", true)
            }
            val json = postPlayerRequest(payload, IOS_USER_AGENT) ?: return null
            extractStreamFromJson(json, IOS_USER_AGENT)
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveWithVr(videoId: String): ResolvedStream? {
        return try {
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
            val json = postPlayerRequest(payload, VR_USER_AGENT) ?: return null
            extractStreamFromJson(json, VR_USER_AGENT)
        } catch (_: Exception) {
            null
        }
    }

    private fun postPlayerRequest(payload: JSONObject, userAgent: String): JSONObject? {
        val conn = (URL(INNERTUBE_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("User-Agent", userAgent)
        }
        conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
        if (conn.responseCode !in 200..299) return null
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        return JSONObject(body)
    }

    private fun extractStreamFromJson(json: JSONObject, userAgent: String): ResolvedStream? {
        val streamingData = json.optJSONObject("streamingData") ?: return null

        // 1. Check progressive formats first
        val formats = streamingData.optJSONArray("formats")
        var bestProgUrl: String? = null
        var bestProgHeight = 0
        if (formats != null) {
            for (i in 0 until formats.length()) {
                val fmt = formats.optJSONObject(i) ?: continue
                val url = fmt.optString("url", "")
                val mime = fmt.optString("mimeType", "")
                val height = fmt.optInt("height", 0)
                if (url.isNotBlank() && mime.contains("video/mp4", ignoreCase = true) && height >= bestProgHeight) {
                    bestProgHeight = height
                    bestProgUrl = url
                }
            }
        }
        if (!bestProgUrl.isNullOrBlank()) {
            return ResolvedStream(bestProgUrl, null, userAgent)
        }

        // 2. Pick adaptive H.264 video (<=720p for smooth STB decoding) + AAC audio
        val adaptive = streamingData.optJSONArray("adaptiveFormats")
        var bestVideoUrl: String? = null
        var bestVideoHeight = 0
        var bestAudioUrl: String? = null
        var bestAudioBitrate = 0

        if (adaptive != null) {
            for (i in 0 until adaptive.length()) {
                val fmt = adaptive.optJSONObject(i) ?: continue
                val url = fmt.optString("url", "")
                if (url.isBlank()) continue
                val mime = fmt.optString("mimeType", "")

                if (mime.contains("video/mp4", ignoreCase = true) && mime.contains("avc1", ignoreCase = true)) {
                    val height = fmt.optInt("height", 0)
                    if (height in 1..720 && height >= bestVideoHeight) {
                        bestVideoHeight = height
                        bestVideoUrl = url
                    } else if (bestVideoUrl == null && height > 0) {
                        bestVideoHeight = height
                        bestVideoUrl = url
                    }
                } else if (mime.contains("audio/mp4", ignoreCase = true)) {
                    val bitrate = fmt.optInt("bitrate", 0)
                    if (bitrate >= bestAudioBitrate) {
                        bestAudioBitrate = bitrate
                        bestAudioUrl = url
                    }
                }
            }
        }

        if (!bestVideoUrl.isNullOrBlank() && !bestAudioUrl.isNullOrBlank()) {
            return ResolvedStream(bestVideoUrl, bestAudioUrl, userAgent)
        }

        val hlsUrl = streamingData.optString("hlsManifestUrl", "")
        if (hlsUrl.isNotBlank()) {
            return ResolvedStream(hlsUrl, null, userAgent)
        }
        return null
    }
}
