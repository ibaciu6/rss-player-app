# Changelog

All notable changes to the Player app. Semantic versioning;
`VERSION` is the source of truth, releases are tagged `vX.Y.Z`
with the APK attached as `rss-player-vX.Y.Z.apk`.

## [1.0.8] - 2026-12-24

### Added
- The player page's back-to-feeds button now opens the RSS Reader
  app when it is installed (its existing task comes forward; the
  player is not finished, so BACK/task-switch returns to the
  video). When the reader is not installed, the web feeds index
  loads in-app instead of being blocked by the popup policy, and
  its reader link works from there. Only the real back button
  triggers this — an embed redirect to the same URL is still
  blocked.

## [1.0.7] - 2026-12-24

### Added
- Fullscreen now forces landscape on phones: tapping an embed's
  Fullscreen button requests sensor-landscape (both landscape
  directions, ignoring auto-rotate off / portrait lock) instead of
  staying letterboxed in portrait, and exiting fullscreen restores
  the orientation requested before it. New **Rotate screen** entry
  in Options toggles portrait -> landscape -> system preference,
  for embeds whose CSS-only "fullscreen" never triggers the native
  fullscreen callback. Fire TV orientation is untouched.

## [1.0.6] - 2026-12-20

### Fixed
- VidFast (and similar embed) click-trap popups on Android: tapping
  the iframe overlay counted as a user gesture, so the navigation
  guard sent the ad landing page to the browser. The strict popup
  blocker now denies by default at request time — modelled on the
  behaviour of Popup Blocker (strict) (schomery/popup-blocker,
  MPL-2.0; no code copied) covering `window.open`,
  `a[target=_blank]` and form submission. A WebView cannot inject
  into a cross-origin embed, so enforcement is native: window
  creation refused, main-frame navigation only to the player,
  embed servers or known metadata hosts (IMDb/TMDb/trailer) even
  with a gesture, iframe click-hijack navigations to unknown
  hosts blocked, `intent:`/`market:` traps blocked, known popup
  domains blocked as documents, `beforeunload` prompts suppressed.
  Blocked popups are counted in Options with a throttled
  "Popup blocked" toast. Turning the popup blocker off in Options
  restores the old tap-opens-browser behaviour.

## [1.0.5] - 2026-12-20

### Added
- Fire TV remote media keys mapped natively, in every mode (video,
  toolbar, pointer, fullscreen): **Play/Pause** toggles playback,
  **FF/RW** seek ±10s per tap and escalate while held (20s, 30s, …
  capped 60s per step), Next/Previous jump ±60s. Layered dispatch
  avoids double actions: JS acts on a same-origin `<video>` if one
  exists, otherwise the native media key is dispatched into the
  WebView, which Chromium routes to the cross-origin embed's media
  session — so play/pause/seek work inside the iframe without the
  pointer. A small overlay confirms each press (⏩ +10s). Subtitles,
  quality and in-embed server menus still need pointer mode.

## [1.0.4] - 2026-12-20

### Fixed
- Fire TV black/no image in the embed iframe (audio and player
  controls fine) after v1.0.2: reverted the TV rendering changes
  to the v1.0.1 configuration that played correctly — no explicit
  WebView layer type, offscreen pre-raster back to platform
  default, viewport/overview restored, and the stock user agent
  (desktop-ish TV UA removed; it can make embed servers serve a
  codec/profile the Stick cannot decode). Kept from v1.0.2/1.0.3:
  media-segment adblock fast-path, deferred filter refresh,
  MENU/BACK focus-escape toolbar, virtual pointer, strong
  toolbar focus highlight.

## [1.0.3] - 2026-12-20

### Added
- Virtual pointer mode for Fire TV: the embed's own controls
  (play/pause, subtitles, in-embed server/quality/bitrate menus)
  were unreachable with D-pad focus. Long-press MENU, or MENU →
  🖱 Pointer, shows a cursor over the video; D-pad moves it
  (accelerating while held, edge-scrolls the page), OK taps at the
  cursor — native touch dispatch, so it lands inside the
  cross-origin iframe like a finger tap — BACK/MENU exits to the
  toolbar.

### Fixed
- Toolbar focus highlight was hard to see from the sofa: focused
  button now gets a bright mauve fill, thick yellow border, dark
  bold text and scale-up, and scrolls fully into view.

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
