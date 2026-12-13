package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Fetches and caches live weather from Open-Meteo without blocking the UI thread.
 * Reads optional "weather_city", "weather_lat", "weather_lon" from config.json;
 * defaults to Vidyavihar, Mumbai.
 */
final class WeatherBar {
    private static final String PREFS = "weather_bar";
    private static final String KEY_TEXT = "text";
    private static final String KEY_TIME = "fetched_ms";
    private static final String KEY_CITY = "city";
    private static final long REFRESH_MS = 30 * 60_000L;
    private static final long RETRY_MS = 5 * 60_000L;

    private final Context ctx;
    private final TextView view;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final String place;
    private double lat = 19.0798;
    private double lon = 72.8973;
    private boolean needGeocode = false;
    private long nextFetchAt = 0L;
    private boolean fetching = false;

    WeatherBar(Context ctx, TextView view) {
        this.ctx = ctx.getApplicationContext();
        this.view = view;
        String customCity = null;
        File cfgFile = new File(this.ctx.getExternalFilesDir(null), Config.FILE_NAME);
        if (cfgFile.isFile() && cfgFile.length() <= 64 * 1024) {
            try (InputStream in = new FileInputStream(cfgFile)) {
                byte[] buf = new byte[(int) cfgFile.length()];
                int n = in.read(buf);
                if (n > 0) {
                    JSONObject j = new JSONObject(new String(buf, 0, n, StandardCharsets.UTF_8));
                    String c = j.optString("weather_city", "").trim();
                    if (!c.isEmpty()) {
                        customCity = c;
                        if (j.has("weather_lat") && j.has("weather_lon")) {
                            lat = j.optDouble("weather_lat", lat);
                            lon = j.optDouble("weather_lon", lon);
                        } else {
                            needGeocode = true;
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }
        this.place = customCity != null ? customCity : "Vidyavihar, Mumbai";
        SharedPreferences sp = this.ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String cachedCity = sp.getString(KEY_CITY, "");
        String cached = cachedCity.equals(this.place) ? sp.getString(KEY_TEXT, null) : null;
        long last = cachedCity.equals(this.place) ? sp.getLong(KEY_TIME, 0L) : 0L;
        if (cached != null && !cached.isEmpty()) {
            view.setText(cached);
        } else {
            view.setText("\u2600  " + this.place);
        }
        nextFetchAt = last > 0 ? last + REFRESH_MS : 0L;
    }

    void refreshIfDue(boolean force) {
        long now = System.currentTimeMillis();
        if (fetching || (!force && now < nextFetchAt)) return;
        fetching = true;
        io.execute(() -> {
            String result = fetchOnce();
            main.post(() -> {
                fetching = false;
                if (result != null) {
                    view.setText(result);
                    nextFetchAt = System.currentTimeMillis() + REFRESH_MS;
                    ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                            .putString(KEY_CITY, place)
                            .putString(KEY_TEXT, result)
                            .putLong(KEY_TIME, System.currentTimeMillis())
                            .apply();
                } else {
                    nextFetchAt = System.currentTimeMillis() + RETRY_MS;
                }
            });
        });
    }

    void shutdown() {
        io.shutdownNow();
    }

    private String fetchOnce() {
        try {
            if (needGeocode) {
                String q = URLEncoder.encode(place, "UTF-8");
                JSONObject geo = getJson("https://geocoding-api.open-meteo.com/v1/search?count=1&format=json&name=" + q);
                if (geo != null && geo.has("results") && geo.getJSONArray("results").length() > 0) {
                    JSONObject first = geo.getJSONArray("results").getJSONObject(0);
                    lat = first.getDouble("latitude");
                    lon = first.getDouble("longitude");
                    needGeocode = false;
                }
            }
            String url = String.format(java.util.Locale.ROOT,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                            + "&current=temperature_2m,apparent_temperature,weather_code,is_day&timezone=auto",
                    lat, lon);
            JSONObject root = getJson(url);
            if (root == null) return null;
            JSONObject cur = root.getJSONObject("current");
            int temp = (int) Math.round(cur.getDouble("temperature_2m"));
            int code = cur.getInt("weather_code");
            boolean day = cur.optInt("is_day", 1) == 1;
            return iconFor(code, day) + "  " + temp + "\u00B0C \u00B7 " + labelFor(code) + " \u00B7 " + place;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static JSONObject getJson(String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(6_000);
            conn.setReadTimeout(6_000);
            conn.setRequestProperty("User-Agent", "CleanYourTV/3.7");
            if (conn.getResponseCode() != 200) return null;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[2048];
            try (InputStream in = conn.getInputStream()) {
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            return new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String iconFor(int code, boolean day) {
        if (code == 0) return day ? "\u2600" : "\uD83C\uDF19";
        if (code <= 3) return day ? "\u26C5" : "\u2601";
        if (code == 45 || code == 48) return "\uD83C\uDF2B";
        if (code >= 51 && code <= 67) return "\uD83C\uDF27";
        if (code >= 71 && code <= 77) return "\u2744";
        if (code >= 80 && code <= 82) return "\uD83C\uDF26";
        if (code >= 95) return "\u26C8";
        return "\u2601";
    }

    private static String labelFor(int code) {
        if (code == 0) return "Clear";
        if (code == 1 || code == 2) return "Partly Cloudy";
        if (code == 3) return "Cloudy";
        if (code == 45 || code == 48) return "Haze / Fog";
        if (code >= 51 && code <= 57) return "Drizzle";
        if (code >= 61 && code <= 67) return "Rain";
        if (code >= 80 && code <= 82) return "Showers";
        if (code >= 95) return "Thunderstorm";
        return "Cloudy";
    }
}
