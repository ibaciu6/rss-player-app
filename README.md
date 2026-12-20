<div align="center">
  <h1>▶️ RSS Player</h1>
  <p><strong>Android / Fire TV wrapper for the rss-generator player, with built-in ad blocking and a strict popup blocker.</strong></p>
  <p>Companion app for <a href="https://github.com/ibaciu6/rss-generator">rss-generator</a> — opens the <a href="https://ibaciu6.github.io/rss-generator/player/">web player</a> in a native WebView the app fully controls.</p>

  <a href="https://github.com/ibaciu6/rss-player-app/releases/latest"><img src="https://img.shields.io/github/v/release/ibaciu6/rss-player-app?style=flat-square" alt="Latest release"></a>
  <a href="https://github.com/ibaciu6/rss-player-app/actions"><img src="https://img.shields.io/github/actions/workflow/status/ibaciu6/rss-player-app/release.yml?style=flat-square" alt="Release workflow"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/ibaciu6/rss-player-app?style=flat-square" alt="Licence"></a>
  <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/ibaciu6/rss-player-app"><img src="https://img.shields.io/badge/Add_to_Obtainium-6750A3?style=flat-square" alt="Add to Obtainium"></a>
</div>

---

## Documentation

| Doc | Read it when |
|---|---|
| [`CHANGELOG.md`](CHANGELOG.md) | What changed in each release. |
| [`CONTRIBUTING.md`](CONTRIBUTING.md) | Reporting bugs or sending changes. |
| [`SECURITY.md`](SECURITY.md) | Reporting a vulnerability or handling secrets/signing keys. |
| [`LEGAL.md`](LEGAL.md) | Terms, privacy, acceptable use, third-party attribution. |
| [`LICENSE`](LICENSE) | Apache-2.0 licence for the code in this repository. |

---

## Why native

Media servers refuse playback in a sandboxed iframe, and a web page cannot
block popups/ads inside a cross-origin embed. Desktop browsers solve this
with uBlock Origin + a strict popup blocker; Android Chrome has no
extensions and Fire TV's Silk browser has none either. In a WebView the
app controls the whole stack, so the blocking moves into the app.

Package `ro.ibaciu.player`, minSdk 26 (Android 8+), Catppuccin Mocha
chrome, D-pad friendly with a leanback launcher entry, so the same APK
sideloads on a phone and a Fire TV Stick.

## Features

- **Strict popup blocker** — deny by default at request time, modelled
  on Popup Blocker (strict)'s behaviour (`window.open`,
  `a[target=_blank]`, form submission; MPL-2.0, no code copied):
  multiple windows off, `onCreateWindow` always refused, `window.open`
  neutralised on the player page, form/new-window targets stripped,
  `beforeunload` traps suppressed, blocked popups counted in Options.
- **Redirect guard** — main-frame navigation only ever reaches the
  player, an embed server, or a known-metadata host (IMDb/TMDb/trailer,
  opened in the browser on a real tap). A click inside the embed
  overlay (VidFast click trap) counts as a gesture in WebView, so
  gesture alone never authorises leaving to an unknown host;
  iframe click-hijack navigations and `intent:`/`market:` traps die
  here too.
- **Ad/tracker blocking** — `shouldInterceptRequest` blocks ~97k domains
  bundled from EasyList + EasyPrivacy `||domain^` rules plus curated
  popup networks (popads, propellerads, adsterra, exoclick, …). Lists
  auto-refresh weekly in-app (Options → Update filter lists now).
  Embed-server domains from the player registry are allowlisted and are
  never blocked, so playback traffic to a chosen server always passes.
- **App Links** — player URLs open the app automatically (see below).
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

## Install

Distribution is **GitHub Releases + Obtainium only** — no Google Play,
F-Droid or other store listing.

### Obtainium (recommended, auto-updates)

[Obtainium](https://obtainium.imranr.dev/) installs and updates apps
straight from their GitHub releases, so new versions arrive as update
notifications instead of manual downloads.

1. Install Obtainium.
2. Tap **Add to Obtainium** above, or in Obtainium choose **Add App**
   and paste the repository URL:
   `https://github.com/ibaciu6/rss-player-app`
3. Add the app and install it; allow "install unknown apps" for
   Obtainium when Android asks.

Alternatively import the ready-made app config
([`obtainium.json`](obtainium.json)) via Obtainium →
**Import/Export → Import from file**.

Each release is tagged `vX.Y.Z` (semantic versioning) with exactly one
APK asset, `rss-player-vX.Y.Z.apk`, so Obtainium's default GitHub
source detects the version from the tag and picks the APK with no
extra settings. Prereleases are not used.

### Manual sideload

Download the APK from the
[latest release](https://github.com/ibaciu6/rss-player-app/releases/latest).

**Phone**

1. Copy `rss-player-vX.Y.Z.apk` to the phone (or download it there).
2. Open it; allow "install unknown apps" for your file manager/browser
   when Android asks.
3. Launch **Player**, or open a player URL.

**Fire TV**

1. Install **Downloader** from the Amazon Appstore.
2. Settings → My Fire TV → Developer options → Install unknown apps →
   allow Downloader. (No Developer options? Settings → My Fire TV →
   About → click the device name 7 times.)
3. Download the APK in Downloader, or sideload with
   `adb install rss-player-vX.Y.Z.apk`.
4. It appears in Your Apps (leanback entry included).

### Remote keys (Fire TV)

Once media loads, D-pad focus lives inside the embed iframe. To get
out: **MENU** (or first **BACK** on the player page) opens a native
toolbar — ▶ Video, 🖱 Pointer, Next server, Servers, Open embed,
◀ Ep / Ep ▶, Back, Options — intercepted before the WebView, so it
works from inside the iframe. **BACK** again, ✕ Close, or ▶ Video
returns focus to the video. In fullscreen, BACK exits fullscreen
first.

**Pointer mode** (for the embed's own play/pause, subtitles and
server/quality/bitrate menus, which D-pad focus cannot reach):
**long-press MENU**, or MENU → **🖱 Pointer**. A cursor appears over
the video — D-pad moves it (hold to accelerate, push against the
top/bottom edge to scroll), **OK taps** at the cursor, **BACK**
exits back to the toolbar.

**Media keys** work in every mode (video, toolbar, pointer,
fullscreen): **Play/Pause** toggles playback, **FF/RW** seek ±10s
per tap and escalate while held (20s, 30s, … up to 60s per step),
**Next/Previous** jump ±60s. The key is dispatched natively into
the WebView, so it reaches the cross-origin embed's player even
though D-pad focus cannot; an overlay confirms each press.
Subtitles, quality/bitrate and in-embed server menus still need
pointer mode.

Playback still rough on a Stick? Prefer a wired connection if you
can, close other apps, and pick a lower quality in the embed's own
settings — the app cannot set quality inside a cross-origin player.

Updates install over the previous version — every release is signed with
the same certificate (see [Signing](#signing)). With Obtainium this is
automatic; manually, just install the newer APK over the old one.

## Opening automatically from the player URL (App Links)

The manifest declares an `autoVerify` intent filter for
`https://ibaciu6.github.io/rss-generator/player*`, and
[`assetlinks.json`](assetlinks.json) is published at
<https://ibaciu6.github.io/.well-known/assetlinks.json> (from the
**ibaciu6.github.io** root repo, `.well-known/assetlinks.json`), naming
package `ro.ibaciu.player` and the SHA-256 of the signing certificate
(`0B:D8:AE:8D:…:15:D9`). Android verifies that pair and opens player
URLs in the app with no chooser.

If verification has not run yet (e.g. the app was installed before the
file was live): Settings → Apps → Player → Open by default → Open
supported links → enable, and add ibaciu6.github.io. Reinstalling also
re-triggers verification.

Note: links tapped inside some apps (Inoreader included) may open in a
Custom Tab / in-app browser instead of firing an App Link, depending on
that app. The feed's player link behaviour there is outside this app's
control; launching Player directly always works.

## Build from source

- Normal: Android Studio / Gradle (`settings.gradle.kts`, AGP 8.5.2,
  Kotlin 2.0.20) → `assembleDebug`.
- Scripted: `bash build.sh` (aapt2 → kotlinc → d8 → zipalign →
  apksigner) with JDK 17, Android SDK 34 and Kotlin 2.0.20 on PATH —
  this is the path CI uses.
- Tests: `bash tools/run_tests.sh` (blocker matching, filter parsing,
  navigation policy).
- Refresh bundled domains: `tools/extract_domains.py` against fresh
  EasyList/EasyPrivacy downloads.

## Signing

Releases are debug-signed with one long-lived keystore, kept out of
version control and supplied to CI as the `DEBUG_KEYSTORE_BASE64`
repository secret. That is fine for personal sideloading, and keeping
the **same** certificate is load-bearing: it is what lets updates
install over the old version and keeps the App Links
`assetlinks.json` fingerprint valid. Never commit the keystore; if it
is ever lost/replaced, update `assetlinks.json` on ibaciu6.github.io
and expect users to uninstall/reinstall. See
[`SECURITY.md`](SECURITY.md).

## Versioning & releases

Semantic versioning. `VERSION` (repo root) is the single source of
truth; `versionName` is its contents and
`versionCode = major*10000 + minor*100 + patch` (derived in both
`build.sh` and Gradle). Every release is tagged `vX.Y.Z` and published
on GitHub Releases with the APK attached as `rss-player-vX.Y.Z.apk`;
changes are recorded in [`CHANGELOG.md`](CHANGELOG.md). Keep that
tag/asset shape — it is what Obtainium's version detection relies on
(one APK asset per release, version in both tag and file name, no
prereleases).

Releases are fully automated by `.github/workflows/release.yml` —
no manual tagging or uploading:

```bash
# 1. bump VERSION + CHANGELOG.md, commit, push/merge to main
# 2. that's it: the VERSION change triggers the workflow, which
#    tests, builds, verifies the signing certificate, creates the
#    tag vX.Y.Z and publishes the GitHub Release with the APK asset.
#    If that tag/release already exists, the run skips (idempotent).
```

Explicit alternatives still work: pushing a `vX.Y.Z` tag, or
`gh workflow run release.yml` (builds the `VERSION` in the tree and
creates/updates that release — use this to rebuild/republish an
existing version, or to release a `VERSION` that landed before this
automation existed).

The workflow refuses to build if the `DEBUG_KEYSTORE_BASE64` secret is
missing, rather than generate a new keystore with a different
certificate.

## Privacy

No accounts, no analytics, no telemetry, no data collection. The only
network traffic is the player page, the embed servers you choose, and
the weekly filter-list refresh. Details in [`LEGAL.md`](LEGAL.md).

## Licence

Apache-2.0 — see [`LICENSE`](LICENSE). Bundled filter-list data comes
from EasyList/EasyPrivacy under their own licences; see
[`LEGAL.md`](LEGAL.md#third-party-attribution).
