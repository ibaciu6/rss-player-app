# Security Policy

## Supported Versions

The latest release on the `main` branch is the supported version of
this project. Older APKs are not patched; update to the newest
[release](https://github.com/ibaciu6/rss-player-app/releases/latest).

## Reporting a Vulnerability

Do not report suspected secrets, tokens, or vulnerabilities in a public issue.

Preferred reporting paths:

1. Use GitHub's private vulnerability reporting for this repository, if enabled.
2. If private reporting is not available, contact the repository maintainer privately before disclosing details publicly.

Include:

- a short description of the issue
- affected files, workflow names, or commands
- reproduction steps
- potential impact

## Secret Handling

- Store secrets only in GitHub Actions repository secrets or another secret manager.
- Never commit `.env` files, tokens, API keys, or private keys.
- The release signing keystore is a secret: it lives only in the
  `DEBUG_KEYSTORE_BASE64` Actions secret (and the maintainer's local
  copy). Never commit `*.keystore`/`*.jks` files — `.gitignore`
  excludes them, keep it that way. Replacing the keystore breaks
  install-over updates and App Links verification for every install.
- The app itself holds no API keys and collects no user data; see
  [`LEGAL.md`](LEGAL.md) for the privacy note.
