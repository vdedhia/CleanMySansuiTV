# Clean My Sansui TV

A complete Sansui / Skyworth Android TV cleanup, debloat, and launcher suite with a **zero-terminal Android phone companion app** (**Clean My Sansui TV**), built on top of [`Gathin23/cleanyourtv`](https://github.com/Gathin23/cleanyourtv).

## What's Inside

1. **[`phone-app/`](phone-app/README.md) — Clean My Sansui TV (Android Phone App)**
   - 5-step guided wizard with a persistent bottom progress bar and automatic Light/Dark Material 3 theme support.
   - Auto-discovers Android TVs over Wi-Fi (`_adb._tcp.` / `_androidtvremote2._tcp.`) or connects by IP with RSA-2048 ADB authorization.
   - Creates a full pre-change backup (`packages.txt`, `disabled_before.txt`, `getprop.txt`, settings dumps, `meta.json`) with `.zip` export and one-tap **Restore**.
   - Safely disables ad tracking, telemetry, and retail demo bloat (`pm disable-user --user 0`) while protecting core Android, TV tuner, HDMI inputs, Bluetooth audio, and Play Store packages, plus optional AdGuard Private DNS (`dns.adguard-dns.com`).
   - Optionally installs the bundled **CleanTV Home** launcher (`phone-app/app/src/main/assets/tvhome.apk`) with weather city & HDMI input customization and automatic rollback guards.

2. **[`launcher/`](launcher/) — Custom Material 3 TV Home Screen**
   - High-contrast black & crimson theme designed for effortless living-room readability.
   - Top-left live local weather (Open-Meteo), greeting, clock, and date; top-right quick Owner, Inputs, Wi-Fi, and Settings bar.
   - Config-driven HDMI input row and Watch Next / Continue Playing & Newly Added preview drawer.

3. **[`README-SANSUI.md`](README-SANSUI.md) & [`sansui-sw6h-debloat.txt`](sansui-sw6h-debloat.txt)**
   - Verified package map and restore/lockdown instructions for Sansui `SW-22AE NF` (`SW6H`, Skyworth-built, Android 14).

## Building the Phone App (`.apk` / `.aab`)

```bash
cd phone-app
./gradlew testReleaseUnitTest lintRelease assembleDebug assembleRelease bundleRelease
```

See [`phone-app/README.md`](phone-app/README.md) for Google Play Store upload keystore signing and Play Console review notes.

## Automatic GitHub APK Releases

Merging a pull request into `main` (or pushing a `v*` tag / running the **Auto APK Release** workflow manually) automatically runs [`release.yml`](.github/workflows/release.yml) and publishes a GitHub Release with:
- `CleanMySansuiTV-<tag>-phone-release.apk` (Android phone companion app)
- `CleanMySansuiTV-<tag>-phone-debug.apk`
- `CleanMySansuiTV-<tag>-phone.aab` (Android App Bundle)
- `CleanMySansuiTV-<tag>-tv-launcher.apk` (Standalone TV Home APK)
- `SHA256SUMS.txt`

## Upstream Credit

Upstream base repository, Python ADB toolkit, core launcher base, and safety guards from [`Gathin23/cleanyourtv`](https://github.com/Gathin23/cleanyourtv) ([original upstream README](UPSTREAM_README.md)).
