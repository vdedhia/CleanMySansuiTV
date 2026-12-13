package com.cleantv.companion;

import com.cleantv.companion.adb.AdbClient;
import com.cleantv.companion.adb.AdbKeyManager;
import com.cleantv.companion.tv.DebloatCatalog;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class CompanionCoreTest {

    @Test
    public void rsaPublicKeyStructMatches524ByteAdbFormat() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        KeyPair kp = gen.generateKeyPair();

        byte[] struct = AdbKeyManager.encodeAdbPublicKeyStruct((RSAPublicKey) kp.getPublic());
        assertEquals(524, struct.length);

        ByteBuffer buf = ByteBuffer.wrap(struct).order(ByteOrder.LITTLE_ENDIAN);
        int words = buf.getInt(0);
        int exponent = buf.getInt(520);
        assertEquals(64, words);
        assertEquals(((RSAPublicKey) kp.getPublic()).getPublicExponent().intValue(), exponent);
    }

    @Test
    public void adbTokenSigningVerifiesWithSha1DigestInfoPrefix() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        KeyPair kp = gen.generateKeyPair();
        AdbKeyManager km = AdbKeyManager.forTest(kp);

        byte[] token = new byte[20];
        for (int i = 0; i < token.length; i++) token[i] = (byte) (i + 1);

        byte[] sigBytes = km.signToken(token);
        assertEquals(256, sigBytes.length);

        byte[] expectedPrefix = new byte[]{
                0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e,
                0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
        };
        byte[] expectedDigestInfo = new byte[expectedPrefix.length + token.length];
        System.arraycopy(expectedPrefix, 0, expectedDigestInfo, 0, expectedPrefix.length);
        System.arraycopy(token, 0, expectedDigestInfo, expectedPrefix.length, token.length);

        Signature verifier = Signature.getInstance("NONEwithRSA");
        verifier.initVerify(kp.getPublic());
        verifier.update(expectedDigestInfo);
        assertTrue(verifier.verify(sigBytes));
    }

    @Test(expected = IllegalArgumentException.class)
    public void adbTokenSigningRejectsWrongLengthToken() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        AdbKeyManager.forTest(gen.generateKeyPair()).signToken(new byte[16]);
    }

    @Test
    public void adbPacketFramingAndMagicAreCorrect() {
        byte[] payload = "shell:getprop ro.product.model\0".getBytes(StandardCharsets.UTF_8);
        byte[] packet = AdbClient.buildPacketBytes(AdbClient.CMD_OPEN, 7, 0, payload);
        assertEquals(24 + payload.length, packet.length);

        ByteBuffer hdr = ByteBuffer.wrap(packet, 0, 24).order(ByteOrder.LITTLE_ENDIAN);
        int cmd = hdr.getInt();
        int arg0 = hdr.getInt();
        int arg1 = hdr.getInt();
        int len = hdr.getInt();
        int crc = hdr.getInt();
        int magic = hdr.getInt();

        assertEquals(AdbClient.CMD_OPEN, cmd);
        assertEquals(7, arg0);
        assertEquals(0, arg1);
        assertEquals(payload.length, len);
        assertEquals(cmd ^ 0xFFFFFFFF, magic);

        int expectedSum = 0;
        for (byte b : payload) expectedSum += (b & 0xFF);
        assertEquals(expectedSum, crc);

        byte[] actualPayload = new byte[payload.length];
        System.arraycopy(packet, 24, actualPayload, 0, payload.length);
        assertArrayEquals(payload, actualPayload);
    }

    @Test
    public void debloatCatalogProtectsCorePackagesAndCategorizesSafeBloat() {
        assertTrue(DebloatCatalog.isProtected("com.android.systemui"));
        assertTrue(DebloatCatalog.isProtected("com.android.bluetooth"));
        assertTrue(DebloatCatalog.isProtected("com.android.vending"));
        assertTrue(DebloatCatalog.isProtected("com.smartdevice.livetv"));
        assertTrue(DebloatCatalog.isProtected("com.mediatek.tvinput"));
        assertTrue(DebloatCatalog.isProtected("com.google.android.overlay.modules.ext.services"));
        assertTrue(DebloatCatalog.isProtected("com.android.providers.media"));
        assertFalse(DebloatCatalog.isProtected("com.android.providers.calendar"));
        assertFalse(DebloatCatalog.isProtected("com.smartdevice.recommendation"));

        List<DebloatCatalog.Candidate> matched = DebloatCatalog.match(Arrays.asList(
                "com.android.systemui",
                "com.smartdevice.livetv",
                "com.smartdevice.recommendation",
                "com.smartdevice.epopplayer",
                "com.android.printspooler",
                "com.vendor.telemetry.service",
                "com.netflix.ninja"
        ));

        assertEquals(4, matched.size());
        assertEquals("com.smartdevice.recommendation", matched.get(0).pkg);
        assertEquals(DebloatCatalog.Category.ADS_TRACKING, matched.get(0).category);
        assertEquals("com.vendor.telemetry.service", matched.get(1).pkg);
        assertFalse(matched.get(1).selected);
        assertEquals("com.smartdevice.epopplayer", matched.get(2).pkg);
        assertEquals(DebloatCatalog.Category.BRAND_BLOAT, matched.get(2).category);
        assertEquals("com.android.printspooler", matched.get(3).pkg);
        assertEquals(DebloatCatalog.Category.UNUSED_EXTRAS, matched.get(3).category);
    }
}
