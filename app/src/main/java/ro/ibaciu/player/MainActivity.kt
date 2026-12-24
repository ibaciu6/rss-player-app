package ro.ibaciu.player

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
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
import android.widget.TextView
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
    private var blockedPopups: Long = 0
    private var lastPopupToastMs: Long = 0
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var prefs: SharedPreferences
    @Volatile private var blocker: AdBlocker? = null
    private var customView: View? = null
    private lateinit var cursorView: CursorView
    private lateinit var mediaOverlay: TextView
    private lateinit var rootView: FrameLayout
    private var pointerMode = false
    private var cursorPos = PointerPolicy.Pos(0f, 0f)
    private val heldDirs = mutableSetOf<Int>()
    private var holdStartMs = 0L
    private var lastTickMs = 0L
    private var lastHoverMs = 0L
    private var menuDownMs = 0L
    private var menuLongFired = false
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var orientationBeforeFullscreen: Int? = null

    private val adBlockEnabled: Boolean get() = prefs.getBoolean(KEY_ADBLOCK, true)
    private val popupBlockEnabled: Boolean get() = prefs.getBoolean(KEY_POPUPS, true)

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("player", MODE_PRIVATE)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        isTv = isTelevision()
        val root = FrameLayout(this).apply { setBackgroundColor(CAT_BASE) }
        rootView = root
        webView = WebView(this).apply {
            setBackgroundColor(CAT_BASE)
            isFocusable = true
            isFocusableInTouchMode = true
            // No explicit layer type: v1.0.2's LAYER_TYPE_NONE +
            // hardware-accelerated window gave black video (controls
            // and audio fine) on Fire OS — the video surface failed
            // to composite. Platform default is the safe path.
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
        cursorView = CursorView(this).apply { visibility = View.GONE }
        root.addView(
            toolbar,
            FrameLayout.LayoutParams(-1, -2).apply {
                gravity = android.view.Gravity.TOP
            },
        )
        root.addView(cursorView, FrameLayout.LayoutParams(-1, -1))
        // Transient media-key feedback (⏩ +10s etc.): embed controls
        // may not surface on a key press, so confirm natively.
        mediaOverlay = TextView(this).apply {
            visibility = View.GONE
            textSize = 20f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(0xcd, 0xd6, 0xf4))
            setPadding(dp(22), dp(12), dp(22), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(Color.argb(230, 0x18, 0x18, 0x25))
                setStroke(dp(2), Color.rgb(0xcb, 0xa6, 0xf7))
            }
        }
        root.addView(
            mediaOverlay,
            FrameLayout.LayoutParams(-2, -2).apply {
                gravity = android.view.Gravity.BOTTOM or
                    android.view.Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(36)
            },
        )
        setContentView(root)

        with(webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            cacheMode = WebSettings.LOAD_DEFAULT
            // offscreenPreRaster left at platform default (false):
            // enabling it in v1.0.2 coincided with black video on
            // Fire TV; not worth the compositing risk.
            textZoom = 100
            // Strict popup blocker (the point of this app):
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            // Player + embeds need cookies/storage of their own.
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            // Same rendering settings on TV and phone (v1.0.4):
            // v1.0.2's TV branch (viewport/overview off + desktop-ish
            // UA) coincided with black iframe video on Fire TV —
            // a desktop UA can also make embed servers pick a
            // codec/profile the Stick cannot decode (audio + controls
            // fine, picture black). Stock UA minus the wv marker,
            // the configuration that played correctly in v1.0.1.
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = !isTv
            userAgentString = userAgentString.replace("; wv", "")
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
            pointerMode -> exitPointerMode(showToolbarAfter = true)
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
        // Remote media keys work in every mode (video, toolbar,
        // pointer, fullscreen): play/pause toggle, FF/RW seek 10s
        // (hold to escalate). Consumed here so the iframe, toolbar
        // focus and pointer never also react to the same press.
        if (MediaKeyPolicy.isMediaKey(event.keyCode)) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                MediaKeyPolicy.commandFor(event.keyCode, event.repeatCount)
                    ?.let { handleMediaCommand(it) }
            }
            return true
        }
        // Virtual pointer mode owns the D-pad entirely: directions
        // move the cursor, OK taps at the cursor, BACK/MENU leave.
        if (pointerMode) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        if (heldDirs.isEmpty()) {
                            holdStartMs = SystemClock.uptimeMillis()
                            lastTickMs = holdStartMs
                            mainHandler.post(pointerTick)
                        }
                        heldDirs.add(event.keyCode)
                    } else if (event.action == KeyEvent.ACTION_UP) {
                        heldDirs.remove(event.keyCode)
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                        tapAtCursor()
                    }
                    return true
                }
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_MENU -> {
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                        exitPointerMode(showToolbarAfter = true)
                    }
                    return true
                }
            }
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_MENU) {
            // Short press: toolbar toggle. Long press (600ms): pointer
            // mode directly, without opening the toolbar first.
            when (event.action) {
                KeyEvent.ACTION_DOWN -> {
                    if (event.repeatCount == 0) {
                        menuDownMs = SystemClock.uptimeMillis()
                        menuLongFired = false
                        mainHandler.postDelayed({
                            if (menuDownMs > 0L && !menuLongFired) {
                                menuLongFired = true
                                enterPointerMode()
                            }
                        }, 600)
                    }
                    return true
                }
                KeyEvent.ACTION_UP -> {
                    val wasLong = menuLongFired
                    menuDownMs = 0L
                    menuLongFired = false
                    if (!wasLong) {
                        if (toolbar.visibility == View.VISIBLE) {
                            hideToolbar(refocusVideo = true)
                        } else showToolbar()
                    }
                    return true
                }
            }
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
            event.keyCode == KeyEvent.KEYCODE_BACK
        ) {
            // Do not let the iframe swallow BACK first.
            onBackPressed()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /**
     * Layered media-key dispatch, avoiding double actions:
     * 1. JS acts on a same-origin <video> if one exists ('video').
     * 2. Otherwise JS sends keyboard equivalents (space/arrows) and
     *    we dispatch the native media key into the WebView, which
     *    Chromium routes to the cross-origin embed's media session /
     *    focused frame — the case that matters on Fire TV, where
     *    page JS cannot touch the iframe's player at all.
     * Seek steps are repeated FF/RW dispatches (see MediaKeyPolicy).
     */
    private fun handleMediaCommand(command: MediaKeyPolicy.Command) {
        showMediaOverlay(command.label)
        webView.evaluateJavascript(MediaKeyPolicy.scriptFor(command)) { result ->
            if (result != "\"video\"") {
                val (keyCode, times) = MediaKeyPolicy.nativeDispatch(command)
                repeat(times) {
                    val now = SystemClock.uptimeMillis()
                    webView.dispatchKeyEvent(
                        KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0),
                    )
                    webView.dispatchKeyEvent(
                        KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0),
                    )
                }
            }
        }
    }

    private val hideMediaOverlay = Runnable { mediaOverlay.visibility = View.GONE }

    private fun showMediaOverlay(label: String) {
        // Fullscreen custom view sits on the decor view above the
        // root layout; reparent the overlay there so feedback stays
        // visible, and back to the root when fullscreen ends.
        val decor = window.decorView as FrameLayout
        val wanted: FrameLayout = if (customView != null) decor else rootView
        if (mediaOverlay.parent !== wanted) {
            (mediaOverlay.parent as? ViewGroup)?.removeView(mediaOverlay)
            wanted.addView(
                mediaOverlay,
                FrameLayout.LayoutParams(-2, -2).apply {
                    gravity = android.view.Gravity.BOTTOM or
                        android.view.Gravity.CENTER_HORIZONTAL
                    bottomMargin = dp(36)
                },
            )
        }
        mediaOverlay.text = label
        mediaOverlay.visibility = View.VISIBLE
        mediaOverlay.bringToFront()
        mainHandler.removeCallbacks(hideMediaOverlay)
        mainHandler.postDelayed(hideMediaOverlay, 900)
    }

    // ------------------------------------------------------------------
    // Virtual pointer (Fire TV): D-pad cursor over the WebView.
    // Touch events are dispatched natively on the WebView, so they
    // land inside the cross-origin embed exactly like a finger tap —
    // play/pause, subtitles, in-embed server/quality/bitrate menus
    // all become reachable, which D-pad focus never could do.
    // ------------------------------------------------------------------

    private val pointerTick = object : Runnable {
        override fun run() {
            if (!pointerMode || heldDirs.isEmpty()) return
            val now = SystemClock.uptimeMillis()
            val dt = (now - lastTickMs).coerceIn(1L, 50L)
            lastTickMs = now
            val dirX = (if (KeyEvent.KEYCODE_DPAD_RIGHT in heldDirs) 1 else 0) -
                (if (KeyEvent.KEYCODE_DPAD_LEFT in heldDirs) 1 else 0)
            val dirY = (if (KeyEvent.KEYCODE_DPAD_DOWN in heldDirs) 1 else 0) -
                (if (KeyEvent.KEYCODE_DPAD_UP in heldDirs) 1 else 0)
            val density = resources.displayMetrics.density
            cursorPos = PointerPolicy.move(
                cursorPos, dirX, dirY, dt, now - holdStartMs,
                cursorView.width, cursorView.height, density, dp(10).toFloat(),
            )
            cursorView.setCursor(cursorPos.x, cursorPos.y)
            val scroll = PointerPolicy.edgeScrollPx(
                cursorPos, dirY, cursorView.height, density,
            )
            if (scroll != 0 && customView == null) {
                webView.evaluateJavascript("window.scrollBy(0,$scroll);", null)
            }
            // Hover so embed controls reveal themselves under cursor.
            if (now - lastHoverMs > 90) {
                lastHoverMs = now
                dispatchHover(cursorPos.x, cursorPos.y)
            }
            mainHandler.postDelayed(this, 16)
        }
    }

    private fun enterPointerMode() {
        toolbar.visibility = View.GONE
        pointerMode = true
        heldDirs.clear()
        if (cursorPos.x == 0f && cursorPos.y == 0f) {
            val w = if (cursorView.width > 0) cursorView.width else resources.displayMetrics.widthPixels
            val h = if (cursorView.height > 0) cursorView.height else resources.displayMetrics.heightPixels
            cursorPos = PointerPolicy.Pos(w / 2f, h / 2f)
        }
        cursorView.setCursor(cursorPos.x, cursorPos.y)
        cursorView.visibility = View.VISIBLE
        cursorView.bringToFront()
        Toast.makeText(
            this, "Pointer: D-pad moves, OK taps, BACK exits",
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun exitPointerMode(showToolbarAfter: Boolean) {
        pointerMode = false
        heldDirs.clear()
        cursorView.visibility = View.GONE
        if (showToolbarAfter && customView == null) showToolbar()
        else webView.requestFocus()
    }

    private fun pointerTarget(): View = customView ?: webView

    private fun dispatchHover(x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        val ev = MotionEvent.obtain(now, now, MotionEvent.ACTION_HOVER_MOVE, x, y, 0)
        ev.source = InputDevice.SOURCE_MOUSE
        pointerTarget().dispatchGenericMotionEvent(ev)
        ev.recycle()
    }

    private fun tapAtCursor() {
        val target = pointerTarget()
        val x = cursorPos.x
        val y = cursorPos.y
        dispatchHover(x, y)
        val downTime = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0)
        down.source = InputDevice.SOURCE_TOUCHSCREEN
        target.dispatchTouchEvent(down)
        down.recycle()
        cursorView.flash()
        mainHandler.postDelayed({
            val up = MotionEvent.obtain(
                downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y, 0,
            )
            up.source = InputDevice.SOURCE_TOUCHSCREEN
            target.dispatchTouchEvent(up)
            up.recycle()
        }, 70)
    }

    /** High-contrast cursor ring, readable from the sofa. */
    private inner class CursorView(context: Context) : View(context) {
        private var cx = 0f
        private var cy = 0f
        private var flashUntil = 0L
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(3).toFloat()
            color = Color.rgb(0xf9, 0xe2, 0xaf) // Catppuccin yellow
        }
        private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(6).toFloat()
            color = Color.argb(200, 0x11, 0x11, 0x1b)
        }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }

        fun setCursor(x: Float, y: Float) { cx = x; cy = y; invalidate() }
        fun flash() { flashUntil = SystemClock.uptimeMillis() + 180; invalidate() }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val r = dp(if (SystemClock.uptimeMillis() < flashUntil) 13 else 17).toFloat()
            canvas.drawCircle(cx, cy, r, outline)
            canvas.drawCircle(cx, cy, r, ring)
            // Crosshair ticks so the exact tap point is unambiguous.
            val tick = dp(7).toFloat()
            canvas.drawLine(cx - r - tick, cy, cx - r + tick / 2, cy, ring)
            canvas.drawLine(cx + r - tick / 2, cy, cx + r + tick, cy, ring)
            canvas.drawLine(cx, cy - r - tick, cx, cy - r + tick / 2, ring)
            canvas.drawLine(cx, cy + r - tick / 2, cx, cy + r + tick, ring)
            canvas.drawCircle(cx, cy, dp(3).toFloat(), dot)
            if (SystemClock.uptimeMillis() < flashUntil) {
                postInvalidateDelayed(60)
            }
        }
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
            setBackgroundColor(Color.argb(242, 0x18, 0x18, 0x25))
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        fun add(label: String, action: () -> Unit) {
            bar.addView(Button(this).apply {
                text = label
                isFocusable = true
                textSize = 18f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                minHeight = dp(58)
                setPadding(dp(20), dp(12), dp(20), dp(12))
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply {
                    marginEnd = dp(10)
                }
                // Focus must be unmistakable from the sofa: bright
                // mauve fill + thick yellow border + dark text +
                // scale-up, vs muted surface when unfocused. The
                // default Android button focus was near-invisible
                // on TV (Ionut could not tell the active button).
                fun style(focused: Boolean) {
                    background = GradientDrawable().apply {
                        cornerRadius = dp(12).toFloat()
                        if (focused) {
                            setColor(Color.rgb(0xcb, 0xa6, 0xf7)) // mauve
                            setStroke(dp(4), Color.rgb(0xf9, 0xe2, 0xaf)) // yellow
                        } else {
                            setColor(Color.rgb(0x31, 0x32, 0x44)) // surface0
                            setStroke(dp(2), Color.rgb(0x45, 0x47, 0x5a))
                        }
                    }
                    setTextColor(
                        if (focused) Color.rgb(0x11, 0x11, 0x1b)
                        else Color.rgb(0xcd, 0xd6, 0xf4),
                    )
                    scaleX = if (focused) 1.12f else 1f
                    scaleY = if (focused) 1.12f else 1f
                    elevation = if (focused) dp(8).toFloat() else 0f
                }
                style(false)
                setOnFocusChangeListener { _, hasFocus ->
                    style(hasFocus)
                    if (hasFocus) {
                        // Keep the focused button fully on screen.
                        val scroller = parent?.parent as? HorizontalScrollView
                        scroller?.post {
                            scroller.smoothScrollTo(
                                (left - dp(24)).coerceAtLeast(0), 0,
                            )
                        }
                    }
                }
                setOnClickListener { action() }
            })
        }
        // Re-enter the video deliberately: hide bar, focus iframe.
        add("▶ Video") { hideToolbar(refocusVideo = true) }
        add("🖱 Pointer") { enterPointerMode() }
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
            // Back-to-feeds button: open the RSS Reader app when
            // installed (its task comes forward; this activity is
            // not finished, so BACK/task-switch returns to the
            // video), else load the web feeds index in-app.
            if (request.isForMainFrame &&
                NavPolicy.isBackToFeedsNavigation(url, view.url ?: "")) {
                openReaderOrFallback(url)
                return true
            }
            if (request.isForMainFrame &&
                NavPolicy.isReaderLinkFromIndex(url, view.url ?: "")) {
                return false
            }
            // NOTE: the adblock allowlist must not double as the
            // navigation allowlist — IMDb/TMDb are allowlisted for
            // subresources but render blank inside a WebView, so
            // main-frame taps on them go to the browser (NavPolicy).
            val decision = NavPolicy.decide(
                url, request.isForMainFrame, request.hasGesture(),
                popupBlockEnabled, request.isRedirect,
                blocker?.isBlockedHost(request.url.host) == true,
            )
            return when (decision) {
                NavPolicy.Decision.LOAD_IN_APP -> false
                NavPolicy.Decision.OPEN_EXTERNAL -> { openExternal(url); true }
                NavPolicy.Decision.BLOCK -> { noteBlockedPopup(); true }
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
                val script = PopupScript.script(tvCss, popupBlockEnabled)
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
        ): Boolean {
            if (popupBlockEnabled) noteBlockedPopup()
            return !popupBlockEnabled &&
                super.onCreateWindow(view, isDialog, isUserGesture, resultMsg)
        }

        // Embeds use beforeunload to trap navigation / show
        // "stay on page" dialogs; never let them prompt.
        override fun onJsBeforeUnload(
            view: WebView, url: String, message: String,
            result: android.webkit.JsResult,
        ): Boolean {
            result.confirm()
            return true
        }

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
            // Force landscape for video fullscreen even when the
            // phone has auto-rotate off / portrait lock; exit
            // restores whatever was requested before (incl. a
            // manual Rotate). Fire TV untouched.
            orientationBeforeFullscreen = requestedOrientation
            requestedOrientation = OrientationPolicy.fullscreen(isTv, requestedOrientation)
            toolbar.visibility = View.GONE
            progress.visibility = View.GONE
            (window.decorView as FrameLayout).addView(
                view, FrameLayout.LayoutParams(-1, -1),
            )
            cursorView.bringToFront()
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
        if (!isTv) {
            requestedOrientation = OrientationPolicy.restore(
                isTv, orientationBeforeFullscreen,
            )
        }
        orientationBeforeFullscreen = null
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
            "Pointer mode (long-press MENU)",
            "Rotate screen",
            "Ad blocking: ${if (adBlockEnabled) "ON" else "OFF"} ($blocked blocked this session)",
            "Popup blocker (strict): ${if (popupBlockEnabled) "ON" else "OFF"} ($blockedPopups blocked this session)",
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
                    1 -> enterPointerMode()
                    2 -> rotateScreen()
                    3 -> { prefs.edit().putBoolean(KEY_ADBLOCK, !adBlockEnabled).apply(); recreateSoft() }
                    4 -> { prefs.edit().putBoolean(KEY_POPUPS, !popupBlockEnabled).apply(); recreateSoft() }
                    5 -> webView.reload()
                    6 -> updateFilters(force = true)
                    7 -> {
                        CookieManager.getInstance().removeAllCookies(null)
                        webView.clearCache(true); webView.clearHistory()
                        Toast.makeText(this, "Cleared", Toast.LENGTH_SHORT).show()
                        webView.loadUrl(PLAYER_URL)
                    }
                    8 -> openExternal(webView.url ?: PLAYER_URL)
                }
            }
            .show()
    }

    /**
     * Manual Rotate (Options): for embeds whose CSS-only
     * "fullscreen" never triggers onShowCustomView, so the
     * automatic landscape-on-fullscreen cannot fire. Toggles
     * portrait -> sensor-landscape -> back to system preference.
     */
    private fun rotateScreen() {
        val isLandscape =
            resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val target = OrientationPolicy.manualToggle(isTv, isLandscape) ?: return
        // Policy constants mirror ActivityInfo; keep them honest.
        check(target == ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED ||
            target == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
        requestedOrientation = target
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

    /** Count blocked popups; toast at most every 10s so a trap
     *  overlay cannot spam the screen while Ionut taps play. */
    private fun noteBlockedPopup() {
        blockedPopups++
        val now = SystemClock.elapsedRealtime()
        if (now - lastPopupToastMs > 10_000) {
            lastPopupToastMs = now
            Toast.makeText(this, "Popup blocked", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openReaderOrFallback(feedsIndexUrl: String) {
        val launch = try {
            packageManager.getLaunchIntentForPackage(NavPolicy.READER_PACKAGE)
        } catch (e: Exception) {
            null
        }
        if (launch != null) {
            try {
                startActivity(launch)
                return
            } catch (e: Exception) {
                // Reader vanished/disabled between check and launch:
                // fall through to the web index.
            }
        }
        webView.loadUrl(feedsIndexUrl)
    }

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
