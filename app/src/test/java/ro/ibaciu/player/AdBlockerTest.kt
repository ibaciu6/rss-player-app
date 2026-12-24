package ro.ibaciu.player

/** Plain-JVM tests (no JUnit needed): run via tools/run_tests.sh. */
fun main() {
    val blocker = AdBlocker(
        setOf("doubleclick.net", "popads.net", "ads.example.com"),
    )
    var failures = 0
    fun check(name: String, actual: Boolean, expected: Boolean) {
        if (actual != expected) {
            failures++
            println("FAIL: $name expected=$expected actual=$actual")
        } else {
            println("ok: $name")
        }
    }

    check("exact ad domain", blocker.isBlocked("https://doubleclick.net/ad.js"), true)
    check("subdomain of ad domain", blocker.isBlocked("https://stats.g.doubleclick.net/x"), true)
    check("popup network", blocker.isBlocked("https://cdn.popads.net/pop.js"), true)
    check("listed subdomain only", blocker.isBlocked("https://ads.example.com/b.png"), true)
    check("parent of listed subdomain passes", blocker.isBlocked("https://example.com/page"), false)
    check("lookalike suffix passes", blocker.isBlocked("https://notdoubleclick.net/x"), false)
    check("player page never blocked", blocker.isBlocked("https://ibaciu6.github.io/rss-generator/player/"), false)
    check("embed server never blocked", blocker.isBlocked("https://vidfast.vc/movie/550"), false)
    check("embed subdomain never blocked", blocker.isBlocked("https://cdn.vidsrc.to/stream.m3u8"), false)
    check("unknown stream CDN passes", blocker.isBlocked("https://cdn123.streamhost.example/v.m3u8"), false)
    check("null url", blocker.isBlocked(null), false)
    check("garbage url", blocker.isBlocked("not a url"), false)

    val parsed = AdBlocker.parseFilterList(
        """
        [Adblock Plus 2.0]
        ! comment
        ||ads.example.org^
        ||tracker.example.net^${'$'}third-party
        @@||allowed.example.com^
        example.com##.banner
        /regex-ad/
        """.trimIndent(),
    )
    check("filter parse size", parsed.size == 2, true)
    check("filter parse domain", "ads.example.org" in parsed, true)
    check("filter parse exception ignored", "allowed.example.com" in parsed, false)

    // Navigation policy: regression for IMDb blank page (allowlist
    // must not mean "load main frame in WebView").
    fun nav(name: String, url: String, main: Boolean, gesture: Boolean,
            expected: NavPolicy.Decision, popups: Boolean = true) {
        val actual = NavPolicy.decide(url, main, gesture, popups)
        if (actual != expected) {
            failures++; println("FAIL: $name expected=$expected actual=$actual")
        } else println("ok: $name")
    }
    nav("imdb tap opens browser", "https://www.imdb.com/title/tt0137523/", true, true,
        NavPolicy.Decision.OPEN_EXTERNAL)
    nav("tmdb tap opens browser", "https://www.themoviedb.org/movie/550", true, true,
        NavPolicy.Decision.OPEN_EXTERNAL)
    nav("trailer tap opens browser", "https://www.youtube.com/results?search_query=x", true, true,
        NavPolicy.Decision.OPEN_EXTERNAL)
    nav("imdb script redirect blocked", "https://www.imdb.com/title/tt0137523/", true, false,
        NavPolicy.Decision.BLOCK)
    nav("ad redirect blocked", "https://popads.net/landing", true, false,
        NavPolicy.Decision.BLOCK)
    nav("embed iframe loads", "https://vidfast.vc/movie/550", false, false,
        NavPolicy.Decision.LOAD_IN_APP)
    nav("embed subframe redirect loads", "https://cdn.example.net/v.m3u8", false, false,
        NavPolicy.Decision.LOAD_IN_APP)
    nav("open-in-new-window embed tap loads in app", "https://vidfast.vc/movie/550", true, true,
        NavPolicy.Decision.LOAD_IN_APP)
    nav("embed top redirect blocked", "https://vidfast.vc/movie/550", true, false,
        NavPolicy.Decision.BLOCK)
    nav("player loads", "https://ibaciu6.github.io/rss-generator/player/?tmdb=550", true, false,
        NavPolicy.Decision.LOAD_IN_APP)
    nav("popup blocker off allows external", "https://www.imdb.com/title/tt1/", true, false,
        NavPolicy.Decision.OPEN_EXTERNAL, popups = false)
    nav("intent click trap blocked", "intent://scan#Intent;scheme=zxing;end", true, true,
        NavPolicy.Decision.BLOCK)
    // VidFast click-trap patterns: gesture supplied by tapping the
    // embed overlay must not authorise leaving to an ad host.
    nav("vidfast overlay popup blocked despite gesture",
        "https://ads.example.net/landing", true, true, NavPolicy.Decision.BLOCK)
    nav("unknown external blocked despite gesture",
        "https://unknown.example.org/x", true, true, NavPolicy.Decision.BLOCK)
    nav("unknown external allowed when blocker off",
        "https://unknown.example.org/x", true, true,
        NavPolicy.Decision.OPEN_EXTERNAL, popups = false)
    nav("market click trap blocked",
        "market://details?id=com.example", true, true, NavPolicy.Decision.BLOCK)
    nav("iframe click-hijack to ad blocked",
        "https://ads.example.net/pop", false, true, NavPolicy.Decision.BLOCK)
    nav("iframe server switch loads",
        "https://cinesrc.st/embed/550", false, true, NavPolicy.Decision.LOAD_IN_APP)
    check("iframe redirect chain loads",
        NavPolicy.decide("https://cdn.example.net/player", false, true, true,
            isRedirect = true) == NavPolicy.Decision.LOAD_IN_APP, true)
    check("iframe known popup domain blocked",
        NavPolicy.decide("https://popads.net/pop", false, false, true,
            isBlockedHost = true) == NavPolicy.Decision.BLOCK, true)
    check("main known popup domain blocked despite gesture",
        NavPolicy.decide("https://popads.net/pop", true, true, true,
            isBlockedHost = true) == NavPolicy.Decision.BLOCK, true)
    val popupScript = PopupScript.script("", true)
    check("script neutralises window.open",
        popupScript.contains("defineProperty(window,'open'"), true)
    check("script strips _blank/_top/_parent",
        popupScript.contains("a[target=\"_top\"]"), true)
    check("script stops form new-window submit",
        popupScript.contains("addEventListener('submit'"), true)
    check("script respects blocker off",
        PopupScript.script("", false).contains("defineProperty"), false)
    nav("javascript blocked", "javascript:alert(1)", true, true,
        NavPolicy.Decision.BLOCK)

    // Fire TV perf: media fast-path + host cache + refresh deferral.
    check("hls manifest fast-path", PerfPolicy.isMediaPath("https://cdn.x/v.m3u8?tok=1"), true)
    check("hls segment fast-path", PerfPolicy.isMediaPath("/seg-001.ts"), true)
    check("dash segment fast-path", PerfPolicy.isMediaPath("https://cdn.x/chunk.m4s"), true)
    check("mp4 not fast-pathed (ad pre-roll)", PerfPolicy.isMediaPath("https://ads.x/pre.mp4"), false)
    check("script not fast-pathed", PerfPolicy.isMediaPath("https://x/ad.js"), false)
    check("segment on blocked host bypasses", blocker.isBlocked("https://doubleclick.net/v.ts"), false)
    check("mp4 on blocked host still blocked", blocker.isBlocked("https://doubleclick.net/v.mp4"), true)
    check("host check blocked", blocker.isBlockedHost("stats.g.doubleclick.net"), true)
    check("host check cached repeat", blocker.isBlockedHost("stats.g.doubleclick.net"), true)
    check("host check allowlisted", blocker.isBlockedHost("cdn.vidfast.vc"), false)
    check("host check null", blocker.isBlockedHost(null), false)
    check("first launch no filter refresh",
        PerfPolicy.filterRefreshDelayMs(0, 1_000_000, 1000) == -1L, true)
    check("fresh lists no refresh",
        PerfPolicy.filterRefreshDelayMs(999_500, 1_000_000, 1000) == -1L, true)
    check("stale lists refresh delayed",
        PerfPolicy.filterRefreshDelayMs(1, 1_000_000, 1000) == 120_000L, true)
    check("tv UA drops wv+mobile",
        PerfPolicy.tvUserAgent("Mozilla/5.0 (Linux; Android 9; AFT; wv) AppleWebKit Mobile Safari/537")
            .contains("wv") == false, true)
    check("tv UA safari not mobile",
        PerfPolicy.tvUserAgent("x Mobile Safari/537").contains("Mobile"), false)

    // Virtual pointer: acceleration, clamping, diagonal, edge scroll.
    check("pointer starts precise",
        PointerPolicy.speedPxPerSec(0, 2f) < PointerPolicy.speedPxPerSec(1200, 2f), true)
    check("pointer speed caps",
        PointerPolicy.speedPxPerSec(99999, 1f) == PointerPolicy.speedPxPerSec(1200, 1f), true)
    val moved = PointerPolicy.move(PointerPolicy.Pos(500f, 500f), 1, 0, 100, 0, 1920, 1080, 1f, 10f)
    check("pointer moves right slowly at first", moved.x in 520f..535f && moved.y == 500f, true)
    val clamped = PointerPolicy.move(PointerPolicy.Pos(1915f, 5f), 1, -1, 500, 1200, 1920, 1080, 1f, 10f)
    check("pointer clamps to viewport", clamped.x == 1910f && clamped.y == 10f, true)
    val diag = PointerPolicy.move(PointerPolicy.Pos(500f, 500f), 1, 1, 100, 1200, 1920, 1080, 1f, 10f)
    val straight = PointerPolicy.move(PointerPolicy.Pos(500f, 500f), 1, 0, 100, 1200, 1920, 1080, 1f, 10f)
    check("pointer diagonal normalised", diag.x - 500f < straight.x - 500f, true)
    check("edge scroll at bottom",
        PointerPolicy.edgeScrollPx(PointerPolicy.Pos(500f, 1075f), 1, 1080, 1f) > 0, true)
    check("no edge scroll mid-screen",
        PointerPolicy.edgeScrollPx(PointerPolicy.Pos(500f, 500f), 1, 1080, 1f) == 0, true)
    check("no edge scroll wrong direction",
        PointerPolicy.edgeScrollPx(PointerPolicy.Pos(500f, 1075f), -1, 1080, 1f) == 0, true)

    // Media keys (Fire TV remote)
    check("play/pause toggles",
        MediaKeyPolicy.commandFor(MediaKeyPolicy.KEY_MEDIA_PLAY_PAUSE, 0)?.action ==
            MediaKeyPolicy.Action.TOGGLE, true)
    check("play/pause repeat ignored",
        MediaKeyPolicy.commandFor(MediaKeyPolicy.KEY_MEDIA_PLAY_PAUSE, 3) == null, true)
    check("ff tap +10s",
        MediaKeyPolicy.commandFor(MediaKeyPolicy.KEY_MEDIA_FAST_FORWARD, 0)?.seekSeconds == 10, true)
    check("rw tap -10s",
        MediaKeyPolicy.commandFor(MediaKeyPolicy.KEY_MEDIA_REWIND, 0)?.seekSeconds == -10, true)
    check("ff hold repeats throttled",
        MediaKeyPolicy.commandFor(MediaKeyPolicy.KEY_MEDIA_FAST_FORWARD, 2) == null, true)
    check("ff hold escalates",
        MediaKeyPolicy.commandFor(MediaKeyPolicy.KEY_MEDIA_FAST_FORWARD, 5)?.seekSeconds == 20, true)
    check("rw hold escalates capped",
        MediaKeyPolicy.commandFor(MediaKeyPolicy.KEY_MEDIA_REWIND, 50)?.seekSeconds == -60, true)
    check("next jumps +60s",
        MediaKeyPolicy.commandFor(MediaKeyPolicy.KEY_MEDIA_NEXT, 0)?.seekSeconds == 60, true)
    check("previous jumps -60s",
        MediaKeyPolicy.commandFor(MediaKeyPolicy.KEY_MEDIA_PREVIOUS, 0)?.seekSeconds == -60, true)
    check("stop pauses",
        MediaKeyPolicy.commandFor(MediaKeyPolicy.KEY_MEDIA_STOP, 0)?.action ==
            MediaKeyPolicy.Action.PAUSE, true)
    check("dpad is not a media key", MediaKeyPolicy.isMediaKey(19), false)
    check("ff is a media key",
        MediaKeyPolicy.isMediaKey(MediaKeyPolicy.KEY_MEDIA_FAST_FORWARD), true)
    check("seek +30 dispatches 3x FF",
        MediaKeyPolicy.nativeDispatch(
            MediaKeyPolicy.Command(MediaKeyPolicy.Action.SEEK, 30)) ==
            (MediaKeyPolicy.KEY_MEDIA_FAST_FORWARD to 3), true)
    check("seek -60 dispatches 6x RW",
        MediaKeyPolicy.nativeDispatch(
            MediaKeyPolicy.Command(MediaKeyPolicy.Action.SEEK, -60)) ==
            (MediaKeyPolicy.KEY_MEDIA_REWIND to 6), true)
    check("toggle dispatches play/pause once",
        MediaKeyPolicy.nativeDispatch(
            MediaKeyPolicy.Command(MediaKeyPolicy.Action.TOGGLE)) ==
            (MediaKeyPolicy.KEY_MEDIA_PLAY_PAUSE to 1), true)
    check("seek label", MediaKeyPolicy.Command(
        MediaKeyPolicy.Action.SEEK, 10).label == "⏩ +10s", true)
    val seekScript = MediaKeyPolicy.scriptFor(
        MediaKeyPolicy.Command(MediaKeyPolicy.Action.SEEK, -10))
    check("script seeks same-origin video", seekScript.contains("currentTime"), true)
    check("script arrow-left fallback", seekScript.contains("ArrowLeft"), true)
    check("script reports video vs keys",
        seekScript.contains("return 'video'") && seekScript.contains("return 'keys'"), true)
    val toggleScript = MediaKeyPolicy.scriptFor(
        MediaKeyPolicy.Command(MediaKeyPolicy.Action.TOGGLE))
    check("script toggles paused state", toggleScript.contains("v.paused"), true)

    // Orientation: landscape on fullscreen, restore on exit, Rotate
    check("fullscreen forces sensor-landscape",
        OrientationPolicy.fullscreen(false, OrientationPolicy.UNSPECIFIED) ==
            OrientationPolicy.SENSOR_LANDSCAPE, true)
    check("fullscreen landscape on TV untouched",
        OrientationPolicy.fullscreen(true, OrientationPolicy.UNSPECIFIED) ==
            OrientationPolicy.UNSPECIFIED, true)
    check("exit restores pre-fullscreen orientation",
        OrientationPolicy.restore(false, OrientationPolicy.SENSOR_LANDSCAPE) ==
            OrientationPolicy.SENSOR_LANDSCAPE, true)
    check("exit with nothing saved restores unspecified",
        OrientationPolicy.restore(false, null) ==
            OrientationPolicy.UNSPECIFIED, true)
    check("rotate portrait -> landscape",
        OrientationPolicy.manualToggle(false, isLandscapeNow = false) ==
            OrientationPolicy.SENSOR_LANDSCAPE, true)
    check("rotate landscape -> system preference",
        OrientationPolicy.manualToggle(false, isLandscapeNow = true) ==
            OrientationPolicy.UNSPECIFIED, true)
    check("rotate is a no-op on TV",
        OrientationPolicy.manualToggle(true, isLandscapeNow = false) == null, true)

    // Back-to-feeds: open RSS Reader app, web fallback.
    val playerPage = "https://ibaciu6.github.io/rss-generator/player/?tmdb=550"
    check("back to feeds index from player",
        NavPolicy.isBackToFeedsNavigation(
            "https://ibaciu6.github.io/rss-generator/", playerPage), true)
    check("back to feeds index.html from player",
        NavPolicy.isBackToFeedsNavigation(
            "https://ibaciu6.github.io/rss-generator/index.html", playerPage), true)
    check("back to feeds no trailing slash",
        NavPolicy.isBackToFeedsNavigation(
            "https://ibaciu6.github.io/rss-generator", playerPage), true)
    check("embed redirect to index not back button",
        NavPolicy.isBackToFeedsNavigation(
            "https://ibaciu6.github.io/rss-generator/",
            "https://vidfast.vc/movie/550"), false)
    check("player url is not feeds index",
        NavPolicy.isBackToFeedsNavigation(playerPage, playerPage), false)
    check("subpath is not feeds index",
        NavPolicy.isBackToFeedsNavigation(
            "https://ibaciu6.github.io/rss-generator/feeds/x.xml", playerPage), false)
    check("lookalike host is not feeds index",
        NavPolicy.isBackToFeedsNavigation(
            "https://ibaciu6.github.io.evil.example/rss-generator/", playerPage), false)
    check("reader link from fallback index loads",
        NavPolicy.isReaderLinkFromIndex(
            "https://ibaciu6.github.io/rss-generator/reader.html",
            "https://ibaciu6.github.io/rss-generator/"), true)
    check("reader link from embed not allowed",
        NavPolicy.isReaderLinkFromIndex(
            "https://ibaciu6.github.io/rss-generator/reader.html",
            "https://vidfast.vc/movie/550"), false)

    if (failures > 0) {
        println("$failures FAILURES")
        kotlin.system.exitProcess(1)
    }
    println("ALL TESTS PASSED")
}
