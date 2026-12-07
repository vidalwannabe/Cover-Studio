package com.vidal.coverstudio.net

import java.text.Normalizer
import java.util.Locale

object AlbumQueryUtil {
    private val MARKS = Regex("\\p{M}")
    private val NON_ALNUM = Regex("[^a-z0-9]+")
    private val ALBUM_EDITION = Regex(
        """\s*[\(\[]\s*(?:deluxe|expanded|explicit|clean|amended|edited|censored|remaster(?:ed)?|\d{4}\s+remaster|\d+(?:st|nd|rd|th)\s+anniversary|special|bonus|anniversary|super\s+deluxe|edition|version|ultimate)[^\)\]]*[\)\]]\s*$|\s*-\s*(?:ep|single|deluxe|expanded|remaster(?:ed)?).*$|\s*:\s*(?:deluxe|expanded|special|bonus|super\s+deluxe|anniversary|\d+(?:st|nd|rd|th)\s+anniversary|remaster(?:ed)?|ultimate).*$""",
        RegexOption.IGNORE_CASE,
    )
    private val FEAT_SPLIT = Regex("""\s*(?:,|&|\bfeat\.?|\bft\.?|\bwith\b|\bx\b)\s*""", RegexOption.IGNORE_CASE)

    fun cleanAlbum(s: String): String {
        var cur = s.trim()
        repeat(3) {
            val next = ALBUM_EDITION.replace(cur, "").trim()
            if (next == cur || next.isEmpty()) return cur
            cur = next
        }
        return cur
    }

    fun mainArtist(s: String): String {
        val trimmed = s.trim()
        if (trimmed.isEmpty()) return ""
        val first = FEAT_SPLIT.split(trimmed, limit = 2).firstOrNull()?.trim()
        return if (!first.isNullOrEmpty()) first else trimmed
    }

    fun norm(s: String): String {
        val nfd = Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD).replace(MARKS, "")
        return NON_ALNUM.replace(nfd, " ").trim()
    }

    fun sameArtist(cand: String, target: String): Boolean {
        if (target.isBlank()) return true
        val a = norm(cand)
        val b = norm(target)
        if (a == b || a.contains(b) || b.contains(a)) return true
        val ma = norm(mainArtist(cand))
        val mb = norm(mainArtist(target))
        return ma.isNotEmpty() && mb.isNotEmpty() && (ma == mb || ma.contains(mb) || mb.contains(ma))
    }

    fun albumMatchScore(cand: String, target: String): Int {
        val exactCand = norm(cand)
        val exactTarget = norm(target)
        if (exactCand == exactTarget) return 3
        val cleanCand = norm(cleanAlbum(cand))
        val cleanTarget = norm(cleanAlbum(target))
        return when {
            cleanCand == cleanTarget -> 2
            cleanCand.contains(cleanTarget) || cleanTarget.contains(cleanCand) -> 1
            else -> 0
        }
    }
}
