# Flashgram

Telegram-compatible Android client for a self-hosted [gramsrv](https://github.com/iamxvbaba/gramsrv) server.

- **Declared app version:** 13.3.1
- **Upstream source baseline:** Telegram Android 13.2.2 (7303) — the newest source currently published in `TelegramMessenger/Telegram-Android`. Version 13.3.1 is set in `gradle.properties` because no public 13.3.1 source tree exists yet.
- **Server:** baked into the APK at build time. The client cannot switch datacenters or use Telegram's official network.
- **Build:** GitHub Actions. No local Android SDK required.

## Workflows

| Workflow | What it does |
|---|---|
| `Import Telegram source + Flashgram patches` | Clones upstream Telegram Android with submodules, cherry-picks the gramsrv patches, applies the Flashgram server lock / version / branding, and pushes the result to `master`. |
| `Build Flashgram APK` | Builds `:TMessagesProj_App:assembleAfatRelease` and uploads the APK as an artifact. |

## Configuration

Set these as repository **Variables** (Settings → Secrets and variables → Actions → Variables), then re-run the import workflow:

| Variable | Default | Meaning |
|---|---|---|
| `SERVER_HOST` | `10.172.61.102` | MTProto host baked into the APK |
| `SERVER_PORT` | `2398` | MTProto port |
| `DC_ID` | `2` | Datacenter ID |
| `LINK_DOMAIN` | `flashgram.net` | Domain used for public links |
| `SERVER_RSA_FINGERPRINT` | `0x9dbe5a4c45febeff` | Fingerprint of the bundled RSA key |
| `APP_DISPLAY_NAME` | `Flashgram` | App label |

The RSA public key itself lives in `.github/config/server-rsa.pub`. Replace it together with `SERVER_RSA_FINGERPRINT` when using your own gramsrv identity.

## License

Based on Telegram Android (GPL-2.0-or-later) and gramsrv patches (GPL-2.0). Keep this repository public to comply with the licences. This project is unofficial and is not affiliated with Telegram.


---

## FOR AI AGENTS (Codex / Claude / etc.)

This repository is the **whole project** — there is no local disk path to read. Everything you need is here on `main`.

### What is this
Flashgram = fork of official Telegram Android 13.2.2 (GPL-2.0) + a **self-hosted MTProto server** (`iamxvbaba/gramsrv`, Go) running on VPS `89.169.12.230:2398`. All features (NFT gifts, wallet card, companion duck, etc.) are ours.

### Server
- Source: `https://github.com/iamxvbaba/gramsrv` (Go)
- VPS: `89.169.12.230`, SSH access **is available** — do not ask for it.
- Repo Variables: `SERVER_HOST=89.169.12.230`, `SERVER_PORT=2398`, `DC_ID=2`, `LINK_DOMAIN=flashgram.89-169-12-230.nip.io`, `SERVER_RSA_FINGERPRINT=0x9dbe5a4c45febeff`.

### Build & release APK
```bash
# push to main -> GitHub Actions "Build Flashgram APK" runs automatically
# check: GET /repos/Bobdfog34/Flashgram/actions/runs?per_page=3
# download artifact: GET /repos/Bobdfog34/Flashgram/actions/runs/<id>/artifacts
# publish: create a GitHub Release with the .apk as asset
```
Workflow: `.github/workflows/build.yml` — `assembleAfatRelease` + re-sign v1+v2 (fixes "APK corrupted").

### KNOWN BUGS (holes to fix) — see also CODEX_HANDOFF.md in repo root
1. **NFT profile bubbles invisible.** `ProfileGiftsView.java`: `closedAlpha` was `(expandY - statusBar - actionBar)/50 = 0` in normal profile state. Fixed to `closedAlpha=1f` and pushed in commit `ec5d138`. Verify in next APK.
2. **Cannot stick NFT on wallet card.** Server `gramsrv/internal/rpc/wallet_longtail.go:215-231`: `WalletSetCardStickersRequest` handler is a STUB — does not save `req.Stickers` or `req.BgNftAddress`; `bg_nft_item` appears 0 times in server code. Need to implement persistence + return `card.stickers`/`card.bg_nft_item` in `UserFull.wallet_card`.
3. **NFT gift deep link not opening in app.** Client `LaunchActivity.java:2034` parses `nft/<slug>` → `getUniqueStarGift` (`:4282`) → StarGiftSheet. Server method already works (`payments_star_gift_unique.go:277`). Problem: server does not send `me_url_prefix` in `help.getConfig`, so client keeps default `flashgram.net` and the `.nip.io` link opens in browser. Fix: advertise `me_url_prefix=flashgram.89-169-12-230.nip.io` OR allow `/nft/` path from any host in `LaunchActivity.java:2023`.
4. **"Telegram" label on install.** `AppName=Flashgram` in all strings.xml. Check `values/wear.xml` (`telegram_full_app`), `res/xml/*widget_info.xml`, `config/release/AndroidManifest*.xml`, and unptranslated locales. Verify with `aapt dump badging` on the APK.
5. **Slow build (~40 min).** CMake/NDK compiles every time. Commit prebuilt `.so` into `jniLibs` and disable `externalNativeBuild`, or add `ccache`; remove push triggers from desktop workflows.

### iOS / IPA build (for iPhone)
There is NO iOS source in this repo yet — it is Android-only. To build an IPA like the APK:
1. Take an iOS Telegram-compatible client source (e.g. Telegram-iOS or a fork) and adapt it to our private MTProto server:
   - host `89.169.12.230`, port `2398`, DC_ID=2
   - RSA fingerprint `0x9dbe5a4c45febeff` (public key in server config)
   - bundle id `com.flashgram.messenger` (unique, must install alongside Telegram)
   - app name `Flashgram`, Russian default language
   - link domain `flashgram.89-169-12-230.nip.io` for NFT deep links and previews
2. Add a GitHub Actions workflow on `macos-14` (macos-15 had no runner) that archives the app and uploads an unsigned IPA artifact.
3. Publish the IPA as a GitHub Release with a direct download link, same as the APK.
4. NOTE: unsigned IPA must be re-signed with a paid Apple cert with Network Extension entitlement for device install (same rule as VPN).

### Security
All GitHub tokens previously pasted in chat are considered **revoked**. Use OAuth / SSH keys instead.
