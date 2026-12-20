package ro.ibaciu.player

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Toast
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Native wrapper for the rss-generator player page.
 *
 * Why native: media servers refuse playback in a sandboxed iframe and
 * the web page cannot block popups/ads inside a cross-origin embed.
 * In a WebView we control the whole stack:
 *  - strict popup blocker: multiple windows off, JS cannot open
 *    windows automatically, onCreateWindow always refused;
 *  - redirect guard: main-frame navigation away from the player /
 *    embed / known-metadata hosts is blocked unless it came from a
 *    real user tap on an external link (then it opens in the browser);
 *  - ad/tracker domain blocking in shouldInterceptRequest
 *    (see AdBlocker), embed servers allowlisted.
 */
class MainActivity : Activity() {

    private lateinit var webView: WebView
    private lateinit var progress: ProgressBar
    private lateinit var toolbar: HorizontalScrollView
    private var isTv: Boolean = false
    private var lastProgress: Int = -1
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var prefs: SharedPreferences
    @Volatile private var blocker: AdBlocker? = null
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private val adBlockEnabled: Boolean get() = prefs.getBoolean(KEY_ADBLOCK, true)
    private val popupBlockEnabled: Boolean get() = prefs.getBoolean(KEY_POPUPS, true)

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("player", MODE_PRIVATE)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        isTv = isTelevision()
        val root = FrameLayout(this).apply { setBackgroundColor(CAT_BASE) }
        webView = WebView(this).apply {
            setBackgroundColor(CAT_BASE)
            isFocusable = true
            isFocusableInTouchMode = true
            // Hardware-accelerated window (manifest) + no extra layer:
            // a hardware layer on the WebView itself forces an offscreen
            // buffer the video has to composite through on TV GPUs.
            setLayerType(View.LAYER_TYPE_NONE, null)
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            // Renderer is the video: never let Android deprioritise /
            // waive it when the embed thinks it is not visible.
            setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        }
        toolbar = buildToolbar()
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = 100
            visibility = View.GONE
        }
        root.addView(webView, FrameLayout.LayoutParams(-1, -1))
        root.addView(progress, FrameLayout.LayoutParams(-1, dp(3)))
        root.addView(
            toolbar,
            FrameLayout.LayoutParams(-1, -2).apply {
                gravity = android.view.Gravity.TOP
            },
        )
        setContentView(root)

        with(webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            cacheMode = WebSettings.LOAD_DEFAULT
            // Pre-raster offscreen content: smoother D-pad scrolling,
            // no first-paint stall when focus moves.
            offscreenPreRaster = true
            textZoom = 100
            // Strict popup blocker (the point of this app):
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            // Player + embeds need cookies/storage of their own.
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            if (isTv) {
                // TV: no phone viewport scaling / zoom machinery.
                // Overview+wide-viewport renders a ~980px layout
                // scaled to 1080p — extra raster work per frame.
                loadWithOverviewMode = false
                useWideViewPort = false
                builtInZoomControls = false
                userAgentString = PerfPolicy.tvUserAgent(userAgentString)
            } else {
                loadWithOverviewMode = true
                useWideViewPort = true
                builtInZoomControls = true
                userAgentString = userAgentString.replace("; wv", "")
            }
            displayZoomControls = false
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        webView.webViewClient = PlayerClient()
        webView.webChromeClient = PlayerChrome()

        loadBlockerAsync()
        maybeUpdateFilters()

        val startUrl = intent?.data?.toString()?.takeIf { isPlayerUrl(it) } ?: PLAYER_URL
        if (savedInstanceState == null) webView.loadUrl(startUrl)
        else webView.restoreState(savedInstanceState)
        webView.requestFocus()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.data?.toString()?.takeIf { isPlayerUrl(it) }?.let { webView.loadUrl(it) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    override fun onPause() {
        webView.onPause(); webView.pauseTimers(); super.onPause()
    }
    override fun onResume() {
        webView.resumeTimers(); webView.onResume(); super.onResume()
    }
    override fun onDestroy() { webView.destroy(); super.onDestroy() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            customView != null -> exitFullscreen()
            toolbar.visibility == View.VISIBLE -> hideToolbar(refocusVideo = true)
            // Focus trap escape: once media loads, D-pad focus lives
            // inside the cross-origin iframe and the page cannot be
            // navigated out of. First BACK surfaces the native
            // toolbar instead of leaving; history-back is a toolbar
            // button. (On the phone this only triggers on TV-style
            // BACK with the player page showing; elsewhere normal.)
            isTv && isPlayerUrl(webView.url ?: "") -> showToolbar()
            webView.canGoBack() -> webView.goBack()
            else -> super.onBackPressed()
        }
    }

    /**
     * Intercept remote keys BEFORE the WebView/iframe sees them.
     * dispatchKeyEvent runs ahead of the focused view, so MENU/BACK
     * work even when focus is trapped inside the embed iframe —
     * onKeyDown in the Activity never fires in that state, which is
     * exactly the trap Ionut hit on the Fire TV Stick.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_MENU -> {
                    if (toolbar.visibility == View.VISIBLE) {
                        hideToolbar(refocusVideo = true)
                    } else showToolbar()
                    return true
                }
                KeyEvent.KEYCODE_BACK -> {
                    // Let onBackPressed logic decide, but do not let
                    // the iframe swallow the key first.
                    onBackPressed()
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun isTelevision(): Boolean {
        val uiMode = (getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)
            ?.currentModeType
        return uiMode == Configuration.UI_MODE_TYPE_TELEVISION ||
            packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    }

    // ------------------------------------------------------------------
    // Native remote toolbar (focus-escape hatch)
    // ------------------------------------------------------------------

    private fun buildToolbar(): HorizontalScrollView {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(CAT_MANTLE)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        fun add(label: String, action: () -> Unit) {
            bar.addView(Button(this).apply {
                text = label
                isFocusable = true
                setOnClickListener { action() }
            })
        }
        // Re-enter the video deliberately: hide bar, focus iframe.
        add("▶ Video") { hideToolbar(refocusVideo = true) }
        add("Next server") { clickInPage("nextServer") }
        add("Servers") {
            hideToolbar(refocusVideo = false)
            webView.requestFocus()
            webView.evaluateJavascript(
                "(function(){var b=document.querySelector(" +
                    "'.server-btn[aria-pressed=\"true\"]')||" +
                    "document.querySelector('.server-btn');" +
                    "if(b){b.focus();b.scrollIntoView({block:'center'});}})();",
                null,
            )
        }
        add("Open embed") { clickInPage("openInNewWindow") }
        add("◀ Ep") { clickInPage("prevEpisode") }
        add("Ep ▶") { clickInPage("nextEpisode") }
        add("Back") {
            hideToolbar(refocusVideo = false)
            if (webView.canGoBack()) webView.goBack()
        }
        add("Options") { hideToolbar(refocusVideo = false); showOptions() }
        add("✕ Close") { hideToolbar(refocusVideo = true) }
        return HorizontalScrollView(this).apply {
            visibility = View.GONE
            isHorizontalScrollBarEnabled = false
            addView(bar)
        }
    }

    private fun clickInPage(elementId: String) {
        hideToolbar(refocusVideo = false)
        webView.requestFocus()
        webView.evaluateJavascript(
            "(function(){var e=document.getElementById('$elementId');" +
                "if(e)e.click();})();",
            null,
        )
    }

    private fun showToolbar() {
        // Blur whatever the iframe/page has focused, then take native
        // focus so the D-pad drives the toolbar, not the embed.
        webView.evaluateJavascript(
            "(function(){if(document.activeElement)document.activeElement.blur();" +
                "var f=document.getElementById('player');" +
                "if(f){try{f.contentWindow.blur();}catch(e){}}})();",
            null,
        )
        toolbar.visibility = View.VISIBLE
        toolbar.getChildAt(0)?.let { bar ->
            (bar as? ViewGroup)?.getChildAt(0)?.requestFocus()
        }
    }

    private fun hideToolbar(refocusVideo: Boolean) {
        toolbar.visibility = View.GONE
        webView.requestFocus()
        if (refocusVideo) {
            webView.evaluateJavascript(
                "(function(){var f=document.getElementById('player');" +
                    "if(f)f.focus();})();",
                null,
            )
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, 1, 0, "Options")
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        showOptions(); return true
    }

    // ------------------------------------------------------------------
    // WebView clients
    // ------------------------------------------------------------------

    private inner class PlayerClient : WebViewClient() {

        override fun shouldInterceptRequest(
            view: WebView, request: WebResourceRequest,
        ): WebResourceResponse? {
            if (!adBlockEnabled) return null
            // Never intercept the main document itself.
            if (request.isForMainFrame) return null
            // Playback hot path: HLS/DASH manifests+segments and
            // range requests bypass matching entirely — no URL
            // stringification, no URI re-parse, no set walks per
            // video chunk (the Fire TV sluggishness suspect).
            val uri = request.url
            if (PerfPolicy.isMediaPath(uri.path ?: "")) return null
            if (request.requestHeaders?.containsKey("Range") == true) return null
            return if (blocker?.isBlockedHost(uri.host) == true) {
                emptyResponse()
            } else null
        }

        override fun shouldOverrideUrlLoading(
            view: WebView, request: WebResourceRequest,
        ): Boolean {
            val url = request.url.toString()
            // NOTE: the adblock allowlist must not double as the
            // navigation allowlist — IMDb/TMDb are allowlisted for
            // subresources but render blank inside a WebView, so
            // main-frame taps on them go to the browser (NavPolicy).
            return when (NavPolicy.decide(
                url, request.isForMainFrame, request.hasGesture(), popupBlockEnabled,
            )) {
                NavPolicy.Decision.LOAD_IN_APP -> false
                NavPolicy.Decision.OPEN_EXTERNAL -> { openExternal(url); true }
                NavPolicy.Decision.BLOCK -> true
            }
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            progress.visibility = View.VISIBLE
        }

        override fun onPageFinished(view: WebView, url: String) {
            progress.visibility = View.GONE
            // Belt and braces on the player page itself: neutralise
            // window.open so embed scripts in the top frame cannot
            // spawn anything even if a future WebView relaxes defaults.
            if (isPlayerUrl(url)) {
                // In-app page adjustments:
                // - Hide Setup: it links Greasemonkey/uBO Lite/a
                //   userscript for desktop browsers; the app has
                //   ad/popup blocking built in and no userscripts.
                // - Strip target=_blank (capture-phase, so dynamically
                //   added links count too): with multiple windows off
                //   a _blank tap can land on a blank page; same-frame
                //   navigation lets NavPolicy route IMDb/TMDb/trailer
                //   to the browser and embeds top-level in-app.
                // - Neutralise window.open (strict popup blocker).
                val tvCss = if (isTv) {
                    // TV GPUs choke on transitions/blur over video.
                    "*{animation:none!important;transition:none!important;" +
                        "backdrop-filter:none!important;scroll-behavior:auto!important}"
                } else ""
                val script = """
                    (function(){
                      if(window.__rssPlayerInjected)return;
                      window.__rssPlayerInjected=true;
                      var s=document.createElement('style');
                      s.textContent='.setup-box{display:none!important}$tvCss';
                      document.head.appendChild(s);
                      document.addEventListener('click',function(e){
                        var a=e.target.closest&&e.target.closest('a[target="_blank"]');
                        if(a)a.removeAttribute('target');
                      },{capture:true,passive:true});
                      ${if (popupBlockEnabled) "window.open=function(){return null;};" else ""}
                    })();
                """.trimIndent()
                view.evaluateJavascript(script, null)
            }
        }
    }

    private inner class PlayerChrome : WebChromeClient() {
        // Strict popup blocker: every window.open / target=_blank from
        // page or embed script is refused. ("Open in new window" in
        // the player is a normal link; with multiple windows off it
        // navigates the same view and the redirect guard routes
        // external hosts to the browser on a real tap.)
        override fun onCreateWindow(
            view: WebView, isDialog: Boolean, isUserGesture: Boolean,
            resultMsg: android.os.Message,
        ): Boolean = !popupBlockEnabled && super.onCreateWindow(view, isDialog, isUserGesture, resultMsg)

        override fun onProgressChanged(view: WebView, newProgress: Int) {
            // Throttle: this fires constantly during embed load and
            // each update invalidates layout over the video.
            if (newProgress == lastProgress) return
            if (newProgress in 1..99 && kotlin.math.abs(newProgress - lastProgress) < 5) return
            lastProgress = newProgress
            progress.progress = newProgress
            progress.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
        }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            if (customView != null) { callback.onCustomViewHidden(); return }
            customView = view
            customViewCallback = callback
            toolbar.visibility = View.GONE
            progress.visibility = View.GONE
            (window.decorView as FrameLayout).addView(
                view, FrameLayout.LayoutParams(-1, -1),
            )
            webView.visibility = View.GONE
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }

        override fun onHideCustomView() = exitFullscreen()
    }

    private fun exitFullscreen() {
        customView?.let { (window.decorView as FrameLayout).removeView(it) }
        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        webView.visibility = View.VISIBLE
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
    }

    // ------------------------------------------------------------------
    // Options / filter lists
    // ------------------------------------------------------------------

    private fun showOptions() {
        val blocked = blocker?.blockedCount ?: 0
        val items = arrayOf(
            "Remote toolbar (MENU / BACK)",
            "Ad blocking: ${if (adBlockEnabled) "ON" else "OFF"} ($blocked blocked this session)",
            "Popup blocker (strict): ${if (popupBlockEnabled) "ON" else "OFF"}",
            "Reload player",
            "Update filter lists now",
            "Clear cookies & site data",
            "Open player in browser",
        )
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Player options")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showToolbar()
                    1 -> { prefs.edit().putBoolean(KEY_ADBLOCK, !adBlockEnabled).apply(); recreateSoft() }
                    2 -> { prefs.edit().putBoolean(KEY_POPUPS, !popupBlockEnabled).apply(); recreateSoft() }
                    3 -> webView.reload()
                    4 -> updateFilters(force = true)
                    5 -> {
                        CookieManager.getInstance().removeAllCookies(null)
                        webView.clearCache(true); webView.clearHistory()
                        Toast.makeText(this, "Cleared", Toast.LENGTH_SHORT).show()
                        webView.loadUrl(PLAYER_URL)
                    }
                    6 -> openExternal(webView.url ?: PLAYER_URL)
                }
            }
            .show()
    }

    private fun recreateSoft() {
        Toast.makeText(this, "Applies on reload", Toast.LENGTH_SHORT).show()
        webView.reload()
    }

    private fun loadBlockerAsync() {
        Thread {
            val cached = File(filesDir, FILTER_CACHE)
            val domains = HashSet<String>(131072)
            if (cached.exists() && cached.length() > 0) {
                cached.forEachLine { if (it.isNotEmpty()) domains.add(it) }
            } else {
                assets.open("blocked_domains.txt").bufferedReader().useLines { lines ->
                    lines.forEach { if (it.isNotEmpty()) domains.add(it) }
                }
            }
            blocker = AdBlocker(domains)
        }.start()
    }

    private fun maybeUpdateFilters() {
        val last = prefs.getLong(KEY_FILTER_UPDATED, 0)
        if (last <= 0L) {
            // First launch: bundled lists are fresh. Stamp now so the
            // weekly refresh does not download+parse ~100k rules in
            // competition with the first playback (Fire TV CPU).
            prefs.edit().putLong(KEY_FILTER_UPDATED, System.currentTimeMillis()).apply()
            return
        }
        val delay = PerfPolicy.filterRefreshDelayMs(
            last, System.currentTimeMillis(), FILTER_MAX_AGE_MS,
        )
        if (delay >= 0) {
            mainHandler.postDelayed({ updateFilters(force = false) }, delay)
        }
    }

    /** Refresh blocked domains from EasyList + EasyPrivacy (weekly). */
    private fun updateFilters(force: Boolean) {
        Thread {
            try {
                val domains = HashSet<String>()
                for (listUrl in FILTER_URLS) {
                    val conn = URL(listUrl).openConnection() as HttpURLConnection
                    conn.connectTimeout = 15_000
                    conn.readTimeout = 30_000
                    conn.setRequestProperty("User-Agent", "rss-player-app")
                    conn.inputStream.bufferedReader().use { reader ->
                        domains.addAll(AdBlocker.parseFilterList(reader.readText()))
                    }
                }
                // Curated popup networks + never block allowlisted hosts.
                domains.addAll(CURATED_POPUP_DOMAINS)
                domains.removeAll { d ->
                    AdBlocker.DEFAULT_ALLOWLIST.any { d == it || d.endsWith(".$it") }
                }
                if (domains.size > 10_000) {
                    File(filesDir, FILTER_CACHE).writeText(domains.sorted().joinToString("\n"))
                    prefs.edit().putLong(KEY_FILTER_UPDATED, System.currentTimeMillis()).apply()
                    blocker = AdBlocker(domains)
                    if (force) runOnUiThread {
                        Toast.makeText(
                            this, "Filter lists updated (${domains.size} domains)",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            } catch (e: Exception) {
                if (force) runOnUiThread {
                    Toast.makeText(this, "Filter update failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    // ------------------------------------------------------------------

    private fun openExternal(url: String) {
        try {
            val intent = if (url.startsWith("intent:")) {
                Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
            } else {
                Intent(Intent.ACTION_VIEW, Uri.parse(url))
            }
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "No app found for this link", Toast.LENGTH_SHORT).show()
        }
    }

    private fun isPlayerUrl(url: String): Boolean =
        url.startsWith(PLAYER_URL) || url.startsWith(PLAYER_URL.removeSuffix("/"))

    private fun emptyResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val PLAYER_URL = "https://ibaciu6.github.io/rss-generator/player/"
        private const val KEY_ADBLOCK = "adblock"
        private const val KEY_POPUPS = "popups"
        private const val KEY_FILTER_UPDATED = "filter_updated"
        private const val FILTER_CACHE = "blocked_domains_cache.txt"
        private const val FILTER_MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000
        private val CAT_BASE: Int = Color.rgb(0x1e, 0x1e, 0x2e) // Catppuccin Mocha base
        private val CAT_MANTLE: Int = Color.rgb(0x18, 0x18, 0x25) // Catppuccin Mocha mantle
        private val FILTER_URLS = listOf(
            "https://easylist-downloads.adblockplus.org/easylist.txt",
            "https://easylist-downloads.adblockplus.org/easyprivacy.txt",
        )
        private val CURATED_POPUP_DOMAINS = setOf(
            "popads.net", "popcash.net", "propellerads.com", "adsterra.com",
            "exoclick.com", "exosrv.com", "juicyads.com", "hilltopads.net",
            "admaven.com", "monetag.com", "onclickads.net", "clickadu.com",
            "adcash.com", "tsyndicate.com", "trafficjunky.net", "plugrush.com",
            "popmyads.com", "clickadilla.com", "evadav.com", "rollerads.com",
        )
    }
}
