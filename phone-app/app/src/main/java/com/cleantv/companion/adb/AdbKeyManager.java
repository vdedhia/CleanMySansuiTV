package com.cleantv.companion.adb;

import android.content.Context;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;

/**
 * Generates, stores, and encodes an RSA-2048 keypair in the exact binary format expected by Android adbd.
 */
public final class AdbKeyManager {
    private static final int KEY_BITS = 2048;
    private static final int KEY_WORDS = KEY_BITS / 32; // 64
    private static final byte[] SHA1_DIGEST_INFO_PREFIX = new byte[]{
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e,
            0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
    };

    private final KeyPair keyPair;

    private AdbKeyManager(KeyPair keyPair) {
        this.keyPair = keyPair;
    }

    public static synchronized AdbKeyManager loadOrCreate(Context ctx) throws Exception {
        File dir = new File(ctx.getFilesDir(), "adb");
        if (!dir.exists()) dir.mkdirs();
        File privFile = new File(dir, "adbkey.pk8");
        File pubFile = new File(dir, "adbkey.x509");
        if (privFile.isFile() && pubFile.isFile()) {
            byte[] privBytes = readAll(privFile);
            byte[] pubBytes = readAll(pubFile);
            KeyFactory kf = KeyFactory.getInstance("RSA");
            PrivateKey priv = kf.generatePrivate(new PKCS8EncodedKeySpec(privBytes));
            PublicKey pub = kf.generatePublic(new X509EncodedKeySpec(pubBytes));
            return new AdbKeyManager(new KeyPair(pub, priv));
        }
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(KEY_BITS);
        KeyPair kp = gen.generateKeyPair();
        writeAll(privFile, kp.getPrivate().getEncoded());
        writeAll(pubFile, kp.getPublic().getEncoded());
        return new AdbKeyManager(kp);
    }

    public static AdbKeyManager forTest(KeyPair kp) {
        return new AdbKeyManager(kp);
    }

    public byte[] signToken(byte[] token) throws Exception {
        if (token == null || token.length != 20) {
            throw new IllegalArgumentException("Expected 20-byte ADB token");
        }
        byte[] digestInfo = new byte[SHA1_DIGEST_INFO_PREFIX.length + token.length];
        System.arraycopy(SHA1_DIGEST_INFO_PREFIX, 0, digestInfo, 0, SHA1_DIGEST_INFO_PREFIX.length);
        System.arraycopy(token, 0, digestInfo, SHA1_DIGEST_INFO_PREFIX.length, token.length);
        Signature sig = Signature.getInstance("NONEwithRSA");
        sig.initSign(keyPair.getPrivate());
        sig.update(digestInfo);
        return sig.sign();
    }

    public byte[] getAdbPublicKeyPayload(String comment) {
        byte[] struct = encodeAdbPublicKeyStruct((RSAPublicKey) keyPair.getPublic());
        String b64 = Base64.encodeToString(struct, Base64.NO_WRAP);
        String full = b64 + " " + comment + "\0";
        return full.getBytes(StandardCharsets.US_ASCII);
    }

    /**
     * Encodes RSA-2048 public key to Android's 524-byte RSAPublicKey struct:
     * uint32 len (64), uint32 n0inv, uint32 n[64], uint32 rr[64], uint32 exponent.
     */
    public static byte[] encodeAdbPublicKeyStruct(RSAPublicKey pub) {
        BigInteger n = pub.getModulus();
        BigInteger r32 = BigInteger.ONE.shiftLeft(32);
        BigInteger n0inv = n.mod(r32).modInverse(r32).negate().mod(r32);
        BigInteger rr = BigInteger.ONE.shiftLeft(KEY_BITS * 2).mod(n);

        ByteBuffer buf = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(KEY_WORDS);
        buf.putInt(n0inv.intValue());
        writeBigIntWords(buf, n, KEY_WORDS);
        writeBigIntWords(buf, rr, KEY_WORDS);
        buf.putInt(pub.getPublicExponent().intValue());
        return buf.array();
    }

    private static void writeBigIntWords(ByteBuffer buf, BigInteger val, int words) {
        BigInteger mask = BigInteger.valueOf(0xFFFFFFFFL);
        BigInteger cur = val;
        for (int i = 0; i < words; i++) {
            buf.putInt(cur.and(mask).intValue());
            cur = cur.shiftRight(32);
        }
    }

    private static byte[] readAll(File f) throws Exception {
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private static void writeAll(File f, byte[] data) throws Exception {
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(data);
        }
    }
}
