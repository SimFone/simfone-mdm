/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.security;

import com.simfone.mdm.util.KeyValue;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Codes for a phone that can't reach Odoo (docs/mdm-api.md, "Offline codes"). The screen shows a 6-digit
 * challenge; the key holder answers with 10 digits made from this phone's release secret.
 *
 * After 5 wrong answers the wait grows from 5 minutes to 24 hours. Everything is counted in running time
 * ({@link RunningClock}), so neither the clock nor a restart shortens it.
 */
public final class OfflineCode {
    public static final String RELEASE = "release";
    public static final String UNLOCK = "unlock";

    private static final int FREE_TRIES = 5;
    private static final long MINUTE = 60_000;
    private static final long CHALLENGE_LASTS = 15 * MINUTE;
    private static final long MAX_WAIT = 24 * 60 * MINUTE;

    private static final String CHALLENGE = "code_challenge";
    private static final String CHALLENGE_AT = "code_challenge_at";
    private static final String FAILURES = "code_failures";
    private static final String WAIT_UNTIL = "code_wait_until";

    /** HMAC-SHA256 with the release secret. */
    public interface SecretMac {
        byte[] of(String text) throws GeneralSecurityException;
    }

    private final KeyValue store;
    private final RunningClock clock;
    private final SecretMac mac;

    public OfflineCode(KeyValue store, RunningClock clock, SecretMac mac) {
        this.store = store;
        this.clock = clock;
        this.mac = mac;
    }

    /** The challenge to show; a new one when the last was used or is 15 minutes old. */
    public synchronized String challenge() {
        String c = store.get(CHALLENGE);
        long now = clock.runningMs();
        if (c != null && now - store.getLong(CHALLENGE_AT, 0) < CHALLENGE_LASTS) return c;
        clock.save();
        c = String.format(Locale.US, "%06d", new SecureRandom().nextInt(1_000_000));
        Map<String, String> m = new HashMap<>();
        m.put(CHALLENGE, c);
        m.put(CHALLENGE_AT, String.valueOf(now));
        store.put(m);
        return c;
    }

    /** Milliseconds of running time until another try is allowed. */
    public synchronized long waitMs() {
        return Math.max(0, store.getLong(WAIT_UNTIL, 0) - clock.runningMs());
    }

    public synchronized int failures() {
        return (int) store.getLong(FAILURES, 0);
    }

    /** True once for the right answer. A failure is stored before this returns. */
    public synchronized boolean check(String shownChallenge, String action, String answer) {
        if (waitMs() > 0 || !challenge().equals(shownChallenge)) return false;
        boolean right = false;
        try {
            byte[] expected = code(mac.of(shownChallenge + "|" + action)).getBytes(StandardCharsets.US_ASCII);
            right = MessageDigest.isEqual(expected, answer.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException | RuntimeException e) {
            com.simfone.mdm.util.MdmLog.write("offline code", e);
        }
        clock.save();
        Map<String, String> m = new HashMap<>();
        if (right) {
            m.put(CHALLENGE, null);
            m.put(FAILURES, null);
            m.put(WAIT_UNTIL, null);
        } else {
            int failures = failures() + 1;
            m.put(FAILURES, String.valueOf(failures));
            if (failures >= FREE_TRIES) {
                m.put(WAIT_UNTIL, String.valueOf(clock.runningMs() + waitAfter(failures)));
                m.put(CHALLENGE, null);
            }
        }
        // If the use can't be recorded, the code could be used again: then it doesn't count
        return store.put(m) && right;
    }

    static long waitAfter(int failures) {
        return Math.min(MAX_WAIT, 5 * MINUTE << Math.min(failures - FREE_TRIES, 10));
    }

    /** First 8 bytes, top bit cleared, modulo 10^10, zero-padded. */
    static String code(byte[] mac) {
        long v = 0;
        for (int i = 0; i < 8; i++) v = v << 8 | mac[i] & 0xff;
        return String.format(Locale.US, "%010d", (v & Long.MAX_VALUE) % 10_000_000_000L);
    }
}
