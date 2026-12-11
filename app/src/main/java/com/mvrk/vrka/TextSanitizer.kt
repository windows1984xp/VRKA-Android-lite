package com.mvrk.vrka

/**
 * Text and URL field sanitizing, plus the small media-candidate data types that outlived the
 * removed in-app browser.
 */
object TextSanitizer {
    const val MAX_URL_LENGTH = 8 * 1024
    const val MAX_TITLE_CHARS = 512
    const val MAX_KIND_CHARS = 32
    const val MAX_RESOLUTION_CHARS = 32
    const val MAX_MIME_CHARS = 128
    const val MAX_SOURCE_CHARS = 32

    internal fun sanitizeTextField(raw: String, maxChars: Int): String {
        if (raw.isEmpty() || maxChars <= 0) return ""
        val sb = StringBuilder(minOf(raw.length, maxChars))
        for (ch in raw) {
            if (sb.length >= maxChars) break
            val code = ch.code
            val isLineBreak = ch == '\r' || ch == '\n' || ch == '\t'
            val isProhibitedControl = (code in 0x00..0x1F && !isLineBreak) || code == 0x7F || code in 0x80..0x9F
            if (isProhibitedControl) continue
            sb.append(if (isLineBreak) ' ' else ch)
        }
        return sb.toString().trim().take(maxChars)
    }

    internal fun sanitizeUrlField(raw: String): String {
        if (raw.length > MAX_URL_LENGTH) return ""
        val cleaned = sanitizeTextField(raw, MAX_URL_LENGTH)
        if (cleaned.isEmpty() || cleaned.length > MAX_URL_LENGTH) return ""
        return if (CustomCommandPolicy.isHttpUrl(cleaned)) cleaned else ""
    }
}

data class ChallengeSignal(
    val url: String = "",
    val tabId: Int = -1,
    val statusCode: Int = 0,
    val reason: String = "challenge_detected",
    val timestamp: Long = System.currentTimeMillis(),
)

data class MediaStreamCandidate(
    val id: String,
    val url: String,
    val pageUrl: String = "",
    val title: String = "",
    val kind: String = "Video", // HLS, DASH, Video, Audio
    val resolution: String = "", // e.g. "1920x1080", "1080p"
    val mimeType: String = "",
    val headers: Map<String, String> = emptyMap(),
    val source: String = "network", // network, dom, playlist
    val userStarted: Boolean = false,
    val primaryPlayer: Boolean = false,
    val playing: Boolean? = null,
    val width: Int? = null,
    val height: Int? = null,
    val durationSeconds: Double? = null,
    val nuisanceScore: Int = 0,
    val withheldHeaderCount: Int = 0,
    val timestamp: Long = System.currentTimeMillis(),
) {
    val displayTitle: String
        get() = when {
            title.isNotBlank() -> title
            resolution.isNotBlank() -> "$kind ($resolution)"
            else -> "$kind Stream"
        }

    val displaySubtitle: String
        get() = when {
            url.length > 55 -> url.take(28) + "..." + url.takeLast(24)
            else -> url
        }
}
