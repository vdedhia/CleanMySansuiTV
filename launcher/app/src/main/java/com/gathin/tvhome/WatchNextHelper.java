package com.gathin.tvhome;

import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.tv.TvContract;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Reads searchable Continue Playing (WatchNextPrograms) and Newly Added / Up Next (PreviewPrograms)
 * from Android TV's TvProvider (requires READ_TV_LISTINGS) and caches poster thumbnails.
 */
final class WatchNextHelper {

    static final class Item {
        final String pkg;
        final String title;
        final String subtitle;
        final String posterUri;
        final String intentUri;
        final boolean isContinue;
        final long engagementMs;

        Item(String pkg, String title, String subtitle, String posterUri, String intentUri, boolean isContinue, long engagementMs) {
            this.pkg = pkg;
            this.title = title;
            this.subtitle = subtitle;
            this.posterUri = posterUri;
            this.intentUri = intentUri;
            this.isContinue = isContinue;
            this.engagementMs = engagementMs;
        }
    }

    static final class AppRows {
        final List<Item> continuePlaying = new ArrayList<>();
        final List<Item> newlyAdded = new ArrayList<>();
    }

    private final Context ctx;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newFixedThreadPool(2);
    private final LruCache<String, Bitmap> imageCache = new LruCache<>(28);
    private volatile Map<String, AppRows> byPkg = Collections.emptyMap();

    WatchNextHelper(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    void refresh(Runnable onUpdated) {
        io.execute(() -> {
            Map<String, AppRows> next = loadAll();
            main.post(() -> {
                byPkg = next;
                if (onUpdated != null) onUpdated.run();
            });
        });
    }

    AppRows forPackage(String pkg) {
        if (pkg == null) return null;
        return byPkg.get(pkg);
    }

    void loadPoster(String uri, ImageView target) {
        target.setTag(uri);
        if (uri == null || uri.isEmpty()) {
            target.setImageDrawable(null);
            return;
        }
        Bitmap cached = imageCache.get(uri);
        if (cached != null) {
            target.setImageBitmap(cached);
            return;
        }
        target.setImageDrawable(null);
        io.execute(() -> {
            Bitmap bmp = fetchBitmap(uri);
            if (bmp != null) imageCache.put(uri, bmp);
            main.post(() -> {
                if (uri.equals(target.getTag()) && bmp != null) {
                    target.setImageBitmap(bmp);
                }
            });
        });
    }

    static boolean launch(Context ctx, Item item) {
        if (item == null || item.intentUri == null || item.intentUri.isEmpty()) return false;
        try {
            Intent intent = Intent.parseUri(item.intentUri, Intent.URI_INTENT_SCHEME);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
            return true;
        } catch (Exception e) {
            try {
                Intent view = new Intent(Intent.ACTION_VIEW, Uri.parse(item.intentUri))
                        .setPackage(item.pkg)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(view);
                return true;
            } catch (ActivityNotFoundException | SecurityException ignored) {
                return false;
            }
        }
    }

    void shutdown() {
        io.shutdownNow();
    }

    private Map<String, AppRows> loadAll() {
        Map<String, List<Item>> continueByPkg = new HashMap<>();
        Map<String, List<Item>> previewByPkg = new HashMap<>();
        ContentResolver cr = ctx.getContentResolver();

        // Explicit column names, no selection (see docs/watch-next.md).
        String[] wnCols = {
                "package_name", "title", "episode_title", "poster_art_uri",
                "intent_uri", "watch_next_type", "last_engagement_time_utc_millis"
        };
        try (Cursor c = cr.query(TvContract.WatchNextPrograms.CONTENT_URI, wnCols, null, null, null)) {
            if (c != null) {
                while (c.moveToNext()) {
                    String pkg = safeStr(c, 0);
                    String title = safeStr(c, 1);
                    String ep = safeStr(c, 2);
                    String poster = safeStr(c, 3);
                    String intent = safeStr(c, 4);
                    int wnType = c.isNull(5) ? 0 : c.getInt(5);
                    long ts = c.isNull(6) ? 0L : c.getLong(6);
                    if (pkg.isEmpty() || title.isEmpty() || intent.isEmpty()) continue;
                    boolean isCont = wnType != 2; // 0 = continue, 1 = next, 2 = new
                    Item item = new Item(pkg, title, ep.isEmpty() ? (isCont ? "Continue" : "New") : ep,
                            poster, intent, isCont, ts);
                    Map<String, List<Item>> dest = isCont ? continueByPkg : previewByPkg;
                    dest.computeIfAbsent(pkg, k -> new ArrayList<>()).add(item);
                }
            }
        } catch (Throwable ignored) {
        }

        String[] pvCols = {
                "package_name", "title", "poster_art_uri", "intent_uri", "last_playback_position_millis"
        };
        try (Cursor c = cr.query(TvContract.PreviewPrograms.CONTENT_URI, pvCols, null, null, null)) {
            if (c != null) {
                while (c.moveToNext()) {
                    String pkg = safeStr(c, 0);
                    String title = safeStr(c, 1);
                    String poster = safeStr(c, 2);
                    String intent = safeStr(c, 3);
                    long pos = c.isNull(4) ? 0L : c.getLong(4);
                    if (pkg.isEmpty() || title.isEmpty() || intent.isEmpty()) continue;
                    boolean isCont = pos > 0;
                    Item item = new Item(pkg, title, isCont ? "Continue" : "New",
                            poster, intent, isCont, 0L);
                    Map<String, List<Item>> dest = isCont ? continueByPkg : previewByPkg;
                    List<Item> list = dest.computeIfAbsent(pkg, k -> new ArrayList<>());
                    if (list.size() < 12) list.add(item);
                }
            }
        } catch (Throwable ignored) {
        }

        Map<String, AppRows> out = new HashMap<>();
        Set<String> pkgs = new HashSet<>(continueByPkg.keySet());
        pkgs.addAll(previewByPkg.keySet());
        for (String pkg : pkgs) {
            AppRows rows = new AppRows();
            Set<String> seenTitles = new HashSet<>();
            List<Item> cont = continueByPkg.get(pkg);
            if (cont != null) {
                cont.sort((a, b) -> Long.compare(b.engagementMs, a.engagementMs));
                for (Item it : cont) {
                    if (rows.continuePlaying.size() >= 2) break;
                    if (seenTitles.add(it.title)) rows.continuePlaying.add(it);
                }
            }
            List<Item> prev = previewByPkg.get(pkg);
            if (prev != null) {
                for (Item it : prev) {
                    if (rows.newlyAdded.size() >= 2) break;
                    if (seenTitles.add(it.title)) rows.newlyAdded.add(it);
                }
            }
            if (!rows.continuePlaying.isEmpty() || !rows.newlyAdded.isEmpty()) {
                out.put(pkg, rows);
            }
        }
        return out;
    }

    private Bitmap fetchBitmap(String uri) {
        try {
            if (uri.startsWith("http://") || uri.startsWith("https://")) {
                HttpURLConnection conn = (HttpURLConnection) new URL(uri).openConnection();
                conn.setConnectTimeout(4_000);
                conn.setReadTimeout(4_000);
                if (conn.getResponseCode() != 200) {
                    conn.disconnect();
                    return null;
                }
                try (InputStream in = conn.getInputStream()) {
                    return decodeBounded(in);
                } finally {
                    conn.disconnect();
                }
            }
            try (InputStream in = ctx.getContentResolver().openInputStream(Uri.parse(uri))) {
                return in != null ? decodeBounded(in) : null;
            }
        } catch (Exception ignored) {
            return null;
        }
    }

    private static Bitmap decodeBounded(InputStream in) {
        Bitmap raw = BitmapFactory.decodeStream(in);
        if (raw == null) return null;
        int w = raw.getWidth(), h = raw.getHeight();
        if (w <= 240 && h <= 160) return raw;
        float scale = Math.min(240f / w, 160f / h);
        Bitmap scaled = Bitmap.createScaledBitmap(raw, Math.max(1, Math.round(w * scale)),
                Math.max(1, Math.round(h * scale)), true);
        if (scaled != raw) raw.recycle();
        return scaled;
    }

    private static String safeStr(Cursor c, int idx) {
        String s = c.getString(idx);
        return s == null ? "" : s.trim();
    }
}
