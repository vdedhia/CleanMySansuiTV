# Sansui Android TV (`SW-22AE NF` / `SW6H`, Android 14) — Setup & Restore Guide

This directory holds your TV's backups, custom Material 3 launcher modifications, and debloat list (`sansui-sw6h-debloat.txt`).

## What Was Changed on Your TV
1. **Backed up first** into `backup/`:
   - `backup/packages.txt` (all 152 packages)
   - `backup/packages-disabled-before.txt` (only `com.google.android.feedback` was disabled from factory)
   - `backup/getprop.txt`, `backup/settings-system.txt`, `backup/settings-secure.txt`, `backup/settings-global.txt`, `backup/display.txt`, `backup/home-activities.txt`
2. **Debloated & disabled ad tracking** (`sansui-sw6h-debloat.txt`, 28 packages disabled with `pm disable-user --user 0`, nothing uninstalled):
   - Android ad & personalisation services (`adservices.api`, `ondevicepersonalization.services`, `federatedcompute.services`)
   - Telemetry & after-sale push (`tv.feedbackconsent`, `partnersetup`, `smartdevice.aftersale`, `smartdevice.dailymanage`)
   - Skyworth / MediaTek ad rows, retail demos & setup wizards (`smartdevice.recommendation`, `leanbacklauncher.customizer`, `partnercustomizer`, `gtvpai`, `epopplayer`, `demonow`, `fusion.android.tv.demo`, `emanual`, `disclaimercustomization`, `myapp`, `smartdevice.setupwraith`, `tungsten.setupwraith`, `onetimeinitializer`)
   - Unused non-TV bloat (`healthconnect`, `syncadapters.calendar`, `dreams.basic`, `printspooler`, `play.games`, `videos`)
   - Stock Google TV Home (`com.google.android.apps.tv.launcherx`), replaced by your custom launcher.
3. **Ad-blocking Private DNS enabled:** `dns.adguard-dns.com` (`private_dns_mode=hostname`).
4. **Custom Material 3 Black & Crimson Red Senior-Friendly Launcher (`com.gathin.tvhome`):**
   - **Top-left:** Live weather for **Vidyavihar, Mumbai** (Open-Meteo, refreshes every 30 min), greeting, clock, and date.
   - **Top-right:** **Owner** (User/Accounts), **Inputs**, **Wi-Fi**, and **Settings** (hold OK on Settings for Launcher Settings / Reorder).
   - **Preview Drawer:** Focus or mouse-hover on **YouTube**, **Netflix**, **Prime Video**, or **JioHotstar** to see **Continue Playing** (up to 2) & **Newly Added** (up to 2) when published by the app.
   - **Row 1:** Large vertical portrait cards with real app artwork for **YouTube, Netflix, Prime Video, JioHotstar**.
   - **Row 2:** Quick Access row for **Jio Set-up Box (HDMI 2)**, **HDMI 1**, **HDMI 3**, and **Live TV**.
   - **Row 3+:** All remaining streaming & TV apps (`Apple TV`, `JioCinema`, `Sony LIV`, `ZEE5`, `MX Player`, `YouTube Music`, etc.).

---

## How to Re-enable Any Disabled App or Undo Everything

From this repository root (with USB debugging enabled on the TV and `adb connect <TV_IP>:5555`):

### Restore everything back to stock (including stock Google TV launcher)
```bash
export TV_ADB_BINARY=/opt/homebrew/bin/adb
export TV_HOST=<TV_IP>:5555
tools/restore.sh sansui-sw6h-debloat.txt com.google.android.apps.tv.launcherx
```

### Re-enable a single app
```bash
adb shell pm enable --user 0 <package.name>
```

### Undo AdGuard Private DNS
```bash
adb shell settings put global private_dns_mode opportunistic
```

### Rebuild & reinstall the custom launcher (e.g. after editing `launcher/app/src/main/res/values/config.xml`)
```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@17
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools
export PATH="$JAVA_HOME/bin:$PATH"
export TV_ADB_BINARY=/opt/homebrew/bin/adb
export TV_HOST=<TV_IP>:5555
INPUT_KEY_SERVICE=1 HOME_KEY_SERVICE=1 launcher/build-and-install.sh
tools/venv/bin/python -I tools/tv.py "pm grant com.gathin.tvhome android.permission.READ_TV_LISTINGS"
```

## Security Reminder
Once you are finished customizing the TV, open **TV Settings → System → Developer options** on the TV, turn off **USB debugging** (and **Wireless debugging** if shown), and select **Revoke USB debugging authorisations**. Verify port 5555 is closed from your Mac:
```bash
tools/venv/bin/python -I tools/adb-closed.py <TV_IP>
```
