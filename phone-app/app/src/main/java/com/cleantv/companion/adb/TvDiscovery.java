package com.cleantv.companion.adb;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Discovers Android TVs advertising ADB (_adb._tcp.) or Android TV Remote (_androidtvremote2._tcp.) on local Wi-Fi.
 */
public final class TvDiscovery {
    private static final String SERVICE_ADB = "_adb._tcp.";
    private static final String SERVICE_TV = "_androidtvremote2._tcp.";

    public static final class DiscoveredTv {
        public final String name;
        public final String ip;
        public final int port;
        public final boolean adbReady;

        public DiscoveredTv(String name, String ip, int port, boolean adbReady) {
            this.name = name;
            this.ip = ip;
            this.port = port;
            this.adbReady = adbReady;
        }
    }

    public interface Listener {
        void onDevicesChanged(List<DiscoveredTv> devices);
    }

    private final NsdManager nsd;
    private final WifiManager.MulticastLock multicastLock;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, DiscoveredTv> found = new LinkedHashMap<>();
    private NsdManager.DiscoveryListener adbListener;
    private NsdManager.DiscoveryListener tvListener;
    private Listener listener;

    public TvDiscovery(Context ctx) {
        this.nsd = (NsdManager) ctx.getApplicationContext().getSystemService(Context.NSD_SERVICE);
        WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        this.multicastLock = wm != null ? wm.createMulticastLock("cleantv-mdns") : null;
    }

    public void start(Listener listener) {
        stop();
        this.listener = listener;
        found.clear();
        if (nsd == null) return;
        if (multicastLock != null && !multicastLock.isHeld()) {
            try {
                multicastLock.setReferenceCounted(false);
                multicastLock.acquire();
            } catch (Exception ignored) {
            }
        }
        adbListener = createDiscoveryListener(true);
        tvListener = createDiscoveryListener(false);
        try {
            nsd.discoverServices(SERVICE_ADB, NsdManager.PROTOCOL_DNS_SD, adbListener);
            nsd.discoverServices(SERVICE_TV, NsdManager.PROTOCOL_DNS_SD, tvListener);
        } catch (Exception ignored) {
        }
    }

    public void stop() {
        if (nsd != null) {
            if (adbListener != null) {
                try { nsd.stopServiceDiscovery(adbListener); } catch (Exception ignored) {}
                adbListener = null;
            }
            if (tvListener != null) {
                try { nsd.stopServiceDiscovery(tvListener); } catch (Exception ignored) {}
                tvListener = null;
            }
        }
        if (multicastLock != null && multicastLock.isHeld()) {
            try { multicastLock.release(); } catch (Exception ignored) {}
        }
    }

    private NsdManager.DiscoveryListener createDiscoveryListener(boolean isAdb) {
        return new NsdManager.DiscoveryListener() {
            @Override public void onStartDiscoveryFailed(String serviceType, int errorCode) {}
            @Override public void onStopDiscoveryFailed(String serviceType, int errorCode) {}
            @Override public void onDiscoveryStarted(String serviceType) {}
            @Override public void onDiscoveryStopped(String serviceType) {}
            @Override public void onServiceLost(NsdServiceInfo serviceInfo) {}

            @Override
            public void onServiceFound(NsdServiceInfo serviceInfo) {
                try {
                    nsd.resolveService(serviceInfo, new NsdManager.ResolveListener() {
                        @Override public void onResolveFailed(NsdServiceInfo info, int errorCode) {}

                        @Override
                        public void onServiceResolved(NsdServiceInfo resolved) {
                            InetAddress host = resolved.getHost();
                            if (host == null) return;
                            String ip = host.getHostAddress();
                            if (ip == null || ip.contains(":")) return;
                            int port = isAdb && resolved.getPort() > 0 ? resolved.getPort() : 5555;
                            String rawName = resolved.getServiceName();
                            String label = isAdb ? "Android TV (" + ip + ")" : rawName;
                            synchronized (found) {
                                DiscoveredTv prev = found.get(ip);
                                if (prev == null || !isAdb || !prev.adbReady) {
                                    String finalName = prev != null && !prev.name.startsWith("Android TV") ? prev.name : label;
                                    found.put(ip, new DiscoveredTv(finalName, ip, port, isAdb || (prev != null && prev.adbReady)));
                                }
                                notifyListener();
                            }
                        }
                    });
                } catch (Exception ignored) {
                }
            }
        };
    }

    private void notifyListener() {
        List<DiscoveredTv> copy;
        synchronized (found) {
            copy = new ArrayList<>(found.values());
        }
        main.post(() -> {
            if (listener != null) listener.onDevicesChanged(copy);
        });
    }
}
