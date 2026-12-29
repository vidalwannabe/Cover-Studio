package com.vidal.coverstudio.net

import java.text.Normalizer
import java.util.Locale

object AlbumQueryUtil {
    private val MARKS = Regex("\\p{M}")
    private val DASHES = Regex("[\\u2212\\u2013\\u2014]")
    private val STANDALONE_TIMES = Regex("(?<![\\p{Sm}\\p{Pd}])\\u00D7(?![\\p{Sm}\\p{Pd}])")
    private val NON_ALNUM = Regex("[^\\p{L}\\p{N}]+")
    private val NON_WORD = Regex("[^\\p{L}\\p{N}\\p{Sm}]+")
    private val MULTI_SPACE = Regex("\\s+")
    private val ALBUM_EDITION = Regex(
        """\s*[\(\[]\s*(?:deluxe|expanded|explicit|clean|amended|edited|censored|remaster(?:ed)?|\d{4}\s+remaster|\d+(?:st|nd|rd|th)\s+anniversary|special|bonus|anniversary|super\s+deluxe|edition|version|ultimate)[^\)\]]*[\)\]]\s*$|\s*-\s*(?:ep|single|deluxe|expanded|remaster(?:ed|s)?)\b.*$|\s*:\s*(?:deluxe|expanded|special|bonus|super\s+deluxe|anniversary|\d+(?:st|nd|rd|th)\s+anniversary|remaster(?:ed)?|ultimate).*$""",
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

    private fun alnumNorm(part: String): String = NON_ALNUM.replace(part, " ").trim()

    private fun wordNorm(part: String): String =
        NON_WORD.replace(STANDALONE_TIMES.replace(part, "x"), " ").trim()

    fun norm(s: String): String {
        val nfd = Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD).replace(MARKS, "")
        val canon = DASHES.replace(nfd, "-").trim()
        if (canon.isEmpty()) return ""
        if (alnumNorm(canon).isEmpty()) {
            return MULTI_SPACE.replace(STANDALONE_TIMES.replace(canon, "x"), " ").trim()
        }
        val idx = canon.indexOfFirst { it == '(' || it == '[' || it == ':' }
        if (idx > 0) {
            val rawHead = canon.substring(0, idx).trim()
            if (rawHead.isNotEmpty() && alnumNorm(rawHead).isEmpty()) {
                val normHead = MULTI_SPACE.replace(STANDALONE_TIMES.replace(rawHead, "x"), " ").trim()
                val normRest = wordNorm(canon.substring(idx))
                return if (normRest.isEmpty()) normHead else "$normHead $normRest"
            }
        }
        return wordNorm(canon)
    }

    fun sameArtist(cand: String, target: String): Boolean {
        if (target.isBlank()) return true
        val a = norm(cand)
        val b = norm(target)
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b || a.contains(b) || b.contains(a)) return true
        val ma = norm(mainArtist(cand))
        val mb = norm(mainArtist(target))
        return ma.isNotEmpty() && mb.isNotEmpty() && (ma == mb || ma.contains(mb) || mb.contains(ma))
    }

    private fun matchesPartial(a: String, b: String): Boolean =
        if (minOf(a.length, b.length) < 2) {
            a.split(' ').contains(b) || b.split(' ').contains(a)
        } else {
            a.contains(b) || b.contains(a)
        }

    fun albumMatchScore(cand: String, target: String): Int {
        val exactCand = norm(cand)
        val exactTarget = norm(target)
        if (exactCand.isEmpty() || exactTarget.isEmpty()) return 0
        if (exactCand == exactTarget) return 3
        val cleanCand = norm(cleanAlbum(cand))
        val cleanTarget = norm(cleanAlbum(target))
        if (cleanCand.isEmpty() || cleanTarget.isEmpty()) return 0
        return when {
            cleanCand == cleanTarget -> 2
            matchesPartial(cleanCand, cleanTarget) -> 1
            else -> 0
        }
    }
}
