# Changelog

All notable changes to the Player app. Semantic versioning;
`VERSION` is the source of truth, releases are tagged `vX.Y.Z`
with the APK attached as `rss-player-vX.Y.Z.apk`.

## [1.0.2] - 2026-12-20

### Fixed
- Fire TV Stick playback sluggish/unwatchable: HLS/DASH manifests
  and segments (and range requests) now bypass adblock matching
  entirely instead of URL-parsing + suffix-matching every video
  chunk; per-host block decisions are cached; filter-list refresh
  no longer runs on first launch (bundled lists are fresh) and is
  delayed 2 minutes when due, so it never competes with playback;
  hardware acceleration declared, renderer priority pinned
  important, offscreen pre-raster on, phone viewport/zoom machinery
  and page animations/transitions disabled on TV, progress-bar
  updates throttled, injected page script made one-time/passive.
- Remote focus trapped in the embed iframe: MENU (and first BACK on
  the player page) now opens a native toolbar — Video, Next server,
  Servers, Open embed, Prev/Next episode, Back, Options — intercepted
  before the WebView so it works from inside the iframe. BACK again
  (or ▶ Video) returns focus to the video deliberately.

## [1.0.1] - 2026-12-20

### Fixed
- IMDb / TMDb / trailer links showed a blank page: the adblock
  allowlist doubled as the navigation allowlist, so they loaded
  inside the WebView (bot-challenge/blank). Main-frame taps on
  metadata/external links now open in the browser; script-driven
  redirects are still blocked; embed iframes load as before and
  "Open in new window" loads the embed top-level in-app.
- Desktop Setup button (Greasemonkey / uBO Lite / userscript links)
  hidden in the app — ad/popup blocking is built in.

## [1.0.0] - 2026-12-20

### Added
- Initial release: WebView wrapper for the rss-generator player
  with strict popup blocker, redirect guard, ~97k-domain
  ad/tracker blocking (weekly filter refresh), App Links for the
  player URL, fullscreen video, Fire TV leanback entry.
