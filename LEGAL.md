# Legal notice, terms, privacy and acceptable use

_Last updated: 2026-12-20_

## No affiliation

This is an independent, unofficial companion app for the
[rss-generator](https://github.com/ibaciu6/rss-generator) player. It is
not affiliated with, endorsed by, or sponsored by any of the
third-party player/embed services it can open, nor by TMDb, IMDb,
YouTube, or EpGuides. All trademarks, logos, service names and
third-party content belong to their respective owners.

## Disclaimer

The software is provided **"AS IS"**, without warranty of any kind,
express or implied, including but not limited to warranties of
merchantability, fitness for a particular purpose, accuracy, and
non-infringement. The author is not liable for any claim, damage,
loss, account suspension, takedown, or legal consequence arising from
the use of this project or from content accessed through it.

This repository and its Apache-2.0 licence cover **the code only**.
They do **not** grant any right, title, or licence to third-party
posters, metadata, links, or streamed media that the player or the
embed services present.

The app does not host, provide, or distribute any media. It displays a
web page and third-party embeds chosen by the user.

## Acceptable use

You may use this app only if you:

1. use the player and third-party embed links only for content you are
   legally entitled to stream;
2. comply with the terms of service of each embed/metadata service and
   with applicable copyright, privacy, data-protection, and
   anti-circumvention law;
3. do not use the app to bypass paywalls, subscription controls, or
   other technical protection measures unless you have a legal right
   to do so. Ad/popup blocking removes advertising and popups; it is
   not a tool for accessing paid content without paying.

## Privacy

- **No data collection.** No accounts, no analytics, no telemetry, no
  advertising identifiers, nothing phoned home to the author.
- **Network traffic** is only: the player page
  (`ibaciu6.github.io`), the embed/metadata hosts you open, and the
  weekly filter-list refresh from the EasyList/EasyPrivacy list
  servers. Those hosts see the requests any browser would make; their
  own privacy policies apply.
- **On-device storage** is the WebView's own cache/cookies and the
  app's settings (adblock/popup toggles, blocked counter, downloaded
  filter lists). Options → Clear data wipes it. Nothing is synced or
  backed up by the app itself.
- **Permissions** are limited to internet access and network-state
  checks (for the filter-list refresh). Keeping the screen on during
  playback is a window flag, not a permission.

## Third-party attribution

- **EasyList / EasyPrivacy** — bundled blocked-domain data is derived
  from the EasyList and EasyPrivacy filter lists
  (<https://easylist.to>), © The EasyList authors, dual-licensed under
  CC BY-SA 3.0 and GPLv3. The in-app refresh downloads the same lists.
  The derived domain list in `app/src/main/assets/blocked_domains.txt`
  remains under those licences; the app code around it is Apache-2.0.
- **Catppuccin** — colour palette (Mocha) from
  <https://catppuccin.com>, MIT licensed.
- **Android / Kotlin** — built with the Android SDK and Kotlin;
  Android is a trademark of Google LLC. Fire TV is a trademark of
  Amazon. This project is not endorsed by either.

## Rights-holder contact

If you believe material in this repository infringes your rights, open
an issue describing the affected file and the rights you hold. The
maintainer will review and remove or restrict it where appropriate.
