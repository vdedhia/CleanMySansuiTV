package com.gathin.tvhome;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.net.Uri;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Row 1: 4 Material 3 vertical portrait app cards (YouTube, Netflix, Prime Video, JioHotstar).
 * Row 2: Quick Access HDMI & Live TV row (Jio Set-up Box on HDMI 2, HDMI 1, HDMI 3, Live TV).
 * Row 3+: Remaining apps in vertical portrait Material 3 cards.
 */
public class AppAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    private static final String AMAZON_STORE = "com.amazon.venezia";
    private static final String AMAZON_STORE_ACTION = "com.amazon.venezia.ade.FIND_LAUNCH";
    private static final String INPUT_HDMI_2 = "com.mediatek.tvinput/.hdmi.HDMIInputService/HW6";
    private static final String INPUT_HDMI_1 = "com.mediatek.tvinput/.hdmi.HDMIInputService/HW5";
    private static final String INPUT_HDMI_3 = "com.mediatek.tvinput/.hdmi.HDMIInputService/HW7";

    interface TileListener {
        void onTileFocused(int position, View card);
        boolean onTileVerticalKey(int position, int keyCode);
        void onLibraryRequested();
        void onLibraryFocused();
        void onTileLongPress(int position, View card);
        void onLibraryUp();
        void onOpenInput(String inputId);
    }

    static final class Entry {
        static final int APP = 0, HOME_SETTINGS = 1, CARD = 2, EMPTY = 3, INPUT = 4;

        final int kind;
        final String label;
        final ComponentName component;
        final String pkg;
        final Drawable banner;
        final Drawable icon;
        final String name;
        final String inputId;
        final String inputStatus;
        final boolean inputConnected;
        int ambient;
        int[] backdrop;

        Entry(String label, ComponentName component, Drawable banner, Drawable icon) {
            this(APP, label, component, banner, icon, null, 0, null, null, false);
        }

        Entry(int kind, String label, ComponentName component, Drawable banner, Drawable icon, String caption, int accent) {
            this(kind, label, component, banner, icon, caption, accent, null, null, false);
        }

        Entry(String label, String inputId, String inputStatus, boolean connected, String syntheticKey, Context ctx) {
            this(INPUT, label, new ComponentName(ctx, syntheticKey), null, null, inputStatus,
                    connected ? 0xFF22C55E : 0xFFEF4444, inputId, inputStatus, connected);
        }

        Entry(int kind, String label, ComponentName component, Drawable banner, Drawable icon, String caption, int accent,
              String inputId, String inputStatus, boolean inputConnected) {
            this.kind = kind;
            this.label = label;
            this.component = component;
            this.pkg = component.getPackageName();
            this.banner = banner;
            this.icon = icon;
            this.name = caption == null ? label : label + " \u00B7 " + caption;
            this.ambient = accent;
            this.inputId = inputId;
            this.inputStatus = inputStatus;
            this.inputConnected = inputConnected;
        }
    }

    static final float FOCUS_SCALE = 1.07f;
    /** Horizontal 16:9 Material 3 card proportions matching Row 2 width. */
    static final float DESIGN_W_DP = 188f, DESIGN_H_DP = 104f;

    static int tileWidthPx(int innerWidthPx, int columns, float density) {
        int design = Math.round(DESIGN_W_DP * density);
        if (innerWidthPx <= 0 || columns <= 0) return design;
        int cell = innerWidthPx / columns;
        int fit = (int) ((cell - 16 * density) / FOCUS_SCALE);
        return Math.max(Math.round(80 * density), Math.min(design, fit));
    }

    static int tileHeightPx(int tileWidthPx) {
        return Math.round(tileWidthPx * DESIGN_H_DP / DESIGN_W_DP);
    }

    static int itemHeightPx(int tileHeightPx, float density) {
        return tileHeightPx + Math.round(12 * density);
    }

    static int itemHeightPx(int tileHeightPx, boolean dockRow, float density) {
        return itemHeightPx(tileHeightPx, density);
    }

    static int tileWidthPx(int innerWidthPx, int gridHeightPx, int columns, int rowsBelowDock, boolean dockTitle,
                           boolean dockRow, float density) {
        return tileWidthPx(innerWidthPx, columns, density);
    }

    static final float COMPACT_ITEM_EXTRA_DP = 12;
    static final float COMPACT_BOTTOM_ROOM_DP = 12;
    static final float ITEM_EXTRA_DP = 12;
    static final float DOCK_EXTRA_DP = 18;
    static final float BOTTOM_ROOM_DP = 12;
    static final float TITLE_ROOM_DP = 0;
    static final float TOP_ROOM_DP = 8;
    static final float MIN_HEIGHT_FIT = 0.85f;

    private final Context ctx;
    private final int rowsBelowDock;
    private final boolean dockTitle;
    private Map<String, Integer> savedRanks = Collections.emptyMap();
    private int savedDocked = -1;
    private boolean reordering;
    private final TileListener listener;
    private final int dockSize;
    private final boolean dockRow;
    private final boolean singleRow;
    private final float restNameAlpha;
    private final boolean cinematic;
    private final List<String> favourites;
    private final boolean fillDock;
    private int docked, emptySlots;
    private final Set<String> hidden;
    private final Set<String> libraryPreload;
    private final boolean animations;
    private final boolean advancedEffects;
    private final boolean showLibrary;
    private Set<String> leanbackPackages = new HashSet<>();
    private final boolean showHomeSettings;
    private final boolean reducedMotion;
    private final boolean focusOvershoot;
    private final Map<String, String> launchActions;
    private final boolean tileMenu;
    private final Map<String, String> appLabels, appBanners;
    private final boolean uniformTiles;
    private final Set<String> iconTiles;
    private final String liveTvPackage;
    private final List<Entry> items = new ArrayList<>();

    AppAdapter(Context ctx, TileListener listener, int dockSize, Config cfg) {
        this.ctx = ctx;
        this.listener = listener;
        this.dockSize = dockSize;
        this.favourites = cfg.dockApps;
        this.fillDock = cfg.fillDock;
        this.hidden = new HashSet<>(cfg.hiddenApps);
        this.libraryPreload = new HashSet<>(cfg.libraryApps);
        this.animations = cfg.animations;
        this.advancedEffects = cfg.animations && cfg.advancedEffects;
        this.showHomeSettings = cfg.showHomeSettingsShortcut;
        this.showLibrary = LibraryApps.showPill(cfg.appLibrary, cfg.libraryButton, cfg.showLibraryPill);
        this.reducedMotion = cfg.reducedMotion;
        this.focusOvershoot = cfg.focusOvershoot;
        this.rowsBelowDock = cfg.rowsBelowDock;
        this.dockTitle = cfg.dockTitle;
        this.dockRow = cfg.dockRow;
        this.singleRow = cfg.singleRow;
        this.restNameAlpha = 0f;
        this.cinematic = cfg.cinematicHome;
        this.launchActions = cfg.launchActions;
        this.iconTiles = new HashSet<>(Arrays.asList(ctx.getResources().getStringArray(R.array.icon_tiles)));
        this.tileMenu = cfg.tileMenu;
        this.appLabels = cfg.appLabels;
        this.appBanners = cfg.appBanners;
        this.uniformTiles = cfg.uniformTiles;
        this.liveTvPackage = cfg.liveTvPackage;
        setHasStableIds(true);
    }

    void reload(List<Cards.Card> cards, List<ResolveInfo> leanback) {
        PackageManager pm = ctx.getPackageManager();
        List<ResolveInfo> found = new ArrayList<>(leanback);
        ResolveInfo store = pm.resolveActivity(new Intent(AMAZON_STORE_ACTION).setPackage(AMAZON_STORE), 0);
        if (store != null) found.add(store);
        Set<String> tvPackages = new HashSet<>();
        for (ResolveInfo ri : found) if (ri.activityInfo != null) tvPackages.add(ri.activityInfo.packageName);
        leanbackPackages = tvPackages;
        Set<String> added = new HashSet<>(LibraryApps.load(ctx));
        added.addAll(libraryPreload);
        Set<String> removed = LibraryApps.loadRemoved(ctx);
        if (!added.isEmpty()) {
            Set<String> seen = new HashSet<>(tvPackages);
            for (ResolveInfo ri : pm.queryIntentActivities(
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) {
                if (ri.activityInfo != null && added.contains(ri.activityInfo.packageName)
                        && seen.add(ri.activityInfo.packageName)) found.add(ri);
            }
        }
        Map<String, Cards.Card> cardByPkg = new HashMap<>();
        for (Cards.Card c : cards) cardByPkg.put(c.pkg, c);
        List<Entry> fresh = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ResolveInfo ri : found) {
            if (ri.activityInfo == null) continue;
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(ctx.getPackageName()) || !ri.activityInfo.exported
                    || !LibraryApps.visible(tvPackages.contains(pkg), hidden.contains(pkg), added.contains(pkg), removed.contains(pkg))) continue;
            ComponentName component = new ComponentName(pkg, ri.activityInfo.name);
            Cards.Card card = cardByPkg.get(pkg);
            if (card != null && !card.component.equals(component)) continue;
            String label = card != null ? card.label : Cards.cleanLabel(
                    appLabels.containsKey(pkg) ? appLabels.get(pkg) : String.valueOf(ri.loadLabel(pm)), pkg);
            if (!seen.add(pkg + '\n' + label)) continue;
            Drawable banner = bundledBanner(appBanners.get(pkg));
            if (banner == null) banner = loadBanner(pm, ri);
            Drawable icon = ri.loadIcon(pm);
            if (card != null) {
                fresh.add(new Entry(Entry.CARD, label, component, banner, icon, card.caption, card.accent));
            } else {
                fresh.add(new Entry(label, component, banner, icon));
            }
        }
        Collections.sort(fresh, (a, b) -> {
            int saved = Order.compare(savedRanks, a.component.flattenToShortString(), b.component.flattenToShortString());
            if (saved != 0) return saved;
            int fa = favourites.indexOf(a.pkg), fb = favourites.indexOf(b.pkg);
            if (fa >= 0 || fb >= 0) {
                if (fa < 0) return 1;
                if (fb < 0) return -1;
                return Integer.compare(fa, fb);
            }
            boolean ca = a.kind == Entry.CARD, cb = b.kind == Entry.CARD;
            if (ca != cb) return ca ? -1 : 1;
            return a.label.compareToIgnoreCase(b.label);
        });

        docked = 0;
        while (docked < fresh.size() && isDocked(fresh.get(docked))) docked++;
        emptySlots = dockRow && !reordering ? DockSlots.empty(docked, dockSize, fresh.size(), fillDock) : 0;
        for (int i = 0; i < emptySlots; i++) {
            fresh.add(docked + i, new Entry(Entry.EMPTY, "", new ComponentName(ctx, "empty-dock-slot-" + i),
                    null, null, null, 0));
        }

        // Row 2 right below the main apps row: Quick Access to Jio Set-up Box (HDMI 2) & TV Inputs
        if (!reordering && !singleRow) {
            List<Entry> quickInputs = buildQuickInputs();
            int insertAt = Math.min(dockSize, fresh.size());
            fresh.addAll(insertAt, quickInputs);
        }

        items.clear();
        items.addAll(fresh);
        notifyDataSetChanged();
    }

    private List<Entry> buildQuickInputs() {
        TvInputManager tim = (TvInputManager) ctx.getSystemService(Context.TV_INPUT_SERVICE);
        Map<String, String> customLabels = loadHdmiLabels();
        List<Entry> out = new ArrayList<>();
        if (tim != null) {
            try {
                List<TvInputInfo> inputs = new ArrayList<>(tim.getTvInputList());
                Collections.sort(inputs, (a, b) -> String.valueOf(a.loadLabel(ctx))
                        .compareToIgnoreCase(String.valueOf(b.loadLabel(ctx))));
                for (TvInputInfo info : inputs) {
                    if (!info.isPassthroughInput() || info.isHidden(ctx)) continue;
                    if (info.getType() != TvInputInfo.TYPE_HDMI) continue;
                    if (info.getParentId() != null) continue;
                    CharSequence l = info.loadLabel(ctx);
                    String portName = l == null ? "HDMI" : l.toString().trim();
                    if (!portName.toUpperCase(java.util.Locale.ROOT).contains("HDMI")) {
                        portName = "HDMI " + portName;
                    }
                    CharSequence sysCustom = InputNames.tidy(info.loadCustomLabel(ctx));
                    String title = customLabels.get(portName);
                    if (title == null || title.isEmpty()) {
                        title = (sysCustom != null && sysCustom.length() > 0)
                                ? sysCustom.toString()
                                : (INPUT_HDMI_2.equals(info.getId()) ? "Jio Set-up Box" : portName);
                    }
                    out.add(makeInputEntry(title, info.getId(), portName, tim, "input-" + out.size()));
                    if (out.size() >= 3) break;
                }
            } catch (RuntimeException ignored) {
            }
        }
        if (out.isEmpty()) {
            out.add(makeInputEntry("Jio Set-up Box", INPUT_HDMI_2, "HDMI 2", tim, "input-jio"));
            out.add(makeInputEntry("HDMI 1", INPUT_HDMI_1, "HDMI 1", tim, "input-hdmi1"));
            out.add(makeInputEntry("HDMI 3", INPUT_HDMI_3, "HDMI 3", tim, "input-hdmi3"));
        }
        out.add(new Entry("Live TV", "livetv:" + liveTvPackage, "Channels & Tuner", false, "input-livetv", ctx));
        return out;
    }

    private Map<String, String> loadHdmiLabels() {
        Map<String, String> map = new HashMap<>();
        java.io.File cfgFile = new java.io.File(ctx.getExternalFilesDir(null), Config.FILE_NAME);
        if (!cfgFile.isFile() || cfgFile.length() > 64 * 1024) return map;
        try (java.io.InputStream in = new java.io.FileInputStream(cfgFile)) {
            byte[] buf = new byte[(int) cfgFile.length()];
            int n = in.read(buf);
            if (n > 0) {
                org.json.JSONObject j = new org.json.JSONObject(new String(buf, 0, n, java.nio.charset.StandardCharsets.UTF_8));
                org.json.JSONObject labels = j.optJSONObject("hdmi_labels");
                if (labels != null) {
                    java.util.Iterator<String> keys = labels.keys();
                    while (keys.hasNext()) {
                        String k = keys.next();
                        String v = labels.optString(k, "").trim();
                        if (!v.isEmpty()) map.put(k, v);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return map;
    }

    private Entry makeInputEntry(String title, String inputId, String portName, TvInputManager tim, String key) {
        boolean connected = false;
        String status = portName;
        if (tim != null) {
            try {
                int state = tim.getInputState(inputId);
                if (state == TvInputManager.INPUT_STATE_CONNECTED) {
                    connected = true;
                    status = "\u25CF Connected \u00B7 " + portName;
                } else if (state == TvInputManager.INPUT_STATE_CONNECTED_STANDBY) {
                    status = "Standby \u00B7 " + portName;
                } else {
                    status = "No signal \u00B7 " + portName;
                }
            } catch (RuntimeException ignored) {
            }
        }
        return new Entry(title, inputId, status, connected, key, ctx);
    }

    private Drawable bundledBanner(String name) {
        if (name == null || !name.startsWith("banner_")) return null;
        int id = ctx.getResources().getIdentifier(name, "drawable", ctx.getPackageName());
        return id != 0 ? ctx.getDrawable(id) : null;
    }

    private Drawable loadBanner(PackageManager pm, ResolveInfo ri) {
        int id = ri.activityInfo.banner;
        if (id == 0) id = ri.activityInfo.applicationInfo.banner;
        Drawable banner = null;
        if (id != 0) {
            try {
                Resources resources = pm.getResourcesForApplication(ri.activityInfo.applicationInfo);
                int density = Math.max(DisplayMetrics.DENSITY_XHIGH, ctx.getResources().getDisplayMetrics().densityDpi);
                banner = resources.getDrawableForDensity(id, density, null);
            } catch (PackageManager.NameNotFoundException | Resources.NotFoundException ignored) {
            }
        }
        if (banner == null) banner = ri.activityInfo.loadBanner(pm);
        return banner != null && isBannerShaped(banner.getIntrinsicWidth(), banner.getIntrinsicHeight()) ? banner : null;
    }

    static boolean isBannerShaped(int width, int height) {
        return width <= 0 || height <= 0 || width >= height * 1.4f;
    }

    void clear() {
        items.clear();
        notifyDataSetChanged();
    }

    @Override
    public int getItemViewType(int position) {
        if (isLibraryAt(position)) return 1;
        if (position >= 0 && position < items.size() && items.get(position).kind == Entry.INPUT) return 2;
        return 0;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        if (viewType == 1) {
            View row = LayoutInflater.from(ctx).inflate(R.layout.row_app_library, parent, false);
            View button = row.findViewById(R.id.btnLibrary);
            button.setOnClickListener(v -> listener.onLibraryRequested());
            button.setOnFocusChangeListener((v, focused) -> { if (focused) listener.onLibraryFocused(); });
            button.setOnKeyListener((v, key, event) -> {
                if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                if (key == KeyEvent.KEYCODE_DPAD_UP) listener.onLibraryUp();
                return key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN
                        || key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT;
            });
            return new RecyclerView.ViewHolder(row) { };
        }
        float density = parent.getResources().getDisplayMetrics().density;
        int width = parent.getWidth() > 0 ? parent.getWidth() : parent.getMeasuredWidth();
        int inner = width - parent.getPaddingLeft() - parent.getPaddingRight();
        if (viewType == 2) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_input_tile, parent, false);
            View card = v.findViewById(R.id.card);
            if (inner > 0 && dockSize > 0) {
                int w = Math.max(Math.round(140 * density), (inner / dockSize) - Math.round(18 * density));
                ViewGroup.LayoutParams lp = card.getLayoutParams();
                lp.width = w;
                card.setLayoutParams(lp);
            }
            return new InputHolder(v, listener, animations, reducedMotion);
        }

        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_app, parent, false);
        int w = tileWidthPx(inner, dockSize, density), h = tileHeightPx(w);
        View card = v.findViewById(R.id.card);
        ViewGroup.LayoutParams cardLp = card.getLayoutParams();
        cardLp.width = w;
        cardLp.height = h;
        card.setLayoutParams(cardLp);
        View name = v.findViewById(R.id.name);
        ViewGroup.MarginLayoutParams nameLp = (ViewGroup.MarginLayoutParams) name.getLayoutParams();
        nameLp.width = w;
        nameLp.topMargin = h + Math.round(6 * density);
        name.setLayoutParams(nameLp);
        return new Holder(v, listener, animations, advancedEffects, reducedMotion, 0.82f, focusOvershoot);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        if (isLibraryAt(position)) return;
        Entry e = items.get(position);
        if (holder instanceof InputHolder) {
            InputHolder ih = (InputHolder) holder;
            ih.title.setText(e.label);
            ih.status.setText(e.inputStatus);
            ih.status.setTextColor(e.inputConnected ? 0xFF4ADE80 : 0xB3FFFFFF);
            ih.icon.setImageResource(e.inputId != null && e.inputId.startsWith("livetv:")
                    ? R.drawable.ic_livetv : R.drawable.ic_hdmi_box);
            ih.card.setOnClickListener(v -> {
                if (e.inputId != null && e.inputId.startsWith("livetv:")) {
                    launchLiveTv();
                } else if (e.inputId != null) {
                    listener.onOpenInput(e.inputId);
                }
            });
            return;
        }
        Holder h = (Holder) holder;
        if (e.kind == Entry.EMPTY) {
            h.card.setVisibility(View.INVISIBLE);
            h.card.setFocusable(false);
            h.banner.setImageDrawable(null);
            h.icon.setImageDrawable(null);
            h.card.setOnClickListener(null);
            h.card.setOnLongClickListener(null);
            return;
        }
        h.card.setVisibility(View.VISIBLE);
        h.card.setFocusable(true);
        h.inDock = DockSlots.inDockRow(dockRow, singleRow, position, dockSize);
        boolean focused = h.card.isFocused();
        h.card.setScaleX(focused && animations ? focusScale() : 1f);
        h.card.setScaleY(focused && animations ? focusScale() : 1f);
        h.card.setTranslationZ(focused ? 8f * ctx.getResources().getDisplayMetrics().density : 0f);
        h.name.setText(e.name);
        h.name.setVisibility(View.VISIBLE);
        h.name.setAlpha(focused ? 1f : 0.82f);

        if (e.backdrop == null) e.backdrop = backdrop(e.icon != null ? e.icon : e.banner, ambientColorAt(position));
        GradientDrawable cardBg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, e.backdrop);
        cardBg.setCornerRadius(cornerRadius(h.card.getLayoutParams().width, ctx.getResources().getDisplayMetrics().density));
        cardBg.setStroke(Math.round(ctx.getResources().getDisplayMetrics().density), 0x2EFFFFFF);
        h.card.setBackground(cardBg);

        if (e.banner != null) {
            h.icon.setImageDrawable(null);
            h.fallbackRow.setVisibility(View.GONE);
            h.banner.setImageDrawable(e.banner);
            h.banner.setVisibility(View.VISIBLE);
        } else {
            h.banner.setImageDrawable(null);
            h.banner.setVisibility(View.GONE);
            h.icon.setImageDrawable(e.icon);
            h.label.setText(e.label);
            h.fallbackRow.setVisibility(View.VISIBLE);
        }

        h.card.setOnClickListener(v -> launch(e));
        h.card.setOnLongClickListener(v -> {
            if (tileMenu) {
                int pos = h.getBindingAdapterPosition();
                if (pos != RecyclerView.NO_POSITION) listener.onTileLongPress(pos, v);
                return true;
            }
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + e.pkg));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                ctx.startActivity(i);
            } catch (ActivityNotFoundException ignored) {
            }
            return true;
        });
    }

    private void launchLiveTv() {
        PackageManager pm = ctx.getPackageManager();
        Intent i = liveTvPackage != null && !liveTvPackage.isEmpty() ? pm.getLeanbackLaunchIntentForPackage(liveTvPackage) : null;
        if (i == null && liveTvPackage != null && !liveTvPackage.isEmpty()) i = pm.getLaunchIntentForPackage(liveTvPackage);
        if (i != null) {
            try {
                ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return;
            } catch (Exception ignored) {
            }
        }
        Toast.makeText(ctx, R.string.not_available, Toast.LENGTH_SHORT).show();
    }

    @SuppressWarnings("deprecation")
    private void launch(Entry e) {
        if (e.kind == Entry.HOME_SETTINGS) {
            ctx.startActivity(new Intent(ctx, HomeSettingsActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return;
        }
        Intent i = new Intent(Intent.ACTION_MAIN)
                .setComponent(e.component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        if (leanbackPackages.contains(e.pkg)) i.addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        String action = launchActions.get(e.pkg);
        if (action == null && AMAZON_STORE.equals(e.pkg)) action = AMAZON_STORE_ACTION;
        String inputId = LaunchActions.inputId(action);
        if (inputId != null) {
            listener.onOpenInput(inputId);
            return;
        }
        if (action != null) {
            Intent byAction = LaunchActions.intent(e.pkg, action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (ctx.getPackageManager().resolveActivity(byAction, 0) != null) i = byAction;
        }
        try {
            ctx.startActivity(i);
            if (cinematic) LastOpened.record(ctx, e.pkg);
        } catch (Exception ex) {
            Toast.makeText(ctx, ctx.getString(R.string.cant_open, e.label), Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public int getItemCount() {
        return items.size() + (showLibrary ? 1 : 0);
    }

    int appCount() { return items.size(); }

    boolean isLibraryAt(int position) { return showLibrary && position == items.size(); }

    boolean isInputAt(int position) {
        return position >= 0 && position < items.size() && items.get(position).kind == Entry.INPUT;
    }

    String subtitleAt(int position) {
        return position >= 0 && position < items.size() ? items.get(position).inputStatus : null;
    }

    boolean containsPackage(String pkg) {
        for (Entry entry : items) if (entry.pkg.equals(pkg)) return true;
        return false;
    }

    @Override
    public long getItemId(int position) {
        return isLibraryAt(position) ? Long.MIN_VALUE : items.get(position).component.flattenToShortString().hashCode();
    }

    void setSavedOrder(Map<String, Integer> ranks, int docked) {
        savedRanks = ranks;
        savedDocked = docked;
    }

    private boolean isDocked(Entry e) {
        if (savedDocked < 0) return favourites.contains(e.pkg);
        Integer rank = savedRanks.get(e.component.flattenToShortString());
        return rank != null && rank < savedDocked;
    }

    void setReordering(boolean on) {
        reordering = on;
    }

    boolean hasEmptySlots() {
        return emptySlots > 0;
    }

    int movableCount() {
        int n = items.size();
        return n > 0 && items.get(n - 1).kind == Entry.HOME_SETTINGS ? n - 1 : n;
    }

    List<String> movableKeys() {
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < movableCount(); i++) {
            Entry e = items.get(i);
            if (e.kind != Entry.EMPTY && e.kind != Entry.INPUT) keys.add(e.component.flattenToShortString());
        }
        return keys;
    }

    void move(int from, int to) {
        if (from == to || from < 0 || to < 0 || from >= movableCount() || to >= movableCount()) return;
        items.add(to, items.remove(from));
        notifyItemMoved(from, to);
    }

    String keyAt(int position) {
        return position >= 0 && position < items.size() ? items.get(position).component.flattenToShortString() : null;
    }

    int positionOf(String key) {
        if (key == null) return -1;
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).component.flattenToShortString().equals(key)) return i;
        }
        return -1;
    }

    int dockFilled() {
        return emptySlots > 0 ? docked : dockSize;
    }

    int focusablePosition(int position) {
        return DockSlots.focusable(position, docked, emptySlots);
    }

    String labelAt(int position) {
        return position >= 0 && position < items.size() ? items.get(position).label : "";
    }

    String packageAt(int position) {
        return position >= 0 && position < items.size() ? items.get(position).pkg : null;
    }

    Drawable artworkAt(int position) {
        if (position < 0 || position >= items.size()) return null;
        Entry e = items.get(position);
        return e.banner != null ? e.banner : e.icon;
    }

    float focusScale() {
        return !animations ? 1f : FOCUS_SCALE;
    }

    int ambientColorAt(int position) {
        if (position < 0 || position >= items.size()) return 0xFFEF4444;
        Entry e = items.get(position);
        if (e.ambient == 0) {
            e.ambient = vividColor(e.banner != null ? e.banner : e.icon);
        }
        return e.ambient;
    }

    private static int[] backdrop(Drawable live, int fallback) {
        float[] hsv = new float[3];
        Color.colorToHSV(fallback, hsv);
        hsv[1] = Math.min(0.65f, Math.max(0.20f, hsv[1]));
        hsv[2] = 0.28f;
        int top = Color.HSVToColor(hsv);
        hsv[2] = 0.12f;
        return new int[]{top, Color.HSVToColor(hsv)};
    }

    static float vividScore(int argb) {
        int pr = (argb >> 16) & 0xFF, pg = (argb >> 8) & 0xFF, pb = argb & 0xFF;
        int max = Math.max(pr, Math.max(pg, pb));
        int min = Math.min(pr, Math.min(pg, pb));
        float sat = max == 0 ? 0f : (max - min) / (float) max;
        float val = max / 255f;
        return sat * Math.min(1f, val * 1.4f);
    }

    private static int vividColor(Drawable live) {
        if (live == null) return 0xFFEF4444;
        Drawable d = live.getConstantState() != null ? live.getConstantState().newDrawable().mutate() : live;
        Rect saved = new Rect(d.getBounds());
        int n = 32;
        Bitmap bmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        d.setBounds(0, 0, n, n);
        d.draw(c);
        d.setBounds(saved);
        int[] px = new int[n * n];
        bmp.getPixels(px, 0, n, 0, 0, n, n);
        bmp.recycle();
        float[] hsv = new float[3];
        int best = 0xFFEF4444;
        float bestScore = -1f;
        for (int p : px) {
            float score = vividScore(p);
            if (score > bestScore) {
                bestScore = score;
                best = p;
            }
        }
        Color.colorToHSV(best, hsv);
        hsv[1] = Math.min(1f, hsv[1] * 1.1f);
        hsv[2] = Math.max(0.55f, hsv[2]);
        return Color.HSVToColor(hsv);
    }

    static float cornerRadius(int tileWidthPx, float density) {
        return 18f * density * Math.min(1f, Math.max(0.75f, tileWidthPx / (DESIGN_W_DP * density)));
    }

    static final class InputHolder extends RecyclerView.ViewHolder {
        final View card;
        final ImageView icon;
        final TextView title;
        final TextView status;

        InputHolder(View v, TileListener listener, boolean animations, boolean reducedMotion) {
            super(v);
            card = v.findViewById(R.id.card);
            icon = v.findViewById(R.id.inputIcon);
            title = v.findViewById(R.id.inputTitle);
            status = v.findViewById(R.id.inputStatus);
            final float density = v.getResources().getDisplayMetrics().density;
            card.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), 18f * density);
                }
            });
            card.setClipToOutline(true);
            card.setOnHoverListener((view, event) -> {
                if (event.getActionMasked() == MotionEvent.ACTION_HOVER_ENTER && !view.isFocused()) {
                    view.requestFocus();
                }
                return false;
            });
            card.setOnKeyListener((view, keyCode, event) -> {
                if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                if (keyCode != KeyEvent.KEYCODE_DPAD_UP && keyCode != KeyEvent.KEYCODE_DPAD_DOWN
                        && keyCode != KeyEvent.KEYCODE_DPAD_LEFT && keyCode != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
                int pos = getBindingAdapterPosition();
                return listener != null && pos != RecyclerView.NO_POSITION && listener.onTileVerticalKey(pos, keyCode);
            });
            card.setOnFocusChangeListener((view, focused) -> {
                view.animate().cancel();
                float s = focused && animations ? 1.05f : 1f;
                if (!animations || reducedMotion) {
                    view.setScaleX(s);
                    view.setScaleY(s);
                } else {
                    view.animate().scaleX(s).scaleY(s).setDuration(150).setInterpolator(new DecelerateInterpolator()).start();
                }
                int pos = getBindingAdapterPosition();
                if (focused && listener != null && pos != RecyclerView.NO_POSITION) {
                    listener.onTileFocused(pos, view);
                }
            });
        }
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final View card;
        final View fallbackRow;
        final ImageView banner;
        final ImageView icon;
        final TextView label;
        final TextView name;
        final boolean animations;
        final boolean advancedEffects;
        final boolean reducedMotion;
        final float restNameAlpha;
        final boolean overshoot;
        boolean inDock;

        Holder(View v, TileListener listener, boolean animations, boolean advancedEffects,
               boolean reducedMotion, float restNameAlpha, boolean overshoot) {
            super(v);
            card = v.findViewById(R.id.card);
            fallbackRow = v.findViewById(R.id.fallbackRow);
            banner = v.findViewById(R.id.banner);
            icon = v.findViewById(R.id.icon);
            label = v.findViewById(R.id.label);
            name = v.findViewById(R.id.name);
            this.animations = animations;
            this.advancedEffects = advancedEffects;
            this.reducedMotion = reducedMotion;
            this.restNameAlpha = restNameAlpha;
            this.overshoot = overshoot;

            final float density = v.getResources().getDisplayMetrics().density;
            card.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), cornerRadius(view.getWidth(), density));
                }
            });
            card.setClipToOutline(true);

            card.setOnHoverListener((view, event) -> {
                if (event.getActionMasked() == MotionEvent.ACTION_HOVER_ENTER && !view.isFocused()) {
                    view.requestFocus();
                }
                return false;
            });

            card.setOnKeyListener((view, keyCode, event) -> {
                if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                if (keyCode != KeyEvent.KEYCODE_DPAD_UP && keyCode != KeyEvent.KEYCODE_DPAD_DOWN
                        && keyCode != KeyEvent.KEYCODE_DPAD_LEFT && keyCode != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
                int pos = getBindingAdapterPosition();
                return listener != null && pos != RecyclerView.NO_POSITION && listener.onTileVerticalKey(pos, keyCode);
            });

            card.setOnFocusChangeListener((view, focused) -> {
                view.animate().cancel();
                float s = focused && animations ? FOCUS_SCALE : 1f;
                if (!animations) {
                    view.setScaleX(1f);
                    view.setScaleY(1f);
                } else if (reducedMotion) {
                    view.animate().scaleX(s).scaleY(s).setDuration(focused ? 80 : 60)
                            .setInterpolator(new DecelerateInterpolator()).start();
                    name.setAlpha(focused ? 1f : restNameAlpha);
                } else {
                    view.animate().scaleX(s).scaleY(s)
                            .setDuration(focused ? 120 : 90)
                            .setInterpolator(new DecelerateInterpolator(1.4f))
                            .start();
                    name.setAlpha(focused ? 1f : restNameAlpha);
                }
                int pos = getBindingAdapterPosition();
                if (focused && listener != null && pos != RecyclerView.NO_POSITION) {
                    listener.onTileFocused(pos, view);
                }
            });
        }
    }
}
