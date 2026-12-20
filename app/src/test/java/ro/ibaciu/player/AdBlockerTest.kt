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

    if (failures > 0) {
        println("$failures FAILURES")
        kotlin.system.exitProcess(1)
    }
    println("ALL TESTS PASSED")
}
