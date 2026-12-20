# Contributing

Thanks for your interest! This is a small Android/Fire TV wrapper for
the [rss-generator](https://github.com/ibaciu6/rss-generator) player,
with built-in ad blocking and a strict popup blocker.

## How to contribute

### Reporting bugs

Open an issue with:

- Device and OS (phone model / Fire TV model, Android or Fire OS version)
- App version (Options menu, or the release you installed)
- What you expected vs what happened
- The server/embed involved, if playback or blocking is the problem
- Any relevant logs or screenshots

### Code changes

- Kotlin, minSdk 26. Keep the app dependency-light: no new libraries
  without a clear reason.
- The blocking/navigation logic (`AdBlocker`, `NavPolicy`) is pure and
  unit-tested — changes there need tests.
- Run tests before pushing: `bash tools/run_tests.sh`
- Build check: `bash build.sh` (JDK 17, Android SDK 34, Kotlin 2.0.20)
  or `assembleDebug` in Android Studio.
- Embed-server domains are allowlisted from the player registry; never
  add a media server to the blocklist, and never sandbox the player
  iframe (servers refuse playback — see the README).
- Update `CHANGELOG.md` for user-visible changes. Version bumps and
  releases are maintainer-only (signing key), see the README's
  Versioning & releases section.

### Commits and pull requests

- Keep changes focused — one logical change per commit
- Update docs if behaviour, install steps, or release process change
- Open a pull request against `main` and describe what you tested
  (device/emulator, tests run)

## Code of Conduct

Participation is governed by [`CODE_OF_CONDUCT.md`](CODE_OF_CONDUCT.md).
