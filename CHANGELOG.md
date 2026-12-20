# Changelog

All notable changes to the Player app. Semantic versioning;
`VERSION` is the source of truth, releases are tagged `vX.Y.Z`
with the APK attached as `rss-player-vX.Y.Z.apk`.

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
