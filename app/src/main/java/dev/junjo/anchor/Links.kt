package dev.junjo.anchor

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri

data class LinkMatch(
    val start: Int,
    val end: Int,
    val raw: String,
    val url: String,
)

/**
 * Pure-Kotlin URL extraction plus safe Android `ACTION_VIEW` helpers so reminder notifications,
 * alarm screens, to-dos, and schedule rows all recognize and open links consistently.
 */
object Links {
    private val TRAILING_PUNCT = setOf('.', ',', ';', ':', '!', '?', '"', '\'', '>', '…', '”', '’', '|')

    // Matches:
    // 1. Explicit http:// or https:// URLs
    // 2. www.<domain> URLs
    // 3. Common bare domains (not preceded by @, word chars, /, ., or - so emails/versions aren't matched)
    private val URL_REGEX = Regex(
        """(?i)(?:https?://[^\s<>]+|(?<![@\w/.-])(?:www\.[a-z0-9-]+(?:\.[a-z0-9-]+)+|[a-z0-9-]+(?:\.[a-z0-9-]+)*\.(?:com|org|net|edu|gov|io|co|app|dev|me|tv|gg|ly|be|gle|gl|it|uk|de|fr|es|eu|nl|ch|ca|au|info|biz|ai|xyz|page|link))(?::\d+(?:/[^\s<>]*)?|/[^\s<>]*|(?![a-z0-9'_-])))""",
    )

    fun findAll(text: String): List<LinkMatch> {
        if (text.isBlank()) return emptyList()
        return URL_REGEX.findAll(text).mapNotNull { match ->
            val start = match.range.first
            var end = match.range.last + 1
            while (end > start) {
                val ch = text[end - 1]
                val candidate = text.substring(start, end)
                val strip = when {
                    ch in TRAILING_PUNCT -> true
                    ch == ')' && candidate.count { it == ')' } > candidate.count { it == '(' } -> true
                    ch == ']' && candidate.count { it == ']' } > candidate.count { it == '[' } -> true
                    ch == '}' && candidate.count { it == '}' } > candidate.count { it == '{' } -> true
                    else -> false
                }
                if (strip) end-- else break
            }
            if (end <= start) return@mapNotNull null
            val raw = text.substring(start, end)
            val lower = raw.lowercase()
            if (lower == "http://" || lower == "https://") return@mapNotNull null
            val normalized = if (lower.startsWith("http://") || lower.startsWith("https://")) raw else "https://$raw"
            LinkMatch(start = start, end = end, raw = raw, url = normalized)
        }.toList()
    }

    fun firstUrl(text: String?): String? = text?.let { findAll(it).firstOrNull()?.url }

    fun viewIntent(url: String): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun open(ctx: Context, url: String): Boolean =
        runCatching { ctx.startActivity(viewIntent(url)) }.isSuccess

    fun openPendingIntent(ctx: Context, url: String, requestCode: Int = url.hashCode()): PendingIntent =
        PendingIntent.getActivity(
            ctx,
            requestCode,
            viewIntent(url),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
}
