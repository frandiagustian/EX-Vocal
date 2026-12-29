package com.exvocal.karaoke.model

import java.io.Serializable

enum class SongSource {
    YOUTUBE,
    BUILT_IN,
    LOCAL,
    CUSTOM_URL
}

data class Song(
    val id: String,
    val title: String,
    val artist: String,
    val mediaUri: String,
    val youtubeVideoId: String? = null,
    val durationText: String = "",
    val lrcPath: String? = null,
    val lrcContent: String? = null,
    val source: SongSource = SongSource.YOUTUBE,
    val badge: String = "YOUTUBE"
) : Serializable
