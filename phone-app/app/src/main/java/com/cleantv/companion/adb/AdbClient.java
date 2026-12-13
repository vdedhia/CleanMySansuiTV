package com.cleantv.companion.adb;

import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Pure-Java ADB-over-TCP client (port 5555). Thread-safe per command via synchronized execution.
 */
public final class AdbClient implements AutoCloseable {
    public static final int CMD_CNXN = 0x4e584e43;
    public static final int CMD_AUTH = 0x48545541;
    public static final int CMD_OPEN = 0x4e45504f;
    public static final int CMD_OKAY = 0x59414b4f;
    public static final int CMD_CLSE = 0x45534c43;
    public static final int CMD_WRTE = 0x45545257;

    private static final int AUTH_TOKEN = 1;
    private static final int AUTH_SIGNATURE = 2;
    private static final int AUTH_RSAPUBLICKEY = 3;
    private static final int ADB_VERSION = 0x01000000;
    private static final int MAX_PAYLOAD = 256 * 1024;

    public interface AuthWaitingCallback {
        void onWaitingForTvApproval();
    }

    public interface ProgressCallback {
        void onProgress(int percent, String status);
    }

    public static final class TvInfo {
        public final String manufacturer;
        public final String model;
        public final String device;
        public final String androidVersion;
        public final int sdkInt;
        public final String buildId;

        public TvInfo(String manufacturer, String model, String device, String androidVersion, int sdkInt, String buildId) {
            this.manufacturer = manufacturer;
            this.model = model;
            this.device = device;
            this.androidVersion = androidVersion;
            this.sdkInt = sdkInt;
            this.buildId = buildId;
        }

        public String displayTitle() {
            String m = manufacturer.isEmpty() ? "" : Character.toUpperCase(manufacturer.charAt(0)) + manufacturer.substring(1) + " ";
            return (m + (model.isEmpty() ? device : model)).trim();
        }
    }

    private static final class Packet {
        final int command;
        final int arg0;
        final int arg1;
        final byte[] payload;

        Packet(int command, int arg0, int arg1, byte[] payload) {
            this.command = command;
            this.arg0 = arg0;
            this.arg1 = arg1;
            this.payload = payload == null ? new byte[0] : payload;
        }
    }

    private final String host;
    private final int port;
    private final AdbKeyManager keyManager;
    private Socket socket;
    private InputStream in;
    private OutputStream out;
    private final AtomicInteger nextLocalId = new AtomicInteger(1);
    private String banner = "";

    public AdbClient(String host, int port, AdbKeyManager keyManager) {
        this.host = host;
        this.port = port;
        this.keyManager = keyManager;
    }

    public synchronized void connect(AuthWaitingCallback authCallback) throws Exception {
        close();
        socket = new Socket();
        socket.connect(new InetSocketAddress(host, port), 8_000);
        socket.setSoTimeout(45_000);
        in = socket.getInputStream();
        out = socket.getOutputStream();

        sendPacket(CMD_CNXN, ADB_VERSION, MAX_PAYLOAD, "host::\0".getBytes(StandardCharsets.UTF_8));
        boolean sentPubKey = false;
        while (true) {
            Packet p = readPacket();
            if (p.command == CMD_CNXN) {
                banner = new String(p.payload, StandardCharsets.UTF_8);
                socket.setSoTimeout(25_000);
                return;
            }
            if (p.command == CMD_AUTH && p.arg0 == AUTH_TOKEN) {
                if (!sentPubKey) {
                    byte[] sig = keyManager.signToken(p.payload);
                    sendPacket(CMD_AUTH, AUTH_SIGNATURE, 0, sig);
                    sentPubKey = true;
                } else {
                    if (authCallback != null) authCallback.onWaitingForTvApproval();
                    byte[] pub = keyManager.getAdbPublicKeyPayload("cleantv@phone");
                    sendPacket(CMD_AUTH, AUTH_RSAPUBLICKEY, 0, pub);
                }
            } else {
                throw new IOException("Unexpected ADB handshake command: 0x" + Integer.toHexString(p.command));
            }
        }
    }

    public synchronized String shell(String command) throws IOException {
        if (socket == null || socket.isClosed()) {
            throw new IOException("Not connected to TV");
        }
        int localId = nextLocalId.getAndIncrement();
        byte[] openData = ("shell:" + command + "\0").getBytes(StandardCharsets.UTF_8);
        sendPacket(CMD_OPEN, localId, 0, openData);

        int remoteId = -1;
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        while (true) {
            Packet p = readPacket();
            if (p.arg1 != localId && !(p.command == CMD_CLSE && p.arg0 == 0)) {
                continue;
            }
            if (p.command == CMD_OKAY) {
                remoteId = p.arg0;
            } else if (p.command == CMD_WRTE) {
                if (remoteId < 0) remoteId = p.arg0;
                stdout.write(p.payload);
                sendPacket(CMD_OKAY, localId, remoteId, null);
            } else if (p.command == CMD_CLSE) {
                sendPacket(CMD_CLSE, localId, p.arg0, null);
                break;
            }
        }
        return new String(stdout.toByteArray(), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    public synchronized TvInfo probe() throws IOException {
        String raw = shell(
                "echo mfg=$(getprop ro.product.manufacturer);"
                        + "echo mdl=$(getprop ro.product.model);"
                        + "echo dev=$(getprop ro.product.device);"
                        + "echo rel=$(getprop ro.build.version.release);"
                        + "echo sdk=$(getprop ro.build.version.sdk);"
                        + "echo bld=$(getprop ro.build.display.id)"
        );
        Map<String, String> map = new HashMap<>();
        for (String line : raw.split("\n")) {
            int eq = line.indexOf('=');
            if (eq > 0) map.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
        }
        int sdk = 0;
        try {
            sdk = Integer.parseInt(map.getOrDefault("sdk", "0"));
        } catch (NumberFormatException ignored) {
        }
        return new TvInfo(
                map.getOrDefault("mfg", ""),
                map.getOrDefault("mdl", ""),
                map.getOrDefault("dev", ""),
                map.getOrDefault("rel", ""),
                sdk,
                map.getOrDefault("bld", "")
        );
    }

    /**
     * Uploads bytes to remotePath on TV in safe base64 shell chunks and verifies MD5.
     */
    public synchronized void pushBytes(byte[] data, String remotePath, ProgressCallback cb) throws Exception {
        String expectedMd5 = md5Hex(data);
        shell("rm -f '" + remotePath + "'");
        int chunkSize = 18_000; // ~24KB base64, well below Android shell arg limits
        int totalChunks = Math.max(1, (data.length + chunkSize - 1) / chunkSize);
        for (int i = 0; i < totalChunks; i++) {
            int start = i * chunkSize;
            int end = Math.min(data.length, start + chunkSize);
            byte[] slice = new byte[end - start];
            System.arraycopy(data, start, slice, 0, slice.length);
            String b64 = Base64.encodeToString(slice, Base64.NO_WRAP);
            String op = i == 0 ? ">" : ">>";
            shell("printf '%s' '" + b64 + "' | base64 -d " + op + " '" + remotePath + "'");
            if (cb != null) {
                int pct = Math.min(99, ((i + 1) * 100) / totalChunks);
                cb.onProgress(pct, "Uploading (" + (i + 1) + "/" + totalChunks + ")");
            }
        }
        String remoteMd5 = shell("md5sum '" + remotePath + "'").trim();
        if (!remoteMd5.startsWith(expectedMd5)) {
            throw new IOException("Upload checksum mismatch: expected " + expectedMd5 + ", got " + remoteMd5);
        }
        if (cb != null) cb.onProgress(100, "Upload verified");
    }

    public static boolean isPortOpen(String host, int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, port), 2_500);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    public String getBanner() {
        return banner;
    }

    public boolean isConnected() {
        return socket != null && !socket.isClosed() && socket.isConnected();
    }

    @Override
    public synchronized void close() {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
            socket = null;
        }
    }

    public static byte[] buildPacketBytes(int command, int arg0, int arg1, byte[] payload) {
        byte[] data = payload == null ? new byte[0] : payload;
        ByteBuffer hdr = ByteBuffer.allocate(24 + data.length).order(ByteOrder.LITTLE_ENDIAN);
        hdr.putInt(command);
        hdr.putInt(arg0);
        hdr.putInt(arg1);
        hdr.putInt(data.length);
        hdr.putInt(crc32Sum(data));
        hdr.putInt(command ^ 0xFFFFFFFF);
        if (data.length > 0) hdr.put(data);
        return hdr.array();
    }

    private void sendPacket(int command, int arg0, int arg1, byte[] payload) throws IOException {
        out.write(buildPacketBytes(command, arg0, arg1, payload));
        out.flush();
    }

    private Packet readPacket() throws IOException {
        byte[] hdrBytes = readExact(24);
        ByteBuffer hdr = ByteBuffer.wrap(hdrBytes).order(ByteOrder.LITTLE_ENDIAN);
        int cmd = hdr.getInt();
        int arg0 = hdr.getInt();
        int arg1 = hdr.getInt();
        int len = hdr.getInt();
        hdr.getInt(); // crc
        int magic = hdr.getInt();
        if ((cmd ^ 0xFFFFFFFF) != magic) {
            throw new IOException("Invalid ADB packet magic");
        }
        if (len < 0 || len > 1024 * 1024) {
            throw new IOException("Invalid ADB payload size: " + len);
        }
        byte[] payload = len == 0 ? new byte[0] : readExact(len);
        return new Packet(cmd, arg0, arg1, payload);
    }

    private byte[] readExact(int len) throws IOException {
        byte[] buf = new byte[len];
        int off = 0;
        while (off < len) {
            int r = in.read(buf, off, len - off);
            if (r < 0) throw new EOFException("ADB connection closed by TV");
            off += r;
        }
        return buf;
    }

    private static int crc32Sum(byte[] data) {
        int sum = 0;
        for (byte b : data) sum += (b & 0xFF);
        return sum;
    }

    private static String md5Hex(byte[] data) throws Exception {
        byte[] digest = MessageDigest.getInstance("MD5").digest(data);
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) sb.append(String.format("%02x", b & 0xFF));
        return sb.toString();
    }
}
