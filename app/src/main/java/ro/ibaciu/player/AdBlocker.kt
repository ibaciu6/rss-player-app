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

/**
 * Navigation / popup policy, kept pure for unit tests.
 *
 * Modelled on the *behaviour* of Popup Blocker (strict)
 * (schomery/popup-blocker, MPL-2.0 — no code copied): deny by
 * default at request time, covering window.open, a[target=_blank]
 * and form submission. The extension injects into every frame;
 * a WebView cannot inject into a cross-origin embed iframe, so
 * the equivalent enforcement here is native:
 *  - onCreateWindow refused + multiple windows off (window.open,
 *    target=_blank, form target=_blank from any frame);
 *  - this policy for navigations: a click inside the embed
 *    (VidFast overlay trap) still counts as a "user gesture" in
 *    WebView, so gesture alone must never authorise leaving to
 *    an unknown host — only the player, embed servers and the
 *    known metadata hosts (IMDb/TMDb/trailer) may be reached,
 *    everything else is a popup/popunder and dies here;
 *  - subframe: embed loading (no gesture, redirects, nested
 *    players) passes, but a gesture navigation of the iframe
 *    itself to an unknown host is a click-hijack anchor and is
 *    blocked; known ad/popup domains are blocked as documents.
 */
object NavPolicy {
    enum class Decision { LOAD_IN_APP, OPEN_EXTERNAL, BLOCK }

    const val PLAYER_URL = "https://ibaciu6.github.io/rss-generator/player/"
    const val FEEDS_INDEX_URL = "https://ibaciu6.github.io/rss-generator/"
    const val READER_PAGE_URL = "https://ibaciu6.github.io/rss-generator/reader.html"
    const val READER_PACKAGE = "ro.ibaciu.reader"

    fun isPlayerUrl(url: String): Boolean =
        url.startsWith(PLAYER_URL) || url.startsWith(PLAYER_URL.removeSuffix("/"))

    /** Exact feeds index (the player page's back-to-feeds link,
     *  href="../"), with or without index.html / query / fragment. */
    fun isFeedsIndexUrl(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#')
        return path == FEEDS_INDEX_URL ||
            path == FEEDS_INDEX_URL.removeSuffix("/") ||
            path == FEEDS_INDEX_URL + "index.html"
    }

    fun isReaderPageUrl(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#')
        return path == READER_PAGE_URL
    }

    /** Back-to-feeds tap: main-frame navigation to the feeds index
     *  while the player page is on top. The current-page guard means
     *  an embed top-level redirect to the same URL still dies in
     *  [decide]; only the real back button triggers the reader app. */
    fun isBackToFeedsNavigation(targetUrl: String, currentUrl: String): Boolean =
        isFeedsIndexUrl(targetUrl) && isPlayerUrl(currentUrl)

    /** From the web fallback index, its reader link loads in-app. */
    fun isReaderLinkFromIndex(targetUrl: String, currentUrl: String): Boolean =
        isReaderPageUrl(targetUrl) && isFeedsIndexUrl(currentUrl)

    fun decide(
        url: String,
        isMainFrame: Boolean,
        hasGesture: Boolean,
        popupBlockEnabled: Boolean,
        isRedirect: Boolean = false,
        isBlockedHost: Boolean = false,
    ): Decision {
        if (isPlayerUrl(url)) return Decision.LOAD_IN_APP
        val scheme = url.substringBefore(':', "").lowercase()
        if (scheme == "about" || scheme == "blob" || scheme == "data") {
            return Decision.LOAD_IN_APP
        }
        if (scheme == "javascript" || scheme == "file" || scheme == "content") {
            return Decision.BLOCK
        }
        val host = AdBlocker.hostOf(url)
        if (!isMainFrame) {
            // Subframe (embed iframe and its children).
            if (!popupBlockEnabled) return Decision.LOAD_IN_APP
            if (scheme != "http" && scheme != "https") return Decision.BLOCK
            if (host == null) return Decision.BLOCK
            if (isBlockedHost) return Decision.BLOCK
            val known = AdBlocker.hostMatches(host, AdBlocker.EMBED_HOSTS) ||
                AdBlocker.hostMatches(host, AdBlocker.DEFAULT_ALLOWLIST)
            // Gesture + unknown host + not a server redirect =
            // click-hijack anchor navigating the iframe to an ad.
            // Server/episode switches set the iframe src to an
            // embed host (known), embed-internal loading has no
            // gesture, CDN hops are redirects — all still pass.
            if (hasGesture && !isRedirect && !known) return Decision.BLOCK
            return Decision.LOAD_IN_APP
        }
        // Main frame.
        if (scheme != "http" && scheme != "https") {
            // intent:/market: from an embed click trap must not
            // launch other apps; only plain contact schemes from
            // a real tap leave the app.
            val contact = scheme == "mailto" || scheme == "tel" || scheme == "sms"
            return if (contact && (hasGesture || !popupBlockEnabled)) {
                Decision.OPEN_EXTERNAL
            } else if (!popupBlockEnabled && hasGesture) {
                Decision.OPEN_EXTERNAL
            } else Decision.BLOCK
        }
        if (host == null) return Decision.BLOCK
        if (popupBlockEnabled && isBlockedHost) return Decision.BLOCK
        val userInitiated = hasGesture || !popupBlockEnabled
        if (AdBlocker.hostMatches(host, AdBlocker.EMBED_HOSTS)) {
            // "Open in new window" tap loads the embed top-level in
            // the app (adblock still applies, BACK returns). A
            // script-driven top navigation to an embed is a redirect.
            return if (userInitiated) Decision.LOAD_IN_APP else Decision.BLOCK
        }
        if (AdBlocker.hostMatches(host, AdBlocker.EXTERNAL_HOSTS)) {
            // Metadata links (IMDb/TMDb/trailer/EpGuides): real tap
            // -> browser, script redirect -> die.
            return if (userInitiated) Decision.OPEN_EXTERNAL else Decision.BLOCK
        }
        // Unknown external host. With the strict blocker on this is
        // a popup/popunder even when a click supplied the gesture
        // (VidFast overlay trap) — deny by default, like the
        // extension. Blocker off: old behaviour, tap opens browser.
        return if (!popupBlockEnabled && hasGesture) {
            Decision.OPEN_EXTERNAL
        } else Decision.BLOCK
    }
}

/**
 * Top-frame injection mirroring the extension's three methods
 * (own implementation): neutralise window.open so it cannot be
 * restored, strip target=_blank/_top/_parent from anchors, and
 * stop forms submitting into a new/top window. Cross-origin
 * embed frames cannot be injected; NavPolicy + onCreateWindow
 * cover those natively.
 */
object PopupScript {
    fun script(tvCss: String, popupBlockEnabled: Boolean): String {
        val block = if (popupBlockEnabled) """
                      try{Object.defineProperty(window,'open',
                        {value:function(){return null;},writable:false,configurable:false});}
                      catch(e){window.open=function(){return null;};}
                      document.addEventListener('submit',function(e){
                        var f=e.target;
                        if(f&&f.target&&f.target!=='_self'){f.removeAttribute('target');}
                      },{capture:true});
        """.trimIndent() else ""
        return """
                    (function(){
                      if(window.__rssPlayerInjected)return;
                      window.__rssPlayerInjected=true;
                      var s=document.createElement('style');
                      s.textContent='.setup-box{display:none!important}$tvCss';
                      document.head.appendChild(s);
                      document.addEventListener('click',function(e){
                        var a=e.target.closest&&e.target.closest(
                          'a[target="_blank"],a[target="_top"],a[target="_parent"]');
                        if(a)a.removeAttribute('target');
                      },{capture:true,passive:true});
                      $block
                    })();
                """.trimIndent()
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

/**
 * Fire TV remote media keys -> playback commands.
 *
 * The embed iframe is cross-origin, so the page JS cannot reach its
 * <video> and D-pad focus cannot reach its buttons. Media keys are
 * the exception: dispatched natively into the WebView, Chromium
 * routes them to the playing media session / focused frame, so
 * play/pause and seek work inside the embed without the pointer.
 * MainActivity layers this: JS first (same-origin <video> if any),
 * native key dispatch only when JS found no video, so a press can
 * never toggle twice.
 *
 * Keycodes are android.view.KeyEvent values, duplicated as ints so
 * this policy stays plain-JVM testable.
 */
object MediaKeyPolicy {
    const val KEY_MEDIA_PLAY_PAUSE = 85
    const val KEY_MEDIA_STOP = 86
    const val KEY_MEDIA_NEXT = 87
    const val KEY_MEDIA_PREVIOUS = 88
    const val KEY_MEDIA_REWIND = 89
    const val KEY_MEDIA_FAST_FORWARD = 90
    const val KEY_MEDIA_PLAY = 126
    const val KEY_MEDIA_PAUSE = 127

    enum class Action { TOGGLE, PLAY, PAUSE, SEEK }

    data class Command(val action: Action, val seekSeconds: Int = 0) {
        val label: String
            get() = when (action) {
                Action.TOGGLE -> "⏯ Play/Pause"
                Action.PLAY -> "▶ Play"
                Action.PAUSE -> "⏸ Pause"
                Action.SEEK ->
                    if (seekSeconds >= 0) "⏩ +${seekSeconds}s"
                    else "⏪ ${seekSeconds}s"
            }
    }

    fun isMediaKey(keyCode: Int): Boolean = keyCode in setOf(
        KEY_MEDIA_PLAY_PAUSE, KEY_MEDIA_STOP, KEY_MEDIA_NEXT,
        KEY_MEDIA_PREVIOUS, KEY_MEDIA_REWIND, KEY_MEDIA_FAST_FORWARD,
        KEY_MEDIA_PLAY, KEY_MEDIA_PAUSE,
    )

    /**
     * Command for one ACTION_DOWN, or null to consume without acting
     * (key repeats we throttle). FF/RW: tap = 10s; holding escalates
     * every 5 repeats (20s, 30s, ... capped 60s per step) so a long
     * hold crosses a film quickly without one tap overshooting.
     * NEXT/PREVIOUS jump a minute. Play/pause ignore repeats.
     */
    fun commandFor(keyCode: Int, repeatCount: Int): Command? =
        when (keyCode) {
            KEY_MEDIA_PLAY_PAUSE ->
                if (repeatCount == 0) Command(Action.TOGGLE) else null
            KEY_MEDIA_PLAY ->
                if (repeatCount == 0) Command(Action.PLAY) else null
            KEY_MEDIA_PAUSE, KEY_MEDIA_STOP ->
                if (repeatCount == 0) Command(Action.PAUSE) else null
            KEY_MEDIA_FAST_FORWARD, KEY_MEDIA_REWIND -> {
                val dir = if (keyCode == KEY_MEDIA_FAST_FORWARD) 1 else -1
                when {
                    repeatCount == 0 -> Command(Action.SEEK, dir * 10)
                    repeatCount % 5 == 0 -> Command(
                        Action.SEEK,
                        dir * minOf(10 + repeatCount / 5 * 10, 60),
                    )
                    else -> null
                }
            }
            KEY_MEDIA_NEXT ->
                if (repeatCount == 0) Command(Action.SEEK, 60) else null
            KEY_MEDIA_PREVIOUS ->
                if (repeatCount == 0) Command(Action.SEEK, -60) else null
            else -> null
        }

    /**
     * Native key dispatches that realise [command] in the embed:
     * (keyCode, times). Seek is sent as repeated FF/RW presses
     * (Chromium's media-session seek step is 10s), so an escalated
     * +30s hold step really moves 30s; NEXT/PREVIOUS become 6x
     * FF/RW rather than track-skip, which embeds may map elsewhere.
     */
    fun nativeDispatch(command: Command): Pair<Int, Int> = when (command.action) {
        Action.TOGGLE -> KEY_MEDIA_PLAY_PAUSE to 1
        Action.PLAY -> KEY_MEDIA_PLAY to 1
        Action.PAUSE -> KEY_MEDIA_PAUSE to 1
        Action.SEEK ->
            (if (command.seekSeconds >= 0) KEY_MEDIA_FAST_FORWARD
             else KEY_MEDIA_REWIND) to
                maxOf(1, kotlin.math.abs(command.seekSeconds) / 10)
    }

    /**
     * JS layer: act on any same-origin <video> (top page or a
     * same-origin iframe) and return 'video'; otherwise dispatch
     * the keyboard equivalents embed players commonly listen for
     * (space / arrows / media keys) on the focused element and
     * return 'keys', signalling MainActivity to also dispatch the
     * native media key into the WebView for the cross-origin case.
     */
    fun scriptFor(command: Command): String {
        val key = when (command.action) {
            Action.TOGGLE -> " "
            Action.PLAY -> "MediaPlay"
            Action.PAUSE -> "MediaPause"
            Action.SEEK -> if (command.seekSeconds >= 0) "ArrowRight" else "ArrowLeft"
        }
        return """
            (function(){
              var action='${command.action.name}', secs=${command.seekSeconds};
              var vids=[].slice.call(document.querySelectorAll('video'));
              var f=document.getElementById('player')||document.querySelector('iframe');
              try{
                if(f&&f.contentDocument)
                  vids=vids.concat([].slice.call(f.contentDocument.querySelectorAll('video')));
              }catch(e){}
              if(vids.length){
                vids.forEach(function(v){
                  if(action==='TOGGLE'){v.paused?v.play():v.pause();}
                  else if(action==='PLAY'){v.play();}
                  else if(action==='PAUSE'){v.pause();}
                  else if(action==='SEEK'){
                    var t=v.currentTime+secs;
                    if(isFinite(v.duration))t=Math.min(t,Math.max(0,v.duration-1));
                    v.currentTime=Math.max(0,t);
                  }
                });
                return 'video';
              }
              var key='$key';
              [document.activeElement,document.body,document].forEach(function(el){
                if(!el||!el.dispatchEvent)return;
                ['keydown','keyup'].forEach(function(type){
                  el.dispatchEvent(new KeyboardEvent(type,
                    {key:key,code:key===' '?'Space':key,bubbles:true,cancelable:true}));
                });
              });
              return 'keys';
            })();
        """.trimIndent()
    }
}

/**
 * Screen orientation for HTML5 fullscreen + manual Rotate.
 *
 * Embed fullscreen (onShowCustomView) previously kept whatever
 * orientation the phone was in, so with auto-rotate off / portrait
 * lock the video stayed letterboxed in portrait. Fullscreen now
 * forces sensor-landscape (both landscape directions, ignoring the
 * portrait lock) and exit restores the orientation requested
 * before fullscreen, so a manual Rotate choice survives.
 * Fire TV is already landscape: never touch its orientation.
 *
 * Values are android.content.pm.ActivityInfo constants, duplicated
 * as ints so this policy stays plain-JVM testable.
 */
object OrientationPolicy {
    const val UNSPECIFIED = -1 // SCREEN_ORIENTATION_UNSPECIFIED
    const val SENSOR_LANDSCAPE = 6 // SCREEN_ORIENTATION_SENSOR_LANDSCAPE

    /** Orientation to request when embed fullscreen starts. */
    fun fullscreen(isTv: Boolean, currentRequested: Int): Int =
        if (isTv) currentRequested else SENSOR_LANDSCAPE

    /** Orientation to restore when fullscreen exits. */
    fun restore(isTv: Boolean, beforeFullscreen: Int?): Int =
        if (isTv) UNSPECIFIED else beforeFullscreen ?: UNSPECIFIED

    /**
     * Manual Rotate toggle (Options), for embeds whose CSS-only
     * "fullscreen" never fires onShowCustomView: portrait ->
     * sensor-landscape; landscape -> unspecified (back to the
     * system auto-rotate / portrait-lock preference). Null on TV.
     */
    fun manualToggle(isTv: Boolean, isLandscapeNow: Boolean): Int? = when {
        isTv -> null
        isLandscapeNow -> UNSPECIFIED
        else -> SENSOR_LANDSCAPE
    }
}
