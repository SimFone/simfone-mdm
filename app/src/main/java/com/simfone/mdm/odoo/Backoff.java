/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

/** When to check in again. */
public final class Backoff {
    public static final int DEFAULT_S = 900;
    static final int MIN_S = 300;
    static final int MAX_S = 86400;

    private Backoff() {
    }

    /** What the server asked for, kept within the contract. */
    static int interval(long asked) {
        return (int) Math.max(MIN_S, Math.min(MAX_S, asked));
    }

    /** 1, 2, 4 … 60 minutes after the first, second, third … failure in a row. */
    static int afterFailure(int failures) {
        return Math.min(3600, 60 << Math.max(0, Math.min(6, failures - 1)));
    }

    /** Spreads phones out by up to 5 % either way, so they don't all come back together after an outage. */
    public static long spread(long ms, double random) {
        return ms + (long) (ms * 0.05 * (2 * random - 1));
    }
}
