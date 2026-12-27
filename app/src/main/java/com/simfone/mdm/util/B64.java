/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.util;

/** Strict base64: standard alphabet, padded, no line breaks, one spelling per value. */
public final class B64 {
    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

    private B64() {
    }

    public static String encode(byte[] in) {
        StringBuilder out = new StringBuilder((in.length + 2) / 3 * 4);
        for (int i = 0; i < in.length; i += 3) {
            int left = in.length - i;
            int v = (in[i] & 0xff) << 16 | (left > 1 ? (in[i + 1] & 0xff) << 8 : 0) | (left > 2 ? in[i + 2] & 0xff : 0);
            out.append(ALPHABET.charAt(v >> 18)).append(ALPHABET.charAt(v >> 12 & 63))
                    .append(left > 1 ? ALPHABET.charAt(v >> 6 & 63) : '=')
                    .append(left > 2 ? ALPHABET.charAt(v & 63) : '=');
        }
        return out.toString();
    }

    /** @throws IllegalArgumentException on anything {@link #encode} would not have written */
    public static byte[] decode(String text) {
        int length = text.length();
        if (length % 4 != 0) throw new IllegalArgumentException("base64 length");
        int pad = length == 0 || text.charAt(length - 1) != '=' ? 0 : text.charAt(length - 2) == '=' ? 2 : 1;
        byte[] out = new byte[length / 4 * 3 - pad];
        int at = 0;
        for (int i = 0; i < length; i += 4) {
            int v = 0;
            for (int j = 0; j < 4; j++) {
                boolean padding = i + j >= length - pad;
                int digit = padding ? 0 : ALPHABET.indexOf(text.charAt(i + j));
                if (digit < 0) throw new IllegalArgumentException("base64 character");
                v = v << 6 | digit;
            }
            for (int shift = 16; shift >= 0; shift -= 8) {
                if (at < out.length) out[at++] = (byte) (v >> shift);
                else if ((v >> shift & 0xff) != 0) throw new IllegalArgumentException("base64 padding");
            }
        }
        return out;
    }
}
