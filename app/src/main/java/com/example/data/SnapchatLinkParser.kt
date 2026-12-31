package com.example.data

import java.net.URI
import java.util.Locale

sealed interface ParsedSnapchatInput {
    data class Profile(val username: String) : ParsedSnapchatInput
    data class PostUrl(val url: String, val hintUsername: String? = null) : ParsedSnapchatInput
    data class ShortShareLink(val url: String) : ParsedSnapchatInput
    data object Unknown : ParsedSnapchatInput
}

object SnapchatLinkParser {

    private val urlRegex = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)
    private val validUsernameRegex = Regex("""^[a-zA-Z0-9][a-zA-Z0-9._-]{1,38}$""")

    /**
     * Parses any shared text, Snapchat URL, or manually entered username into either:
     * - a Snapchat Profile (`@username`),
     * - a Snapchat Post/Spotlight/Highlight URL, or
     * - a short redirect link (`t.snapchat.com` / `snapchat.com/t/...`) needing HTTP resolution.
     */
    fun parse(rawInput: String?): ParsedSnapchatInput {
        val text = rawInput?.trim().orEmpty()
        if (text.isBlank()) return ParsedSnapchatInput.Unknown

        val extractedUrl = urlRegex.find(text)?.value?.trimEnd('.', ',', ')', ']', '،')
        if (extractedUrl != null) {
            return parseUrl(extractedUrl)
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
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return ParsedSnapchatInput.Unknown
        val host = uri.host?.lowercase(Locale.US).orEmpty()
        val segments = uri.path
            .orEmpty()
            .split('/')
            .map { it.trim() }
            .filter { it.isNotBlank() }

        // Direct CDN media link
        if (host.contains("sc-cdn.net") || host.contains("cf-media.snapchat.com")) {
            return ParsedSnapchatInput.PostUrl(rawUrl.trim())
        }

        if (!host.contains("snapchat.com")) {
            return ParsedSnapchatInput.Unknown
        }

        // Short redirect links: t.snapchat.com/xxxx or snapchat.com/t/xxxx
        if (host == "t.snapchat.com" || (segments.firstOrNull()?.equals("t", ignoreCase = true) == true)) {
            return ParsedSnapchatInput.ShortShareLink(rawUrl.trim())
        }

        val first = segments.firstOrNull()?.lowercase(Locale.US).orEmpty()
        val second = segments.getOrNull(1)
        val third = segments.getOrNull(2)?.lowercase(Locale.US)

        // Post / Spotlight / Highlight / Story detail URLs
        if (first == "spotlight" || first == "p" || first == "o" || first == "discover" || first == "lens") {
            return ParsedSnapchatInput.PostUrl(rawUrl.trim())
        }

        // Handle `/@username` vs `/@username/highlight/<id>` vs `/@username/spotlight/<id>`
        if (first.startsWith("@")) {
            val user = normalizeUsername(first.removePrefix("@"))
            if (user != null) {
                if (segments.size >= 2) {
                    return ParsedSnapchatInput.PostUrl(rawUrl.trim(), hintUsername = user)
                }
                return ParsedSnapchatInput.Profile(user)
            }
        }

        // Handle `/add/username` vs `/add/username/highlight/<id>`
        if (first == "add" || first == "s" || first == "stories") {
            val user = normalizeUsername(second)
            if (user != null) {
                if (third == "highlight" || third == "spotlight" || segments.size >= 3) {
                    return ParsedSnapchatInput.PostUrl(rawUrl.trim(), hintUsername = user)
                }
                return ParsedSnapchatInput.Profile(user)
            }
        }

        // Fallback: any other snapchat.com URL containing path segments treat as post/content URL
        return if (segments.isNotEmpty()) {
            ParsedSnapchatInput.PostUrl(rawUrl.trim())
        } else {
            ParsedSnapchatInput.Unknown
        }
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
