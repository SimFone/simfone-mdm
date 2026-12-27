/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.security;

import com.simfone.mdm.util.KeyValue;

import java.util.HashMap;
import java.util.Map;

/**
 * Until when USB debugging is allowed ("debugging_until" in docs/mdm-api.md). At most 24 hours of running time from
 * the moment Odoo said so, over restarts and without a connection.
 */
public final class DebugWindow {
    private static final long MAX_MS = 24 * 3600_000L;
    private static final String UNTIL = "debugging_until";
    private static final String END = "debugging_end";

    private final KeyValue store;
    private final RunningClock clock;

    public DebugWindow(KeyValue store, RunningClock clock) {
        this.store = store;
        this.clock = clock;
    }

    /** @param until server time in seconds, 0 for closed. The same time again doesn't start another 24 hours. */
    public synchronized void set(long until) {
        if (until == store.getLong(UNTIL, 0)) return;
        long now = clock.serverTime();
        long left = now == 0 ? 0 : Math.min(MAX_MS, (until - now) * 1000);
        Map<String, String> m = new HashMap<>();
        m.put(UNTIL, until == 0 ? null : String.valueOf(until));
        m.put(END, until == 0 || left <= 0 ? null : String.valueOf(clock.runningMs() + left));
        clock.save();
        store.put(m);
    }

    /** Milliseconds until it closes, 0 when closed. */
    public synchronized long leftMs() {
        long end = store.getLong(END, 0);
        if (end == 0) return 0;
        long byServer = (store.getLong(UNTIL, 0) - clock.serverTime()) * 1000;
        return Math.max(0, Math.min(end - clock.runningMs(), byServer));
    }
}
