# Clean My Sansui TV (Android Phone App)

Clean My Sansui TV lets non-technical Android TV users **back up**, **safely debloat**, **enable AdGuard Private DNS**, and optionally **install CleanTV Home** directly from their phone over Wi-Fi — with no terminal or laptop required.

## Features

- **5-Step Guided Wizard + Bottom Progress Bar**: Clear step-by-step instructions from enabling TV Developer Options to closing ADB port `5555` at the end.
- **Material 3 DayNight Theme**: Automatically adapts to the phone's Light and Dark mode settings, with a custom Material adaptive icon (`CleanTV`).
- **Auto TV Discovery + Manual IP**: Discovers Android TVs advertising `_adb._tcp.` or `_androidtvremote2._tcp.` on local Wi-Fi, with RSA-2048 ADB key generation and on-TV RSA approval prompt.
- **Full Snapshot Backup & Restore**: Saves `packages.txt`, `disabled_before.txt`, `getprop.txt`, `settings_global.txt`, `settings_secure.txt`, and `meta.json` before changes, supports `.zip` export via `FileProvider`, and offers a top-bar **Restore** dialog that re-enables disabled packages, resets Private DNS, and restores stock Home.
- **Safe Debloat + Core Guards**: Never disables core Android system services, Bluetooth audio, HDMI TV inputs (`com.mediatek.tvinput`, `com.smartdevice.livetv`), Play Store, or keyboards. Runs reversible `pm disable-user --user 0` rather than uninstalls.
- **Optional CleanTV Home Install (`app/src/main/assets/tvhome.apk`)**: Verifies API 26+, Skyworth multi-user guard, pushes `tvhome.apk` with MD5 verification, writes user-configured `weather_city` and `HDMI 2` label into `/data/local/tmp/cleantv_home_config.json`, switches Home, and rolls back automatically if verification fails.

## Building Locally

Requirements: JDK 17 and Android SDK Platform 34 (`local.properties` points to your SDK path).

```bash
./gradlew --no-daemon testReleaseUnitTest lintRelease assembleDebug assembleRelease bundleRelease
```

Outputs:
- Debug APK (sideload testing): `app/build/outputs/apk/debug/app-debug.apk`
- Release APK: `app/build/outputs/apk/release/app-release.apk`
- Release Android App Bundle (Google Play upload): `app/build/outputs/bundle/release/app-release.aab`

## Preparing for Google Play Store Publishing

1. **Create an Upload Keystore & Update `app/build.gradle`**
   Currently `buildTypes.release` uses `signingConfigs.debug` so you can install and test `app-release.apk` immediately on your phone. Before uploading `app-release.aab` to Google Play Console (which requires **Play App Signing**):
   ```bash
   keytool -genkeypair -v -keystore cleantv-upload.jks -keyalg RSA -keysize 2048 -validity 10000 -alias upload
   ```
   Configure `signingConfigs.release` in `app/build.gradle` (never commit the `.jks` or passwords to git), then re-run `./gradlew bundleRelease`.

2. **Play Console Disclosures & Review Notes**
   - **Network & Local Device Control**: Declare clearly in your Store listing, Data Safety form (no user data collected off-device; backups and keys stay locally on the phone unless the user explicitly exports them), and App Access / Review Instructions that the app connects exclusively to user-owned Android TVs over local Wi-Fi ADB (`5555`) with explicit on-TV RSA authorization. Provide a short unlisted screen-recording video showing the TV authorization prompt and restore flow so Play reviewers can verify it.
   - **Bundled `assets/tvhome.apk` Consideration**: Google Play's *Device and Network Abuse* / *Malware & Unwanted Software* policy closely scrutinizes apps that contain an embedded `.apk` payload (`assets/tvhome.apk`) or install third-party APKs outside Play. If Play review flags `assets/tvhome.apk` during review, the cleanest Play-compliant options are:
     1. Publish **CleanTV Home** separately as an Android TV listing on Google Play and trigger a Play Store TV install deep-link instead of bundling `tvhome.apk` inside `assets/`, OR
     2. Keep the Play Store phone app focused on **Backup + Debloat + Private DNS** and link users to the open-source GitHub Release / APK for the TV launcher side.

3. **Data Safety & Privacy Policy**
   - Because Google Play requires a Privacy Policy URL for all production releases, host a simple page stating that Clean My Sansui TV operates locally on your Wi-Fi network, stores RSA keys and TV backups only inside app-private storage, and transmits zero analytics.
