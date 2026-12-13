package com.cleantv.companion;

import android.Manifest;
import android.animation.ObjectAnimator;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import com.cleantv.companion.adb.AdbClient;
import com.cleantv.companion.adb.AdbKeyManager;
import com.cleantv.companion.adb.TvDiscovery;
import com.cleantv.companion.databinding.ActivityMainBinding;
import com.cleantv.companion.databinding.ItemDebloatCandidateBinding;
import com.cleantv.companion.tv.BackupManager;
import com.cleantv.companion.tv.DebloatCatalog;
import com.cleantv.companion.tv.LauncherInstaller;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public class MainActivity extends AppCompatActivity {

    private static final int TOTAL_STEPS = 5;
    private static final int ADB_PORT = 5555;

    private ActivityMainBinding b;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private TvDiscovery discovery;
    private AdbKeyManager keyManager;
    private AdbClient adb;
    private AdbClient.TvInfo connectedTv;
    private String connectedHost = "";

    private BackupManager.BackupEntry currentBackup;
    private final List<DebloatCatalog.Candidate> currentCandidates = new ArrayList<>();
    private int currentStep = 1;
    private boolean debloatLoadedForHost = false;

    private final ActivityResultLauncher<String> nearbyWifiPermLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> startDiscovery());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        b = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());

        discovery = new TvDiscovery(this);
        setupListeners();
        setupBackNavigation();
        showStep(1);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (discovery != null) discovery.stop();
        executor.execute(() -> {
            if (adb != null) adb.close();
        });
        executor.shutdown();
    }

    private void setupBackNavigation() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (currentStep > 1) {
                    showStep(currentStep - 1);
                } else {
                    finish();
                }
            }
        });
    }

    private void setupListeners() {
        b.btnPrevStep.setOnClickListener(v -> {
            if (currentStep > 1) showStep(currentStep - 1);
        });

        b.btnNextStep.setOnClickListener(v -> {
            if (currentStep < TOTAL_STEPS) {
                if (currentStep >= 2 && (adb == null || !adb.isConnected())) {
                    Toast.makeText(this, "Please connect to your TV first in Step 2.", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (currentStep == 3 && currentBackup == null) {
                    new MaterialAlertDialogBuilder(this)
                            .setTitle("Backup Recommended")
                            .setMessage("Save a full backup of your TV before disabling anything? It takes ~3 seconds.")
                            .setPositiveButton("Create Backup", (d, w) -> runBackup(true))
                            .setNegativeButton("Skip Backup", (d, w) -> showStep(4))
                            .show();
                    return;
                }
                showStep(currentStep + 1);
            } else {
                new MaterialAlertDialogBuilder(this)
                        .setTitle("All Set!")
                        .setMessage("Your TV has been backed up and cleaned. You can return any time and tap Restore in the top corner to re-enable any package or bring back the stock home screen.")
                        .setPositiveButton("Close", (d, w) -> finish())
                        .setNegativeButton("Stay Here", null)
                        .show();
            }
        });

        b.btnRescanTv.setOnClickListener(v -> ensureDiscoveryWithPermission());
        b.btnConnectTv.setOnClickListener(v -> {
            String host = textOf(b.inputTvIp);
            if (host.isEmpty()) {
                b.inputTvIp.setError("Enter TV IP address (e.g. 192.168.1.45)");
                return;
            }
            connectToTv(host, ADB_PORT);
        });

        b.btnRunBackup.setOnClickListener(v -> runBackup(false));
        b.btnShareBackup.setOnClickListener(v -> shareCurrentBackup());
        b.btnApplyDebloat.setOnClickListener(v -> applySelectedDebloat());
        b.btnInstallLauncher.setOnClickListener(v -> installLauncher());
        b.btnCheckPortClosed.setOnClickListener(v -> checkPort5555Closed());
        b.btnRestoreTop.setOnClickListener(v -> openRestoreDialog());
    }

    private void showStep(int step) {
        currentStep = Math.max(1, Math.min(TOTAL_STEPS, step));

        b.panelStep1.setVisibility(currentStep == 1 ? View.VISIBLE : View.GONE);
        b.panelStep2.setVisibility(currentStep == 2 ? View.VISIBLE : View.GONE);
        b.panelStep3.setVisibility(currentStep == 3 ? View.VISIBLE : View.GONE);
        b.panelStep4.setVisibility(currentStep == 4 ? View.VISIBLE : View.GONE);
        b.panelStep5.setVisibility(currentStep == 5 ? View.VISIBLE : View.GONE);

        b.stepScroll.post(() -> b.stepScroll.scrollTo(0, 0));

        updateBottomProgressBar(currentStep);

        if (currentStep == 2) {
            ensureDiscoveryWithPermission();
        } else {
            discovery.stop();
        }

        if (currentStep == 4 && adb != null && adb.isConnected() && !debloatLoadedForHost) {
            loadDebloatCandidates();
        }
    }

    private void updateBottomProgressBar(int step) {
        String stepTitle;
        switch (step) {
            case 1:
                stepTitle = getString(R.string.step_1_title);
                break;
            case 2:
                stepTitle = getString(R.string.step_2_title);
                break;
            case 3:
                stepTitle = getString(R.string.step_3_title);
                break;
            case 4:
                stepTitle = getString(R.string.step_4_title);
                break;
            default:
                stepTitle = getString(R.string.step_5_title);
                break;
        }
        int targetPct = (step * 100) / TOTAL_STEPS;
        b.txtStepProgress.setText(String.format(Locale.US, "Step %d of %d — %s", step, TOTAL_STEPS, stepTitle));
        b.txtStepPercent.setText(String.format(Locale.US, "%d%%", targetPct));

        ObjectAnimator anim = ObjectAnimator.ofInt(b.bottomProgress, "progress", b.bottomProgress.getProgress(), targetPct);
        anim.setDuration(260);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.start();

        b.btnPrevStep.setEnabled(step > 1);
        b.btnNextStep.setText(step == TOTAL_STEPS ? R.string.finish_btn : R.string.next_btn);
        updateStepNavigationAvailability();
    }

    private void updateStepNavigationAvailability() {
        boolean connected = adb != null && adb.isConnected();
        if (currentStep == 2) {
            b.btnNextStep.setEnabled(connected);
        } else {
            b.btnNextStep.setEnabled(true);
        }
    }

    private void ensureDiscoveryWithPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && ContextCompat.checkSelfPermission(this, Manifest.permission.NEARBY_WIFI_DEVICES)
                != PackageManager.PERMISSION_GRANTED) {
            nearbyWifiPermLauncher.launch(Manifest.permission.NEARBY_WIFI_DEVICES);
            return;
        }
        startDiscovery();
    }

    private void startDiscovery() {
        discovery.start(devices -> main.post(() -> renderDiscoveredDevices(devices)));
    }

    private void renderDiscoveredDevices(List<TvDiscovery.DiscoveredTv> devices) {
        b.discoveredContainer.removeAllViews();
        if (devices == null || devices.isEmpty()) {
            b.tvScanEmpty.setVisibility(View.VISIBLE);
            return;
        }
        b.tvScanEmpty.setVisibility(View.GONE);
        for (TvDiscovery.DiscoveredTv tv : devices) {
            MaterialButton chipBtn = new MaterialButton(
                    this,
                    null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle
            );
            String suffix = tv.adbReady ? " (ADB ready)" : " (enable USB debugging)";
            chipBtn.setText(String.format(Locale.US, "%s — %s%s", tv.name, tv.ip, suffix));
            chipBtn.setAllCaps(false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
            );
            lp.topMargin = dp(6);
            chipBtn.setLayoutParams(lp);
            chipBtn.setOnClickListener(v -> {
                b.inputTvIp.setText(tv.ip);
                connectToTv(tv.ip, ADB_PORT);
            });
            b.discoveredContainer.addView(chipBtn);
        }
    }

    private void connectToTv(String host, int port) {
        setConnectionStatus(true, "Connecting to " + host + ":" + port + "…");
        b.btnConnectTv.setEnabled(false);

        executor.execute(() -> {
            try {
                if (keyManager == null) {
                    keyManager = AdbKeyManager.loadOrCreate(getApplicationContext());
                }
                if (adb != null) adb.close();

                AdbClient client = new AdbClient(host, port, keyManager);
                client.connect(() -> main.post(() -> setConnectionStatus(
                        true,
                        "Look at your TV screen and choose \"Always allow from this computer\", then press OK."
                )));

                AdbClient.TvInfo info = client.probe();
                adb = client;
                connectedTv = info;
                connectedHost = host;
                debloatLoadedForHost = false;

                main.post(() -> {
                    b.btnConnectTv.setEnabled(true);
                    b.topTvBadge.setText(String.format(Locale.US, "TV: %s (Android %s)", info.displayTitle(), info.androidVersion));
                    setConnectionStatus(true, String.format(
                            Locale.US,
                            "Connected to %s\nAndroid %s (API %d) • Build %s",
                            info.displayTitle(), info.androidVersion, info.sdkInt, info.buildId
                    ));
                    updateStepNavigationAvailability();
                });
            } catch (Exception e) {
                main.post(() -> {
                    b.btnConnectTv.setEnabled(true);
                    setConnectionStatus(true, "Connection failed: " + friendlyError(e)
                            + "\n\nTip: Confirm USB debugging is ON on the TV and both devices are on the same Wi-Fi.");
                    updateStepNavigationAvailability();
                });
            }
        });
    }

    private void setConnectionStatus(boolean visible, String msg) {
        b.cardConnectStatus.setVisibility(visible ? View.VISIBLE : View.GONE);
        b.txtConnectStatus.setText(msg);
    }

    private void runBackup(boolean advanceAfter) {
        if (adb == null || !adb.isConnected() || connectedTv == null) {
            Toast.makeText(this, "Connect to your TV first.", Toast.LENGTH_SHORT).show();
            return;
        }
        b.btnRunBackup.setEnabled(false);
        b.txtBackupStatus.setText("Saving package list, disabled apps, build info, and system settings…");

        executor.execute(() -> {
            try {
                BackupManager.BackupEntry entry = BackupManager.createFullBackup(
                        getApplicationContext(), adb, connectedTv
                );
                currentBackup = entry;
                main.post(() -> {
                    b.btnRunBackup.setEnabled(true);
                    b.btnShareBackup.setEnabled(true);
                    b.txtBackupStatus.setText(String.format(
                            Locale.US,
                            "Backup saved (%s)\nModel: %s\nStock Home: %s",
                            entry.createdAt,
                            entry.model,
                            entry.stockLauncher == null || entry.stockLauncher.isEmpty() ? "(detected at backup)" : entry.stockLauncher
                    ));
                    if (advanceAfter) showStep(4);
                });
            } catch (Exception e) {
                main.post(() -> {
                    b.btnRunBackup.setEnabled(true);
                    b.txtBackupStatus.setText("Backup failed: " + friendlyError(e));
                });
            }
        });
    }

    private void shareCurrentBackup() {
        if (currentBackup == null || !currentBackup.dir.isDirectory()) {
            Toast.makeText(this, "Create a backup first.", Toast.LENGTH_SHORT).show();
            return;
        }
        b.btnShareBackup.setEnabled(false);
        executor.execute(() -> {
            try {
                File zipFile = new File(BackupManager.backupsRoot(getApplicationContext()), currentBackup.dir.getName() + ".zip");
                zipDirectory(currentBackup.dir, zipFile);
                Uri uri = FileProvider.getUriForFile(
                        MainActivity.this,
                        getPackageName() + ".fileprovider",
                        zipFile
                );
                main.post(() -> {
                    b.btnShareBackup.setEnabled(true);
                    Intent share = new Intent(Intent.ACTION_SEND);
                    share.setType("application/zip");
                    share.putExtra(Intent.EXTRA_STREAM, uri);
                    share.putExtra(Intent.EXTRA_SUBJECT, "Clean My Sansui TV Backup - " + currentBackup.model);
                    share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(share, "Save or Share TV Backup"));
                });
            } catch (Exception e) {
                main.post(() -> {
                    b.btnShareBackup.setEnabled(true);
                    Toast.makeText(MainActivity.this, "Share failed: " + friendlyError(e), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void loadDebloatCandidates() {
        if (adb == null || !adb.isConnected()) return;
        b.debloatListContainer.removeAllViews();
        b.txtDebloatResult.setText("Scanning TV packages…");
        b.btnApplyDebloat.setEnabled(false);

        executor.execute(() -> {
            try {
                String out = adb.shell("pm list packages -e");
                List<String> enabled = new ArrayList<>();
                for (String line : out.split("\n")) {
                    String trimmed = line.trim();
                    if (trimmed.startsWith("package:")) {
                        enabled.add(trimmed.substring("package:".length()).trim());
                    }
                }
                List<DebloatCatalog.Candidate> matched = DebloatCatalog.match(enabled);
                String curDnsMode = adb.shell("settings get global private_dns_mode").trim();
                String curDnsHost = adb.shell("settings get global private_dns_specifier").trim();

                main.post(() -> {
                    debloatLoadedForHost = true;
                    currentCandidates.clear();
                    currentCandidates.addAll(matched);
                    renderCandidates(matched);
                    if ("hostname".equals(curDnsMode) && curDnsHost.contains("adguard")) {
                        b.switchAdGuardDns.setChecked(true);
                    }
                    b.btnApplyDebloat.setEnabled(true);
                    b.txtDebloatResult.setText(matched.isEmpty()
                            ? "Your TV already looks clean — no known bloat or tracking packages are currently enabled."
                            : String.format(Locale.US, "Found %d removable ad/bloat items (core TV, HDMI, Bluetooth, Play Store stay protected).", matched.size()));
                });
            } catch (Exception e) {
                main.post(() -> {
                    b.btnApplyDebloat.setEnabled(true);
                    b.txtDebloatResult.setText("Could not inspect TV packages: " + friendlyError(e));
                });
            }
        });
    }

    private void renderCandidates(List<DebloatCatalog.Candidate> matched) {
        b.debloatListContainer.removeAllViews();
        DebloatCatalog.Category lastCat = null;
        LayoutInflater inflater = LayoutInflater.from(this);

        for (DebloatCatalog.Candidate item : matched) {
            if (item.category != lastCat) {
                lastCat = item.category;
                TextView header = new TextView(this);
                header.setText(item.category.title);
                header.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                );
                lp.topMargin = dp(12);
                lp.bottomMargin = dp(4);
                header.setLayoutParams(lp);
                b.debloatListContainer.addView(header);
            }
            ItemDebloatCandidateBinding row = ItemDebloatCandidateBinding.inflate(inflater, b.debloatListContainer, false);
            row.txtPkgTitle.setText(item.pkg);
            row.txtPkgDesc.setText(item.description);
            row.chkCandidate.setChecked(item.selected);
            row.chkCandidate.setOnCheckedChangeListener((btn, checked) -> item.selected = checked);
            row.getRoot().setOnClickListener(v -> row.chkCandidate.toggle());
            b.debloatListContainer.addView(row.getRoot());
        }
    }

    private void applySelectedDebloat() {
        if (adb == null || !adb.isConnected()) {
            Toast.makeText(this, "Connect to your TV first.", Toast.LENGTH_SHORT).show();
            return;
        }
        boolean enableAdGuard = b.switchAdGuardDns.isChecked();
        List<DebloatCatalog.Candidate> selected = new ArrayList<>();
        for (DebloatCatalog.Candidate c : currentCandidates) {
            if (c.selected && !DebloatCatalog.isProtected(c.pkg)) {
                selected.add(c);
            }
        }

        b.btnApplyDebloat.setEnabled(false);
        b.txtDebloatResult.setText("Applying changes on TV…");

        executor.execute(() -> {
            try {
                if (currentBackup == null && connectedTv != null) {
                    currentBackup = BackupManager.createFullBackup(getApplicationContext(), adb, connectedTv);
                }

                List<String> newlyDisabled = new ArrayList<>();
                int failed = 0;
                for (DebloatCatalog.Candidate c : selected) {
                    if (DebloatCatalog.isProtected(c.pkg)) continue;
                    String out = adb.shell("pm disable-user --user 0 " + c.pkg).trim();
                    if (out.contains("disabled") || out.contains("new state")) {
                        newlyDisabled.add(c.pkg);
                    } else {
                        failed++;
                    }
                }

                if (enableAdGuard) {
                    adb.shell("settings put global private_dns_mode hostname");
                    adb.shell("settings put global private_dns_specifier dns.adguard-dns.com");
                } else {
                    adb.shell("settings put global private_dns_mode opportunistic");
                }

                if (currentBackup != null && !newlyDisabled.isEmpty()) {
                    BackupManager.recordDisabledPackages(currentBackup.dir, newlyDisabled, null);
                }

                int finalFailed = failed;
                debloatLoadedForHost = false;
                main.post(() -> {
                    b.btnApplyDebloat.setEnabled(true);
                    b.txtDebloatResult.setText(String.format(
                            Locale.US,
                            "Done! Disabled %d package(s)%s.\nPrivate DNS: %s",
                            newlyDisabled.size(),
                            finalFailed > 0 ? " (" + finalFailed + " skipped by TV firmware)" : "",
                            enableAdGuard ? "AdGuard DNS active (dns.adguard-dns.com)" : "Automatic"
                    ));
                    loadDebloatCandidates();
                });
            } catch (Exception e) {
                main.post(() -> {
                    b.btnApplyDebloat.setEnabled(true);
                    b.txtDebloatResult.setText("Failed while applying debloat: " + friendlyError(e));
                });
            }
        });
    }

    private void installLauncher() {
        if (adb == null || !adb.isConnected() || connectedTv == null) {
            Toast.makeText(this, "Connect to your TV first.", Toast.LENGTH_SHORT).show();
            return;
        }
        String city = textOf(b.inputWeatherCity);
        String hdmi2 = textOf(b.inputHdmi2Label);

        b.btnInstallLauncher.setEnabled(false);
        b.txtLauncherStatus.setText("Preparing CleanTV Home install…");

        executor.execute(() -> {
            try {
                if (currentBackup == null) {
                    currentBackup = BackupManager.createFullBackup(getApplicationContext(), adb, connectedTv);
                }
                String result = LauncherInstaller.installAndSwitchHome(
                        getApplicationContext(),
                        adb,
                        connectedTv,
                        currentBackup.dir,
                        city,
                        hdmi2,
                        (pct, msg) -> main.post(() -> b.txtLauncherStatus.setText(String.format(Locale.US, "%s (%d%%)", msg, pct)))
                );
                main.post(() -> {
                    b.btnInstallLauncher.setEnabled(true);
                    b.txtLauncherStatus.setText(result);
                });
            } catch (Exception e) {
                main.post(() -> {
                    b.btnInstallLauncher.setEnabled(true);
                    b.txtLauncherStatus.setText("Launcher install stopped: " + friendlyError(e));
                });
            }
        });
    }

    private void checkPort5555Closed() {
        if (connectedHost.isEmpty()) {
            b.txtPortStatus.setText("No TV IP connected yet.");
            return;
        }
        b.btnCheckPortClosed.setEnabled(false);
        b.txtPortStatus.setText("Checking " + connectedHost + ":5555…");
        executor.execute(() -> {
            boolean open = AdbClient.isPortOpen(connectedHost, ADB_PORT);
            main.post(() -> {
                b.btnCheckPortClosed.setEnabled(true);
                b.txtPortStatus.setText(open
                        ? "Port 5555 is still open. Turn OFF Developer options → USB debugging on your TV so nobody else on Wi-Fi can connect."
                        : "Secured! Port 5555 is closed — your TV is locked down and ready to use.");
            });
        });
    }

    private void openRestoreDialog() {
        List<BackupManager.BackupEntry> backups = BackupManager.listBackups(getApplicationContext());
        if (backups.isEmpty()) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle("No Backups Yet")
                    .setMessage("Complete Step 3 on a connected TV to save a backup first.")
                    .setPositiveButton("OK", null)
                    .show();
            return;
        }

        String[] labels = new String[backups.size()];
        for (int i = 0; i < backups.size(); i++) {
            BackupManager.BackupEntry entry = backups.get(i);
            labels[i] = String.format(
                    Locale.US,
                    "%s (%s) — %d disabled",
                    entry.model,
                    entry.createdAt,
                    entry.disabledByUs.size()
            );
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle("Restore a TV Backup")
                .setItems(labels, (dialog, which) -> confirmRestore(backups.get(which)))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void confirmRestore(BackupManager.BackupEntry entry) {
        if (adb == null || !adb.isConnected()) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle("Connect TV First")
                    .setMessage("Go to Step 2 and connect to your TV over Wi-Fi, then tap Restore again.")
                    .setPositiveButton("Go to Step 2", (d, w) -> showStep(2))
                    .setNegativeButton("Cancel", null)
                    .show();
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle("Restore " + entry.model + "?")
                .setMessage(String.format(
                        Locale.US,
                        "This will re-enable %d disabled package(s), reset Private DNS to automatic, and restore the stock Home screen if changed.",
                        entry.disabledByUs.size()
                ))
                .setPositiveButton("Restore Now", (d, w) -> runRestore(entry))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void runRestore(BackupManager.BackupEntry entry) {
        Toast.makeText(this, "Restoring TV settings…", Toast.LENGTH_SHORT).show();
        executor.execute(() -> {
            try {
                String log = BackupManager.restoreBackup(adb, entry);
                debloatLoadedForHost = false;
                main.post(() -> new MaterialAlertDialogBuilder(MainActivity.this)
                        .setTitle("Restore Complete")
                        .setMessage(log.isEmpty() ? "All recorded settings restored." : log)
                        .setPositiveButton("OK", null)
                        .show());
            } catch (Exception e) {
                main.post(() -> Toast.makeText(MainActivity.this, "Restore error: " + friendlyError(e), Toast.LENGTH_LONG).show());
            }
        });
    }

    private static void zipDirectory(File sourceDir, File zipFile) throws Exception {
        File[] files = sourceDir.listFiles();
        if (files == null) throw new IllegalStateException("Empty backup folder");
        byte[] buf = new byte[8192];
        try (ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(zipFile)))) {
            for (File f : files) {
                if (!f.isFile()) continue;
                zos.putNextEntry(new ZipEntry(f.getName()));
                try (BufferedInputStream bis = new BufferedInputStream(new FileInputStream(f))) {
                    int n;
                    while ((n = bis.read(buf)) > 0) {
                        zos.write(buf, 0, n);
                    }
                }
                zos.closeEntry();
            }
        }
    }

    private static String textOf(android.widget.EditText et) {
        return et.getText() == null ? "" : et.getText().toString().trim();
    }

    private static String friendlyError(Throwable t) {
        String m = t.getMessage();
        return (m == null || m.trim().isEmpty()) ? t.getClass().getSimpleName() : m.trim();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
