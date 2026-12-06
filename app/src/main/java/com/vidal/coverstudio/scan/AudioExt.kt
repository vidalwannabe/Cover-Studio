package com.vidal.coverstudio.scan

object AudioExt {
    val AUDIO_EXTENSIONS = listOf(".flac", ".mp3", ".m4a", ".opus", ".ogg")

    fun isAudio(name: String): Boolean = AUDIO_EXTENSIONS.any { name.endsWith(it, ignoreCase = true) }
}
