package com.cleantv.companion.tv;

import android.content.Context;

import com.cleantv.companion.adb.AdbClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Safely installs the bundled CleanTV Home APK onto the TV with all CleanYourTV Home-guard checks:
 * SDK >= 26, setupwraith Wi-Fi ownership check, Skyworth multi-user guard, and automatic Home rollback.
 */
public final class LauncherInstaller {

    public static final String LAUNCHER_PKG = "com.gathin.tvhome";
    private static final List<String> KNOWN_STOCK_LAUNCHERS = Arrays.asList(
            "com.google.android.tvlauncher",
            "com.google.android.apps.tv.launcherx",
            "com.google.android.leanbacklauncher",
            "com.mitv.tvhome",
            "com.droidlogic.mboxlauncher"
    );

    public interface Callback {
        void onStatus(int percent, String message);
    }

    private LauncherInstaller() {}

    public static String installAndSwitchHome(
            Context ctx,
            AdbClient adb,
            AdbClient.TvInfo tvInfo,
            File backupDir,
            String weatherCity,
            String hdmi2Label,
            Callback cb
    ) throws Exception {
        if (tvInfo.sdkInt > 0 && tvInfo.sdkInt < 26) {
            throw new IllegalStateException("TV runs Android SDK " + tvInfo.sdkInt + " (Android 8.0 / API 26 or newer required for the launcher). Debloat still works on its own.");
        }

        cb.onStatus(5, "Checking Home & Wi-Fi safety...");
        String homeNow = resolveHome(adb);
        String stockPkg = homeNow.contains("/") ? homeNow.substring(0, homeNow.indexOf('/')) : "";
        boolean disableStock = KNOWN_STOCK_LAUNCHERS.contains(stockPkg);

        if ("com.google.android.apps.tv.launcherx".equals(stockPkg)) {
            String keySvc = adb.shell("pm path com.smartdevice.global.service").trim();
            String usersOut = adb.shell("pm list users");
            int userCount = 0;
            for (String line : usersOut.split("\n")) {
                if (line.contains("UserInfo{")) userCount++;
            }
            if (keySvc.startsWith("package:") && userCount > 1) {
                throw new IllegalStateException("Multiple users + Skyworth key service detected; keeping stock launcher enabled for safety.");
            }
        }

        cb.onStatus(12, "Reading bundled TV launcher APK...");
        byte[] apkBytes = readAsset(ctx, "tvhome.apk");

        adb.pushBytes(apkBytes, "/data/local/tmp/tvhome.apk", (pct, msg) -> {
            int mapped = 15 + (pct * 55) / 100;
            cb.onStatus(mapped, msg);
        });

        cb.onStatus(72, "Installing CleanTV Home on TV...");
        String installOut = adb.shell("pm install -r /data/local/tmp/tvhome.apk; rm -f /data/local/tmp/tvhome.apk");
        if (!installOut.contains("Success")) {
            throw new IllegalStateException("TV refused launcher install: " + installOut.trim());
        }

        cb.onStatus(78, "Writing weather & HDMI configuration...");
        JSONObject cfg = new JSONObject();
        if (weatherCity != null && !weatherCity.trim().isEmpty()) {
            cfg.put("weather_city", weatherCity.trim());
        }
        if (hdmi2Label != null && !hdmi2Label.trim().isEmpty()) {
            JSONObject hdmi = new JSONObject();
            hdmi.put("HDMI 2", hdmi2Label.trim());
            cfg.put("hdmi_labels", hdmi);
        }
        cfg.put("reduced_motion", true);
        cfg.put("focus_overshoot", false);
        cfg.put("glow_snap", true);
        cfg.put("dock_apps", new JSONArray(Arrays.asList(
                "com.google.android.youtube.tv",
                "com.netflix.ninja",
                "com.amazon.amazonvideo.livingroom",
                "in.startv.hotstar"
        )));
        adb.shell("mkdir -p /sdcard/Android/data/" + LAUNCHER_PKG + "/files");
        adb.pushBytes(cfg.toString(2).getBytes(StandardCharsets.UTF_8),
                "/sdcard/Android/data/" + LAUNCHER_PKG + "/files/config.json", null);

        cb.onStatus(84, "Granting TV preview & Wi-Fi permissions...");
        adb.shell("pm grant " + LAUNCHER_PKG + " android.permission.ACCESS_FINE_LOCATION 2>/dev/null || true");
        adb.shell("pm grant " + LAUNCHER_PKG + " android.permission.READ_TV_LISTINGS 2>/dev/null || true");
        adb.shell("cmd package compile -m speed -f " + LAUNCHER_PKG + " >/dev/null 2>&1 || true");

        cb.onStatus(90, "Starting CleanTV Home...");
        String startOut = adb.shell("am start -W -a android.intent.action.MAIN -c android.intent.category.HOME -n "
                + LAUNCHER_PKG + "/.MainActivity");
        if (!startOut.contains("Status: ok")) {
            throw new IllegalStateException("Launcher did not start cleanly; stock Home left untouched.");
        }

        if (disableStock) {
            // Check Google TV setupwraith Wi-Fi ownership before disabling setupwraith
            String setupwraithState = adb.shell("pm list packages -e com.google.android.tungsten.setupwraith").trim();
            if (setupwraithState.contains("setupwraith")) {
                String wifiCname = adb.shell("dumpsys wifi | grep -o 'cname=[^ ]*' | head -n 1").trim();
                if (!wifiCname.contains("setupwraith")) {
                    adb.shell("pm disable-user --user 0 com.google.android.tungsten.setupwraith");
                    if (backupDir != null) {
                        BackupManager.recordDisabledPackages(backupDir,
                                Collections.singletonList("com.google.android.tungsten.setupwraith"), null);
                    }
                }
            }
            adb.shell("pm disable-user --user 0 " + stockPkg);
        }

        adb.shell("cmd package set-home-activity --user 0 " + LAUNCHER_PKG + "/.MainActivity");
        String resolved = resolveHome(adb);
        if (!resolved.startsWith(LAUNCHER_PKG + "/")) {
            if (disableStock) {
                adb.shell("pm enable --user 0 " + stockPkg);
            }
            throw new IllegalStateException("Home resolved to " + resolved + "; rolled back to stock launcher for safety.");
        }

        if (disableStock && backupDir != null) {
            BackupManager.recordDisabledPackages(backupDir, Collections.singletonList(stockPkg), stockPkg);
        }

        cb.onStatus(100, "CleanTV Home is now your default TV Home!");
        return "Installed & active: " + resolved;
    }

    private static String resolveHome(AdbClient adb) throws Exception {
        String raw = adb.shell("cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME").trim();
        String[] lines = raw.split("\n");
        return lines.length > 0 ? lines[lines.length - 1].trim() : "";
    }

    private static byte[] readAsset(Context ctx, String name) throws Exception {
        try (InputStream in = ctx.getAssets().open(name);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }
}
