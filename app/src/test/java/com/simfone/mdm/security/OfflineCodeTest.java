/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.security;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import com.simfone.mdm.MemoryStore;
import com.simfone.mdm.Vectors;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public class OfflineCodeTest {
    private static final long MINUTE = 60_000;
    private final MemoryStore store = new MemoryStore();
    private long now;
    private int boots;
    private Mac mac;
    private OfflineCode codes;

    @Before
    public void setUp() throws Exception {
        String hex = Vectors.load().getJSONObject("seal").getString("secret_hex");
        byte[] key = new byte[32];
        for (int i = 0; i < 32; i++) key[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        codes = restarted();
    }

    private OfflineCode restarted() {
        RunningClock clock = new RunningClock(store, new RunningClock.Ticks() {
            @Override
            public long sinceBoot() {
                return now;
            }

            @Override
            public int bootCount() {
                return boots;
            }
        });
        return new OfflineCode(store, clock, text -> mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
    }

    private String right(String challenge, String action) {
        return OfflineCode.code(mac.doFinal((challenge + "|" + action).getBytes(StandardCharsets.UTF_8)));
    }

    private boolean wrong() {
        return codes.check(codes.challenge(), OfflineCode.RELEASE, "nope");
    }

    @Test
    public void sharedVectors() throws Exception {
        JSONArray all = Vectors.load().getJSONArray("offline_codes");
        for (int i = 0; i < all.length(); i++) {
            JSONObject v = all.getJSONObject(i);
            assertEquals(v.getString("code"), right(v.getString("challenge"), v.getString("action")));
        }
    }

    @Test
    public void rightCodeWorksOnce() {
        String c = codes.challenge();
        assertTrue(c.matches("\\d{6}"));
        assertEquals(c, codes.challenge());
        assertFalse(codes.check(c, OfflineCode.UNLOCK, right(c, OfflineCode.RELEASE)));
        assertTrue(codes.check(c, OfflineCode.RELEASE, right(c, OfflineCode.RELEASE)));
        assertFalse(codes.check(c, OfflineCode.RELEASE, right(c, OfflineCode.RELEASE)));
        assertEquals(0, codes.failures());
    }

    @Test
    public void challengeExpires() {
        String c = codes.challenge();
        now += 15 * MINUTE;
        assertFalse(codes.check(c, OfflineCode.RELEASE, right(c, OfflineCode.RELEASE)));
        assertNotEquals(c, codes.challenge());
    }

    @Test
    public void fiveWrongAnswersMeanAWait() {
        for (int i = 0; i < 4; i++) assertFalse(wrong());
        assertEquals(0, codes.waitMs());
        assertFalse(wrong());
        assertEquals(5 * MINUTE, codes.waitMs());
        String c = codes.challenge();
        assertFalse(codes.check(c, OfflineCode.RELEASE, right(c, OfflineCode.RELEASE)));
        now += 5 * MINUTE;
        c = codes.challenge();
        assertTrue(codes.check(c, OfflineCode.RELEASE, right(c, OfflineCode.RELEASE)));
    }

    @Test
    public void restartDoesNotShortenTheWait() {
        for (int i = 0; i < 5; i++) wrong();
        now = 0;
        boots++;
        codes = restarted();
        assertTrue(codes.waitMs() >= 5 * MINUTE - 1);
        assertEquals(5, codes.failures());
    }

    @Test
    public void waitGrowsToADay() {
        assertEquals(5 * MINUTE, OfflineCode.waitAfter(5));
        assertEquals(10 * MINUTE, OfflineCode.waitAfter(6));
        assertEquals(24 * 60 * MINUTE, OfflineCode.waitAfter(20));
        assertEquals(24 * 60 * MINUTE, OfflineCode.waitAfter(Integer.MAX_VALUE));
    }

    @Test
    public void nothingCountsWhenItCannotBeStored() {
        String c = codes.challenge();
        store.broken = true;
        assertFalse(codes.check(c, OfflineCode.RELEASE, right(c, OfflineCode.RELEASE)));
    }
}
