# Setup & CI Commands (`SETUP.md`)

All builds, analysis, tests, simulations, and APK packaging run in GitHub Actions (no local Flutter/Android SDK execution required).

## Triggering CI & Downloading APKs

```powershell
git push -u origin main
gh run watch
gh run download -n syncplay-release-apk -D .\apk-release
```

## Notes for This Environment

- In the local sandboxed agent shell, `gh` CLI failed TLS certificate verification (`x509: certificate signed by unknown authority`) because outbound HTTPS passes through `127.0.0.1:60699`.
- `git -c http.sslBackend=openssl push origin main` pushed directly to `https://github.com/dinsaneguy7/syncNada.git`.
- Run `gh run watch` and `gh run download` from your standard terminal outside the sandbox proxy.
