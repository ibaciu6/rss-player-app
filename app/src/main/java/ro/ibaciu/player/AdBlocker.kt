package ro.ibaciu.player

import java.net.URI

/**
 * Domain-based ad/tracker blocker.
 *
 * A request is blocked when its host (or any parent domain of the host)
 * is in [blockedDomains], unless the host is on the allowlist. The
 * allowlist contains the player page itself and every embed-server
 * domain from the player's server registry, so playback traffic to a
 * chosen server is never blocked.
 *
 * This is deliberately not uBlock Origin: it matches whole domains
 * (EasyList/EasyPrivacy `||domain^` rules), so it cannot do cosmetic
 * filtering, scriptlet injection, or first-party path rules inside a
 * cross-origin embed. Popup/redirect protection lives in MainActivity.
 */
class AdBlocker(
    private val blockedDomains: Set<String>,
    private val allowlist: Set<String> = DEFAULT_ALLOWLIST,
) {
    @Volatile var blockedCount: Long = 0
        private set

    // Per-host decision cache: HLS/DASH playback fires hundreds of
    // segment requests at the same CDN host; suffix-walking the
    // 97k-domain set for every chunk is wasted CPU on a Fire TV
    // Stick. Decisions are host-only, so caching them is exact.
    private val hostCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    fun isBlocked(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        // Media fast-path before any URI parsing: manifests/segments
        // are the playback itself (see PerfPolicy.isMediaPath).
        if (PerfPolicy.isMediaPath(url)) return false
        val host = hostOf(url) ?: return false
        return isBlockedHost(host)
    }

    /** Host-only check for shouldInterceptRequest, which already has
     *  a parsed Uri — avoids re-parsing every request URL. */
    fun isBlockedHost(host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        val h = host.lowercase().trimEnd('.')
        hostCache[h]?.let { cached ->
            if (cached) blockedCount++
            return cached
        }
        val blocked = !matchesSuffix(h, allowlist) && matchesSuffix(h, blockedDomains)
        if (hostCache.size > 512) hostCache.clear()
        hostCache[h] = blocked
        if (blocked) blockedCount++
        return blocked
    }

    /** True when [host] equals an entry or is a subdomain of one. */
    private fun matchesSuffix(host: String, domains: Set<String>): Boolean {
        var candidate = host
        while (true) {
            if (candidate in domains) return true
            val dot = candidate.indexOf('.')
            if (dot < 0) return false
            candidate = candidate.substring(dot + 1)
            if (!candidate.contains('.')) return candidate in domains
        }
    }

    companion object {
        fun hostOf(url: String): String? = try {
            URI(url).host?.lowercase()?.trimEnd('.')
        } catch (e: Exception) {
            null
        }

        /**
         * Never blocked: the player page, its data sources, and every
         * embed server in the player registry (player_servers.py,
         * verified against the live player page 2026-12-20).
         */
        val DEFAULT_ALLOWLIST: Set<String> = setOf(
            "ibaciu6.github.io",
            "raw.githubusercontent.com",
            // embed servers
            "cinesrc.st", "vidsrc.to", "vidsrc.buzz", "vidlink.pro",
            "vsembed.ru", "vidfast.vc", "2embed.cc", "flicky.host",
            "medmedia03.wiki", "cdnm.ink", "vidapi.xyz", "embedo.cc",
            "yapgrid.com", "nxsha.app",
            // metadata / external links the player itself uses
            "themoviedb.org", "imdb.com", "epguides.com",
            "youtube.com", "ytimg.com", "googlevideo.com",
            "github.com",
        )

        /** Embed-server hosts: main-frame loads allowed on a real tap
         *  ("Open in new window"), subframe loads always allowed. */
        val EMBED_HOSTS: Set<String> = setOf(
            "cinesrc.st", "vidsrc.to", "vidsrc.buzz", "vidlink.pro",
            "vsembed.ru", "vidfast.vc", "2embed.cc", "flicky.host",
            "medmedia03.wiki", "cdnm.ink", "vidapi.xyz", "embedo.cc",
            "yapgrid.com", "nxsha.app",
        )

        /** Metadata/external hosts the player links to. These are on
         *  the blocking allowlist (their subresources must load), but
         *  a main-frame navigation to them must go to the browser:
         *  IMDb/TMDb/YouTube render blank/bot-challenge pages inside
         *  a WebView. Conflating the two lists caused the blank page. */
        val EXTERNAL_HOSTS: Set<String> = setOf(
            "themoviedb.org", "imdb.com", "epguides.com",
            "youtube.com", "youtu.be", "google.com", "github.com",
            "raw.githubusercontent.com", "greasemonkey.com",
        )

        private val FILTER_RULE =
            Regex("""^\|\|([a-z0-9][a-z0-9.-]*\.[a-z]{2,})\^""", RegexOption.IGNORE_CASE)

        fun hostMatches(host: String, domains: Set<String>): Boolean =
            domains.any { host == it || host.endsWith(".$it") }

        /** Extract `||domain^` rules from an EasyList-format list. */
        fun parseFilterList(text: String): Set<String> {
            val out = HashSet<String>()
            for (line in text.lineSequence()) {
                if (!line.startsWith("||")) continue
                val m = FILTER_RULE.find(line) ?: continue
                val domain = m.groupValues[1].lowercase()
                if ('*' !in domain) out.add(domain)
            }
            return out
        }
    }
}

/** Main-frame navigation policy, kept pure for unit tests. */
object NavPolicy {
    enum class Decision { LOAD_IN_APP, OPEN_EXTERNAL, BLOCK }

    const val PLAYER_URL = "https://ibaciu6.github.io/rss-generator/player/"

    fun isPlayerUrl(url: String): Boolean =
        url.startsWith(PLAYER_URL) || url.startsWith(PLAYER_URL.removeSuffix("/"))

    fun decide(
        url: String,
        isMainFrame: Boolean,
        hasGesture: Boolean,
        popupBlockEnabled: Boolean,
    ): Decision {
        // Subframe (embed iframe and its children): always load;
        // ad/tracker filtering happens in shouldInterceptRequest.
        if (!isMainFrame) return Decision.LOAD_IN_APP
        if (isPlayerUrl(url)) return Decision.LOAD_IN_APP
        val scheme = url.substringBefore(':', "").lowercase()
        if (scheme == "about" || scheme == "blob" || scheme == "data") {
            return Decision.LOAD_IN_APP
        }
        if (scheme == "javascript" || scheme == "file" || scheme == "content") {
            return Decision.BLOCK
        }
        val userInitiated = hasGesture || !popupBlockEnabled
        if (scheme != "http" && scheme != "https") {
            // intent:/tel:/mailto: etc. only from a real tap.
            return if (userInitiated) Decision.OPEN_EXTERNAL else Decision.BLOCK
        }
        val host = AdBlocker.hostOf(url) ?: return Decision.BLOCK
        if (AdBlocker.hostMatches(host, AdBlocker.EMBED_HOSTS)) {
            // "Open in new window" tap loads the embed top-level in
            // the app (adblock still applies, BACK returns). A
            // script-driven top navigation to an embed is a redirect.
            return if (userInitiated) Decision.LOAD_IN_APP else Decision.BLOCK
        }
        // Metadata links (IMDb/TMDb/trailer/EpGuides) and every other
        // external host: real tap -> browser, script redirect -> die.
        return if (userInitiated) Decision.OPEN_EXTERNAL else Decision.BLOCK
    }
}

/** Pure performance policy helpers, kept testable off-device. */
object PerfPolicy {
    private val MEDIA_EXTENSIONS = listOf(
        ".m3u8", ".mpd", ".ts", ".m4s", ".m4v", ".key",
    )

    /**
     * True for HLS/DASH manifests and segments. These bypass adblock
     * matching entirely: intercepting/analysing every video chunk on
     * a low-power TV stick costs CPU in the playback hot path, and a
     * segment host is either the chosen embed's CDN (allowlisted
     * anyway) or unknown (would pass anyway). Whole-file formats
     * (.mp4/.webm) are deliberately NOT fast-pathed — ad pre-rolls
     * use them and they are one request, not hundreds.
     */
    fun isMediaPath(urlOrPath: String): Boolean {
        val path = urlOrPath.substringBefore('?').substringBefore('#')
            .lowercase()
        return MEDIA_EXTENSIONS.any { path.endsWith(it) }
    }

    /**
     * Filter-list refresh must never compete with first playback:
     * never on first launch (bundled list is fresh), then weekly.
     * Returns delay in ms before refreshing, or -1 to skip.
     */
    fun filterRefreshDelayMs(lastUpdatedMs: Long, nowMs: Long, maxAgeMs: Long): Long = when {
        lastUpdatedMs <= 0L -> -1L
        nowMs - lastUpdatedMs > maxAgeMs -> 120_000L // 2 min after launch
        else -> -1L
    }

    /** TV user agent: drop the WebView/mobile markers so embeds serve
     *  their TV/desktop player instead of a phone layout. */
    fun tvUserAgent(ua: String): String = ua
        .replace("; wv", "")
        .replace("Mobile Safari", "Safari")
        .replace(" Mobile/", " /")
}

/** Pure virtual-pointer policy (Fire TV cursor), testable off-device. */
object PointerPolicy {
    data class Pos(val x: Float, val y: Float)

    /** Cursor speed in px/s: precise at first, accelerates while the
     *  D-pad direction is held so crossing a 1080p screen is quick
     *  but landing on a small subtitle/quality button stays doable. */
    fun speedPxPerSec(heldMs: Long, density: Float): Float {
        val t = (heldMs.coerceIn(0L, 1200L) / 1200f)
        val dpPerSec = 260f + (1150f - 260f) * t * t
        return dpPerSec * density
    }

    /** Move [pos] by direction (-1/0/1 per axis) for [dtMs], clamped
     *  to the viewport with a small margin so the cursor ring stays
     *  visible at the edges. */
    fun move(
        pos: Pos, dirX: Int, dirY: Int, dtMs: Long, heldMs: Long,
        width: Int, height: Int, density: Float, marginPx: Float,
    ): Pos {
        if (width <= 0 || height <= 0) return pos
        val dist = speedPxPerSec(heldMs, density) * dtMs / 1000f
        // Normalise diagonals so they are not sqrt(2) faster.
        val scale = if (dirX != 0 && dirY != 0) 0.7071f else 1f
        return Pos(
            (pos.x + dirX * dist * scale).coerceIn(marginPx, (width - marginPx).coerceAtLeast(marginPx)),
            (pos.y + dirY * dist * scale).coerceIn(marginPx, (height - marginPx).coerceAtLeast(marginPx)),
        )
    }

    /** Edge-scroll delta (px) when pushing the cursor against the
     *  top/bottom edge: lets the pointer scroll the page (server
     *  chips, episode list) without leaving pointer mode. */
    fun edgeScrollPx(pos: Pos, dirY: Int, height: Int, density: Float): Int {
        if (height <= 0 || dirY == 0) return 0
        val edge = 28f * density
        val atEdge = (dirY < 0 && pos.y <= edge) || (dirY > 0 && pos.y >= height - edge)
        return if (atEdge) (dirY * 14f * density).toInt() else 0
    }
}
