/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.util;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;

/** Lower-case hex and SHA-256, as the API writes them. */
public final class Hex {
    private Hex() {
    }

    public static String encode(byte[] in) {
        StringBuilder out = new StringBuilder(in.length * 2);
        for (byte b : in) out.append(Character.forDigit(b >> 4 & 15, 16)).append(Character.forDigit(b & 15, 16));
        return out.toString();
    }

    public static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);  // every Android has it
        }
    }

    public static String sha256(byte[] in) {
        return encode(sha256().digest(in));
    }
}
