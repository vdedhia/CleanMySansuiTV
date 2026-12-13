package com.cleantv.companion.tv;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Classifies installed TV packages into safe debloat categories while strictly blocking
 * Android core, Bluetooth audio, HDMI inputs, Play Store, and keyboard packages.
 */
public final class DebloatCatalog {

    public enum Category {
        ADS_TRACKING("Ads & Tracking"),
        BRAND_BLOAT("Brand Bloat & Demos"),
        UNUSED_EXTRAS("Unused TV Extras");

        public final String title;
        Category(String title) { this.title = title; }
    }

    public static final class Candidate {
        public final String pkg;
        public final String description;
        public final Category category;
        public boolean selected;

        public Candidate(String pkg, String description, Category category, boolean selected) {
            this.pkg = pkg;
            this.description = description;
            this.category = category;
            this.selected = selected;
        }
    }

    private static final Set<String> CORE_NEVER = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "android",
            "com.android.systemui",
            "com.android.shell",
            "com.android.phone",
            "com.android.settings",
            "com.android.tv.settings",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "android.ext.services",
            "android.ext.shared",
            "com.google.android.ext.services",
            "com.google.android.ext.shared",
            "com.google.android.modulemetadata",
            "com.android.bluetooth",
            "com.android.vending",
            "com.google.android.gms",
            "com.google.android.gsf",
            "com.google.android.inputmethod.latin",
            "com.cltv.mal",
            "com.mediatek.tis",
            "com.mediatek.tv.service",
            "com.mediatek.tv.agent",
            "com.mediatek.tvinput",
            "com.smartdevice.livetv",
            "com.smartdevice.duplebluetooth",
            "com.smartdevice.bleconnectservice",
            "com.dolby.android.audio.service",
            "com.smartdevice.factory",
            "mediatek.factorymenu.ui"
    )));

    private static final Map<String, Candidate> KNOWN = new HashMap<>();

    static {
        // Ads & Tracking
        reg("com.android.adservices.api", "Android Privacy Sandbox Ad Services", Category.ADS_TRACKING, true);
        reg("com.android.ondevicepersonalization.services", "On-device ad personalisation", Category.ADS_TRACKING, true);
        reg("com.android.federatedcompute.services", "Federated learning for ad targeting", Category.ADS_TRACKING, true);
        reg("com.android.tv.feedbackconsent", "TV bug-report & feedback telemetry consent", Category.ADS_TRACKING, true);
        reg("com.google.android.feedback", "Google Market Feedback Agent", Category.ADS_TRACKING, true);
        reg("com.google.android.partnersetup", "Google Partner Attribution pings", Category.ADS_TRACKING, true);
        reg("com.smartdevice.recommendation", "Skyworth/Coocaa ad rows & Sensors Data analytics", Category.ADS_TRACKING, true);
        reg("com.smartdevice.leanbacklauncher.customizer", "Partner home-screen sponsored row injector", Category.ADS_TRACKING, true);
        reg("com.mediatek.android.leanbacklauncher.partnercustomizer", "MediaTek partner row injector", Category.ADS_TRACKING, true);
        reg("android.autoinstalls.config.google.gtvpai", "Silent partner app auto-installer", Category.ADS_TRACKING, true);
        reg("com.miui.systemAdSolution", "Xiaomi TV system ad service", Category.ADS_TRACKING, true);
        reg("com.xiaomi.mitv.analytics", "Xiaomi TV telemetry", Category.ADS_TRACKING, true);
        reg("com.tcl.bi", "TCL analytics & telemetry service", Category.ADS_TRACKING, true);
        reg("com.tcl.partnercustomizer", "TCL partner home-screen ads", Category.ADS_TRACKING, true);

        // Brand Bloat, Push & Retail Demos
        reg("com.smartdevice.aftersale", "Skyworth after-sale background APK push service", Category.BRAND_BLOAT, true);
        reg("com.smartdevice.dailymanage", "Skyworth TV Guard / cleaner boot service", Category.BRAND_BLOAT, true);
        reg("com.smartdevice.epopplayer", "Retail store ePop demo player", Category.BRAND_BLOAT, true);
        reg("fusion.android.tv.demo", "Retail store demo mode", Category.BRAND_BLOAT, true);
        reg("com.coocaa.demonow.lightining", "Coocaa Demo Now retail loop", Category.BRAND_BLOAT, true);
        reg("com.Smartdevice.emanual", "Preloaded on-screen manual", Category.BRAND_BLOAT, true);
        reg("com.mstar.android.tv.disclaimercustomization", "First-run retail legal disclaimer", Category.BRAND_BLOAT, true);
        reg("com.smartdevice.myapp", "Skyworth My App preload", Category.BRAND_BLOAT, true);
        reg("com.smartdevice.setupwraith", "Skyworth first-run privacy wizard", Category.BRAND_BLOAT, true);
        reg("com.google.android.onetimeinitializer", "Google first-run setup leftover", Category.BRAND_BLOAT, true);
        reg("com.tcl.channel", "TCL Channels preload", Category.BRAND_BLOAT, true);
        reg("com.mitv.tvhome.mitvad", "PatchWall ad service", Category.BRAND_BLOAT, true);

        // Unused TV Extras (safe to disable)
        reg("com.android.healthconnect.controller", "Health Connect (phone health data)", Category.UNUSED_EXTRAS, true);
        reg("com.android.health.connect.backuprestore", "Health Connect backup", Category.UNUSED_EXTRAS, true);
        reg("com.google.android.syncadapters.calendar", "Google Calendar sync adapter", Category.UNUSED_EXTRAS, true);
        reg("com.android.dreams.basic", "Stock basic colors screensaver", Category.UNUSED_EXTRAS, true);
        reg("com.android.printspooler", "Android Print Spooler", Category.UNUSED_EXTRAS, true);
        reg("com.google.android.play.games", "Google Play Games", Category.UNUSED_EXTRAS, true);
        reg("com.google.android.videos", "Google TV / Play Movies storefront", Category.UNUSED_EXTRAS, false);
    }

    private static void reg(String pkg, String desc, Category cat, boolean selected) {
        KNOWN.put(pkg, new Candidate(pkg, desc, cat, selected));
    }

    public static boolean isProtected(String pkg) {
        if (pkg == null || pkg.isEmpty()) return true;
        if (CORE_NEVER.contains(pkg)) return true;
        if (pkg.startsWith("com.google.android.overlay.modules")) return true;
        if (pkg.startsWith("com.android.providers.")) {
            return !pkg.equals("com.android.providers.calendar")
                    && !pkg.equals("com.android.providers.contacts")
                    && !pkg.equals("com.android.providers.userdictionary");
        }
        return false;
    }

    public static List<Candidate> match(List<String> installedEnabled) {
        List<Candidate> out = new ArrayList<>();
        for (String pkg : installedEnabled) {
            if (isProtected(pkg)) continue;
            Candidate known = KNOWN.get(pkg);
            if (known != null) {
                out.add(new Candidate(known.pkg, known.description, known.category, known.selected));
                continue;
            }
            String lower = pkg.toLowerCase(java.util.Locale.ROOT);
            if (lower.contains("telemetry") || lower.contains("analytics") || lower.contains(".adservice") || lower.contains("partnercustomizer")) {
                out.add(new Candidate(pkg, "Telemetry / partner service", Category.ADS_TRACKING, false));
            } else if (lower.contains(".demo") || lower.contains("epop") || lower.contains("retaildemo")) {
                out.add(new Candidate(pkg, "Retail / demo app", Category.BRAND_BLOAT, true));
            }
        }
        out.sort((a, b) -> {
            int c = Integer.compare(a.category.ordinal(), b.category.ordinal());
            return c != 0 ? c : a.pkg.compareTo(b.pkg);
        });
        return out;
    }
}
