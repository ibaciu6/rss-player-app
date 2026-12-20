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

    fun isBlocked(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val host = hostOf(url) ?: return false
        if (matchesSuffix(host, allowlist)) return false
        if (matchesSuffix(host, blockedDomains)) {
            blockedCount++
            return true
        }
        return false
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

        fun hostMatches(host: String, domains: Set<String>): Boolean =
            domains.any { host == it || host.endsWith(".$it") }

        /** Extract `||domain^` rules from an EasyList-format list. */
        fun parseFilterList(text: String): Set<String> {
            val out = HashSet<String>()
            val rule = Regex("""^\|\|([a-z0-9][a-z0-9.-]*\.[a-z]{2,})\^""", RegexOption.IGNORE_CASE)
            for (line in text.lineSequence()) {
                val m = rule.find(line.trim()) ?: continue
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
