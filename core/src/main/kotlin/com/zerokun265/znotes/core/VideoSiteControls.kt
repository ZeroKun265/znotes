package com.zerokun265.znotes.core

import java.util.Locale
import kotlin.math.roundToInt

/**
 * Identifiers for websites that have custom site-specific controls in the Study Browser panel.
 */
enum class VideoSiteId {
    WEBEX
}

/**
 * Describes a supported website and its custom control capabilities.
 */
data class VideoSiteProfile(
    val id: VideoSiteId,
    val displayName: String,
    val hostPattern: String,
    val supportsPlaybackSpeed: Boolean = true,
    val speedPresets: List<Float> = VideoSiteControls.DEFAULT_SPEED_PRESETS
)

/**
 * Pure-Kotlin website detector and JavaScript control generator for the Study Browser panel.
 * Extend [SUPPORTED_SITES] to add custom site controls for additional platforms.
 */
object VideoSiteControls {

    const val MIN_SPEED: Float = 0.25f
    const val MAX_SPEED: Float = 4.0f

    val DEFAULT_SPEED_PRESETS: List<Float> = listOf(
        0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f
    )

    val WEBEX_PROFILE = VideoSiteProfile(
        id = VideoSiteId.WEBEX,
        displayName = "WebEx",
        hostPattern = "*.webex.com",
        supportsPlaybackSpeed = true,
        speedPresets = DEFAULT_SPEED_PRESETS
    )

    val SUPPORTED_SITES: List<VideoSiteProfile> = listOf(
        WEBEX_PROFILE
    )

    /** Extracts the normalized lowercase host name from a URL, or null if invalid. */
    fun extractHost(url: String?): String? {
        val raw = url?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val afterScheme = when {
            raw.startsWith("http://", ignoreCase = true) -> raw.substring(7)
            raw.startsWith("https://", ignoreCase = true) -> raw.substring(8)
            raw.contains("://") -> return null
            else -> raw
        }
        val authority = afterScheme
            .substringBefore('/')
            .substringBefore('\\')
            .substringBefore('?')
            .substringBefore('#')
            .substringAfterLast('@')
            .trim()
        if (authority.isEmpty()) return null
        val host = if (authority.startsWith("[")) {
            authority.substringAfter('[').substringBefore(']')
        } else {
            authority.substringBefore(':')
        }.trim().trimEnd('.').lowercase(Locale.ROOT)
        return host.ifEmpty { null }
    }

    /**
     * Matches [host] against [pattern] (exact match or `*.domain.tld` wildcard).
     * `*.webex.com` matches `webex.com`, `acme.webex.com`, and `eu.meet.webex.com`,
     * while rejecting `notwebex.com` or `webex.com.evil.org`.
     */
    fun matchesHostPattern(host: String, pattern: String): Boolean {
        val normalizedHost = host.trim().trimEnd('.').lowercase(Locale.ROOT)
        val normalizedPattern = pattern.trim().trimEnd('.').lowercase(Locale.ROOT)
        if (normalizedHost.isEmpty() || normalizedHost.startsWith('.') || normalizedPattern.isEmpty()) return false
        return if (normalizedPattern.startsWith("*.")) {
            val baseDomain = normalizedPattern.removePrefix("*.")
            normalizedHost == baseDomain || normalizedHost.endsWith(".$baseDomain")
        } else {
            normalizedHost == normalizedPattern
        }
    }

    /** Detects a registered site profile matching [url], or null if no custom controls apply. */
    fun detectSite(url: String?): VideoSiteProfile? {
        val host = extractHost(url) ?: return null
        return SUPPORTED_SITES.firstOrNull { matchesHostPattern(host, it.hostPattern) }
    }

    /** Clamps playback speed to safe HTMLMediaElement limits rounded to 2 decimal places. */
    fun clampSpeed(rate: Float): Float {
        if (!rate.isFinite()) return 1.0f
        val clamped = rate.coerceIn(MIN_SPEED, MAX_SPEED)
        return (clamped * 100f).roundToInt() / 100f
    }

    /** Formats a playback speed nicely, e.g. `1×`, `1.25×`, `1.5×`. */
    fun formatSpeed(rate: Float): String {
        val clean = clampSpeed(rate)
        val formatted = String.format(Locale.US, "%.2f", clean)
            .trimEnd('0')
            .trimEnd('.')
        return "${formatted}×"
    }

    /**
     * Generates JavaScript that sets `playbackRate` (and `defaultPlaybackRate`) on all
     * `<video>` elements in the current document, open shadow roots, and accessible
     * same-origin iframes, returning the number of videos updated.
     */
    fun buildSetPlaybackRateJs(rate: Float): String {
        val clean = clampSpeed(rate)
        val rateLiteral = String.format(Locale.US, "%.2f", clean)
        return """
            (function() {
              var rate = $rateLiteral;
              var count = 0;
              function applyInRoot(root) {
                if (!root || !root.querySelectorAll) return;
                var videos = root.querySelectorAll('video');
                for (var i = 0; i < videos.length; i++) {
                  try {
                    videos[i].defaultPlaybackRate = rate;
                    videos[i].playbackRate = rate;
                    count++;
                  } catch (e) {}
                }
                var all = root.querySelectorAll('*');
                for (var j = 0; j < all.length; j++) {
                  if (all[j].shadowRoot) applyInRoot(all[j].shadowRoot);
                }
                var frames = root.querySelectorAll('iframe');
                for (var k = 0; k < frames.length; k++) {
                  try {
                    if (frames[k].contentDocument) applyInRoot(frames[k].contentDocument);
                  } catch (e) {}
                }
              }
              applyInRoot(document);
              return count;
            })();
        """.trimIndent()
    }

    /**
     * Generates JavaScript that reads the current `playbackRate` of the first active
     * `<video>` element (checking main document, open shadow roots, and same-origin iframes),
     * or returns `null` if no video element is present.
     */
    fun buildGetPlaybackRateJs(): String {
        return """
            (function() {
              function findRate(root) {
                if (!root || !root.querySelectorAll) return null;
                var v = root.querySelector('video');
                if (v && typeof v.playbackRate === 'number' && isFinite(v.playbackRate)) {
                  return v.playbackRate;
                }
                var all = root.querySelectorAll('*');
                for (var j = 0; j < all.length; j++) {
                  if (all[j].shadowRoot) {
                    var r = findRate(all[j].shadowRoot);
                    if (r !== null) return r;
                  }
                }
                var frames = root.querySelectorAll('iframe');
                for (var k = 0; k < frames.length; k++) {
                  try {
                    if (frames[k].contentDocument) {
                      var fr = findRate(frames[k].contentDocument);
                      if (fr !== null) return fr;
                    }
                  } catch (e) {}
                }
                return null;
              }
              return findRate(document);
            })();
        """.trimIndent()
    }
}
