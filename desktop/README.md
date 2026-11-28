# Flashgram Desktop

Minimal Windows desktop client for the Flashgram MTProto server at `89.169.12.230:2398` (DC 2, layer 233).

It uses `teleproto@1.233.0`, registers the Flashgram server RSA key from `server-rsa.pem`, and keeps the session in Electron's `userData` directory.

## Build

```powershell
npm install
npm run dist
```

The installer is written to `dist/Flashgram-Setup-1.0.0.exe`.

GitHub Actions builds the same installer on `windows-latest` and publishes it to GitHub Releases when a `v*` tag is pushed.

## Notes

- The binary is unsigned, so Windows SmartScreen will show a warning on first run.
- This is a compact chat client (login, dialog list, messages, sending text), not a full fork of Telegram Desktop.
