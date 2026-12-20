# Player app (Android / Fire TV)

Native wrapper for https://ibaciu6.github.io/rss-generator/player/ with
built-in ad blocking and a strict popup blocker. Package `ro.ibaciu.player`,
minSdk 26, Catppuccin Mocha chrome, D-pad friendly (leanback launcher entry,
so it also sideloads on a Fire TV Stick).

## Why native

Media servers refuse playback in a sandboxed iframe, and a web page cannot
block popups/ads inside a cross-origin embed. In a WebView the app controls
the whole stack:

- **Strict popup blocker** — multiple windows off, JavaScript cannot open
  windows automatically, `onCreateWindow` always refused, `window.open`
  neutralised on the player page.
- **Redirect guard** — main-frame navigation away from the player / embed /
  known-metadata hosts is blocked unless it came from a real tap on an
  external link (IMDb/TMDb/trailer), which opens in the browser instead.
  Script-driven redirects (the classic embed ad trick) die here.
- **Ad/tracker blocking** — `shouldInterceptRequest` blocks ~97k domains
  bundled from EasyList + EasyPrivacy `||domain^` rules plus curated
  popup networks (popads, propellerads, adsterra, exoclick, …). Lists
  auto-refresh weekly in-app (Options → Update filter lists now).
  Embed-server domains from the player registry are allowlisted and are
  never blocked, so playback traffic to a chosen server always passes.
- Fullscreen video, keep-screen-on, back navigation, state restore,
  Options menu (adblock/popup toggles, blocked counter, clear data).
- In-app page tweaks: the player's desktop Setup button (userscript /
  uBO Lite links) is hidden — blocking is built in here — and
  `target=_blank` links (IMDb/TMDb/trailer) open in the browser
  instead of a blank WebView page; "Open in new window" for an embed
  loads it top-level in-app (BACK returns).

## Honest limits vs uBlock Origin

This is domain blocking, not uBO: no cosmetic filtering, no scriptlets,
no first-party path rules inside a cross-origin embed. Ads served from
the embed's own domain (allowlisted so playback works) or from a fresh
domain not yet in EasyList can still appear in-frame. Popups, popunders,
redirects and known ad/tracker domains — the heavy stuff on media
servers — are blocked. Firefox + uBO remains stronger on the phone;
this app is the option that also works on Fire TV and opens from the
player URL.

## Install (sideload)

1. Copy `player-app-debug.apk` to the phone (or Fire TV via Downloader /
   `adb install`).
2. Open it; allow "install unknown apps" for your file manager/browser
   when Android asks.
3. Launch **Player**, or open a player URL.

Fire TV: enable Developer options → Install unknown apps for Downloader,
then sideload the APK; it appears in Your Apps (leanback entry included).
MENU key opens Options; BACK exits fullscreen / goes back.

## Opening automatically from the player URL (App Links)

The manifest declares an `autoVerify` intent filter for
`https://ibaciu6.github.io/rss-generator/player*`. For Android to open
the app automatically (no chooser), the file `assetlinks.json` in this
project must be published at:

    https://ibaciu6.github.io/.well-known/assetlinks.json

i.e. committed to the **ibaciu6.github.io** root repo as
`.well-known/assetlinks.json`. It names package `ro.ibaciu.player` and
the SHA-256 of the signing certificate of the delivered debug APK
(`0B:D8:AE:8D:…:15:D9`). If a release keystore is ever used, its
fingerprint must be added there too, or verification breaks.

Until that file is live: Android may show a chooser, or open the browser.
Workaround on the phone: Settings → Apps → Player → Open by default →
Open supported links → enable, and add ibaciu6.github.io.

Note: links tapped inside some apps (Inoreader included) may open in a
Custom Tab / in-app browser instead of firing an App Link, depending on
that app. The feed's player link behaviour there is outside this app's
control; launching Player directly always works.

## Build

- Normal: Android Studio / Gradle (`settings.gradle.kts`, AGP 8.5.2,
  Kotlin 2.0.20) → `assembleDebug`.
- This environment: `bash build.sh` (aapt2 → kotlinc → d8 → zipalign →
  apksigner) because the sandbox proxy breaks Gradle/sdkmanager
  dependency resolution. Toolchain lives in `toolchain/` (JDK 17,
  Android SDK 34, Kotlin 2.0.20) and can be deleted/regenerated.
- Tests: `bash tools/run_tests.sh` (blocker matching + filter parsing).
- Refresh bundled domains: `tools/extract_domains.py` against fresh
  EasyList/EasyPrivacy downloads.

The delivered APK is debug-signed. That is fine for personal sideloading;
keep the same keystore (`build/debug.keystore`) for updates, or Android
will refuse to install over the old version.

## Versioning & releases

Semantic versioning. `VERSION` (repo root) is the single source of
truth; `versionName` is its contents and
`versionCode = major*10000 + minor*100 + patch` (derived in both
`build.sh` and Gradle). Every release: bump `VERSION`, add a
`CHANGELOG.md` entry, build, tag `vX.Y.Z`, and publish the APK as a
GitHub Release asset named `rss-player-vX.Y.Z.apk`.

Signing: always the same debug keystore (`build/debug.keystore`,
never committed). Same certificate keeps install-over updates and
the App Links `assetlinks.json` fingerprint valid. If the keystore
is ever lost/replaced, update `assetlinks.json` on ibaciu6.github.io
and expect users to uninstall/reinstall.

Release steps (automated by `.github/workflows/release.yml`):

```bash
# 1. bump VERSION + CHANGELOG.md, commit, push/merge
# 2. tag and push — the workflow tests, builds, verifies the signing
#    certificate, and creates the GitHub Release with the APK asset
git tag vX.Y.Z && git push origin vX.Y.Z
# …or trigger manually: gh workflow run release.yml
# (builds the VERSION in the tree, creates/updates that release)
```

One-time setup: the workflow signs with the repo secret
`DEBUG_KEYSTORE_BASE64` (base64 of `build/debug.keystore`, never
committed): `base64 -w0 debug.keystore | gh secret set
DEBUG_KEYSTORE_BASE64`. It refuses to build without it rather than
generate a new keystore with a different certificate.
