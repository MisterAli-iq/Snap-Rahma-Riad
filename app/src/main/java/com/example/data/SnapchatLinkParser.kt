package com.example.data

import java.net.URI
import java.util.Locale

sealed interface ParsedSnapchatInput {
    data class Profile(
        val username: String,
        val sourceUrl: String? = null,
    ) : ParsedSnapchatInput

    data class PostUrl(
        val url: String,
        val hintUsername: String? = null,
        val isStoryLink: Boolean = false,
    ) : ParsedSnapchatInput

    data class ShortShareLink(val url: String) : ParsedSnapchatInput
    data object Unknown : ParsedSnapchatInput
}

object SnapchatLinkParser {

    private val urlRegex = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)
    private val validUsernameRegex = Regex("""^[a-zA-Z0-9][a-zA-Z0-9._-]{1,38}$""")

    /**
     * Parses any shared text, Snapchat URL, or manually entered username into either:
     * - a Snapchat Profile (`@username`),
     * - a Snapchat Story/Post/Spotlight/Highlight URL, or
     * - a short redirect link (`t.snapchat.com` / `snapchat.com/t/...`) needing resolution.
     */
    fun parse(rawInput: String?): ParsedSnapchatInput {
        val text = rawInput?.trim().orEmpty()
        if (text.isBlank()) return ParsedSnapchatInput.Unknown

        val extractedUrl = urlRegex.find(text)?.value?.trimEnd('.', ',', ')', ']', '،', '؛')
        if (extractedUrl != null) {
            return parseUrl(extractedUrl)
        }

        // Bare domain without scheme (e.g. "snapchat.com/t/Wq5Zpt8A" or "www.snapchat.com/add/rahmariad")
        if (text.contains("snapchat.com/", ignoreCase = true) || text.contains("t.snapchat.com/", ignoreCase = true)) {
            val candidate = text.split(Regex("""\s+"""))
                .firstOrNull { it.contains("snapchat.com/", ignoreCase = true) }
                ?.trimEnd('.', ',', ')', ']', '،', '؛')
            if (!candidate.isNullOrBlank()) {
                val withScheme = if (candidate.startsWith("http", ignoreCase = true)) {
                    candidate
                } else {
                    "https://$candidate"
                }
                return parseUrl(withScheme)
            }
        }

        // Plain username (e.g. "rahmariad" or "@rahmariad")
        val username = normalizeUsername(text)
        return if (username != null) {
            ParsedSnapchatInput.Profile(username)
        } else {
            ParsedSnapchatInput.Unknown
        }
    }

    fun parseUrl(rawUrl: String): ParsedSnapchatInput {
        val trimmedUrl = rawUrl.trim()
        val uri = runCatching { URI(trimmedUrl) }.getOrNull() ?: return ParsedSnapchatInput.Unknown
        val host = uri.host?.lowercase(Locale.US).orEmpty()
        val segments = uri.path
            .orEmpty()
            .split('/')
            .map { it.trim() }
            .filter { it.isNotBlank() }

        // Direct CDN media link
        if (host.contains("sc-cdn.net") || host.contains("cf-media.snapchat.com")) {
            return ParsedSnapchatInput.PostUrl(trimmedUrl)
        }

        if (!host.contains("snapchat.com")) {
            return ParsedSnapchatInput.Unknown
        }

        val first = segments.firstOrNull()?.lowercase(Locale.US).orEmpty()
        val second = segments.getOrNull(1)
        val third = segments.getOrNull(2)?.lowercase(Locale.US)

        // Short redirect links: t.snapchat.com/xxxx, snapchat.com/t/xxxx, www.snapchat.com/t/xxxx
        if (host == "t.snapchat.com" || first == "t") {
            return ParsedSnapchatInput.ShortShareLink(trimmedUrl)
        }

        // Dedicated story share paths: `/p/<storyId>/<snapId>`, `/o/...`, `/discover/...`
        if (first == "p" || first == "o" || first == "discover") {
            return ParsedSnapchatInput.PostUrl(trimmedUrl, isStoryLink = true)
        }

        // Spotlight & Lens posts
        if (first == "spotlight" || first == "lens") {
            return ParsedSnapchatInput.PostUrl(trimmedUrl, isStoryLink = false)
        }

        // Handle `/@username` vs `/@username/story` vs `/@username/highlight/<id>` vs `/@username/spotlight/<id>`
        if (first.startsWith("@")) {
            val user = normalizeUsername(first.removePrefix("@"))
            if (user != null) {
                if (segments.size >= 2) {
                    val secondLower = second?.lowercase(Locale.US).orEmpty()
                    val isStory = secondLower == "story" ||
                        secondLower == "stories" ||
                        secondLower == "highlight" ||
                        secondLower == "highlights" ||
                        host.startsWith("story.")
                    return ParsedSnapchatInput.PostUrl(
                        url = trimmedUrl,
                        hintUsername = user,
                        isStoryLink = isStory,
                    )
                }
                if (host.startsWith("story.")) {
                    return ParsedSnapchatInput.PostUrl(
                        url = trimmedUrl,
                        hintUsername = user,
                        isStoryLink = true,
                    )
                }
                return ParsedSnapchatInput.Profile(username = user, sourceUrl = trimmedUrl)
            }
        }

        // Handle `/add/username`, `/s/username`, `/stories/username` and deeper subpaths
        if (first == "add" || first == "s" || first == "stories") {
            val user = normalizeUsername(second)
            if (user != null) {
                if (third == "highlight" || third == "spotlight" || third == "story" || segments.size >= 3) {
                    val isStory = third != "spotlight"
                    return ParsedSnapchatInput.PostUrl(
                        url = trimmedUrl,
                        hintUsername = user,
                        isStoryLink = isStory,
                    )
                }
                // Dedicated story endpoints (`story.snapchat.com/s/<user>` or `/stories/<user>`)
                // when shared as a link carry active stories directly while also identifying the profile.
                if (first == "stories" || (first == "s" && host.startsWith("story."))) {
                    return ParsedSnapchatInput.PostUrl(
                        url = trimmedUrl,
                        hintUsername = user,
                        isStoryLink = true,
                    )
                }
                return ParsedSnapchatInput.Profile(username = user, sourceUrl = trimmedUrl)
            } else if (first == "s" || first == "stories") {
                return ParsedSnapchatInput.PostUrl(trimmedUrl, isStoryLink = true)
            }
        }

        // Fallback: any other snapchat.com URL containing path segments treat as post/story URL
        return if (segments.isNotEmpty()) {
            ParsedSnapchatInput.PostUrl(
                url = trimmedUrl,
                isStoryLink = isStoryLikeUrl(trimmedUrl),
            )
        } else {
            ParsedSnapchatInput.Unknown
        }
    }

    /**
     * Returns true when a Snapchat URL is specifically targeting a Story, Highlight, or `/t/` share link.
     */
    fun isStoryLikeUrl(rawUrl: String): Boolean {
        val lower = rawUrl.lowercase(Locale.US)
        return lower.contains("story.snapchat.com") ||
            lower.contains("/t/") ||
            lower.contains("t.snapchat.com/") ||
            lower.contains("/p/") ||
            lower.contains("/s/") ||
            lower.contains("/stories/") ||
            lower.contains("/story") ||
            lower.contains("/highlight/")
    }

    /**
     * Cleans and validates a raw Snapchat username or URL into a clean lowercase username.
     */
    fun normalizeUsername(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
        // If user pasted a URL in the username box, extract username from it
        if (trimmed.contains("snapchat.com", ignoreCase = true)) {
            return when (val parsed = parse(trimmed)) {
                is ParsedSnapchatInput.Profile -> parsed.username
                is ParsedSnapchatInput.PostUrl -> parsed.hintUsername
                else -> null
            }
        }
        val clean = trimmed
            .removePrefix("@")
            .substringBefore("?")
            .substringBefore("/")
            .trim()
            .lowercase(Locale.US)
        return clean.takeIf { validUsernameRegex.matches(it) }
    }
}
