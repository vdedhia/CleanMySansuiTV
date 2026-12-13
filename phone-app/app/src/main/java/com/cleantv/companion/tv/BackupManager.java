package com.cleantv.companion.tv;

import android.content.Context;

import com.cleantv.companion.adb.AdbClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Saves full pre-change TV backups and tracks every disabled package for one-tap restore.
 */
public final class BackupManager {

    public static final class BackupEntry {
        public final File dir;
        public final String model;
        public final String createdAt;
        public final List<String> disabledByUs;
        public final String stockLauncher;

        BackupEntry(File dir, String model, String createdAt, List<String> disabledByUs, String stockLauncher) {
            this.dir = dir;
            this.model = model;
            this.createdAt = createdAt;
            this.disabledByUs = disabledByUs;
            this.stockLauncher = stockLauncher;
        }
    }

    private BackupManager() {}

    public static File backupsRoot(Context ctx) {
        File root = new File(ctx.getFilesDir(), "backups");
        if (!root.exists()) root.mkdirs();
        return root;
    }

    public static BackupEntry createFullBackup(Context ctx, AdbClient adb, AdbClient.TvInfo info) throws Exception {
        String ts = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        String safeModel = info.displayTitle().replaceAll("[^A-Za-z0-9._-]+", "_");
        File dir = new File(backupsRoot(ctx), ts + "_" + safeModel);
        if (!dir.exists()) dir.mkdirs();

        String packages = adb.shell("pm list packages");
        String disabled = adb.shell("pm list packages -d");
        String props = adb.shell("getprop");
        String globalSettings = adb.shell("settings list global");
        String secureSettings = adb.shell("settings list secure");
        String homeResolved = adb.shell("cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME").trim();
        String stockHome = "";
        for (String line : homeResolved.split("\n")) {
            if (line.contains("/")) stockHome = line.trim();
        }

        writeText(new File(dir, "packages.txt"), packages);
        writeText(new File(dir, "disabled_before.txt"), disabled);
        writeText(new File(dir, "getprop.txt"), props);
        writeText(new File(dir, "settings_global.txt"), globalSettings);
        writeText(new File(dir, "settings_secure.txt"), secureSettings);

        JSONObject meta = new JSONObject();
        meta.put("model", info.displayTitle());
        meta.put("android", info.androidVersion);
        meta.put("sdk", info.sdkInt);
        meta.put("created_at", new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date()));
        meta.put("stock_home", stockHome);
        meta.put("disabled_by_us", new JSONArray());
        writeText(new File(dir, "meta.json"), meta.toString(2));

        return new BackupEntry(dir, info.displayTitle(), meta.getString("created_at"), new ArrayList<>(), stockHome);
    }

    public static void recordDisabledPackages(File backupDir, List<String> newlyDisabled, String stockLauncherPkg) throws Exception {
        File metaFile = new File(backupDir, "meta.json");
        JSONObject meta = metaFile.isFile() ? new JSONObject(readText(metaFile)) : new JSONObject();
        JSONArray arr = meta.optJSONArray("disabled_by_us");
        if (arr == null) arr = new JSONArray();
        List<String> existing = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) existing.add(arr.getString(i));
        for (String pkg : newlyDisabled) {
            if (!existing.contains(pkg)) {
                existing.add(pkg);
                arr.put(pkg);
            }
        }
        meta.put("disabled_by_us", arr);
        if (stockLauncherPkg != null && !stockLauncherPkg.isEmpty()) {
            meta.put("stock_launcher_pkg", stockLauncherPkg);
        }
        writeText(metaFile, meta.toString(2));
    }

    public static List<BackupEntry> listBackups(Context ctx) {
        File[] dirs = backupsRoot(ctx).listFiles(File::isDirectory);
        if (dirs == null || dirs.length == 0) return Collections.emptyList();
        List<BackupEntry> out = new ArrayList<>();
        for (File d : dirs) {
            File metaFile = new File(d, "meta.json");
            if (!metaFile.isFile()) continue;
            try {
                JSONObject meta = new JSONObject(readText(metaFile));
                JSONArray arr = meta.optJSONArray("disabled_by_us");
                List<String> pkgs = new ArrayList<>();
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) pkgs.add(arr.getString(i));
                }
                out.add(new BackupEntry(
                        d,
                        meta.optString("model", d.getName()),
                        meta.optString("created_at", ""),
                        pkgs,
                        meta.optString("stock_launcher_pkg", "")
                ));
            } catch (Exception ignored) {
            }
        }
        out.sort((a, b) -> b.dir.getName().compareTo(a.dir.getName()));
        return out;
    }

    public static String restoreBackup(AdbClient adb, BackupEntry entry) throws Exception {
        StringBuilder log = new StringBuilder();
        for (String pkg : entry.disabledByUs) {
            if (DebloatCatalog.isProtected(pkg)) continue;
            String out = adb.shell("pm enable --user 0 " + pkg).trim();
            log.append(pkg).append(": ").append(out).append("\n");
        }
        if (!entry.stockLauncher.isEmpty()) {
            adb.shell("pm enable --user 0 " + entry.stockLauncher);
            String resolved = adb.shell("cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME " + entry.stockLauncher).trim();
            String[] lines = resolved.split("\n");
            String comp = lines.length > 0 ? lines[lines.length - 1].trim() : "";
            if (comp.contains("/")) {
                adb.shell("cmd package set-home-activity --user 0 " + comp);
                log.append("Restored Home: ").append(comp).append("\n");
            }
        }
        adb.shell("settings put global private_dns_mode opportunistic");
        log.append("Reset Private DNS to automatic\n");
        return log.toString();
    }

    private static void writeText(File f, String content) throws Exception {
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write((content == null ? "" : content).getBytes(StandardCharsets.UTF_8));
        }
    }

    private static String readText(File f) throws Exception {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[(int) f.length()];
            int n = 0, r;
            while (n < buf.length && (r = in.read(buf, n, buf.length - n)) > 0) n += r;
            return new String(buf, 0, n, StandardCharsets.UTF_8);
        }
    }
}
