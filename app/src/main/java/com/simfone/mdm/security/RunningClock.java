/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.security;

import com.simfone.mdm.util.KeyValue;

import java.util.HashMap;
import java.util.Map;

/**
 * Time that the phone's user can't change.
 *
 * {@link #runningMs} counts how long the phone has been on, over restarts. What was not saved before a restart
 * is lost and time switched off isn't counted, so it only ever runs slow: a wait gets longer, never shorter.
 *
 * {@link #serverTime} is the latest server time heard, moved forward by the running time.
 */
public final class RunningClock {
    /** The phone's own counters. */
    public interface Ticks {
        /** Milliseconds since the phone started. */
        long sinceBoot();

        /** Goes up by one at every start. */
        int bootCount();
    }

    private static final String TOTAL = "run_total";
    private static final String AT = "run_at";
    private static final String BOOT = "run_boot";
    private static final String SERVER = "server_time";
    private static final String SERVER_AT = "server_time_at";

    private final KeyValue store;
    private final Ticks ticks;

    public RunningClock(KeyValue store, Ticks ticks) {
        this.store = store;
        this.ticks = ticks;
    }

    public synchronized long runningMs() {
        long now = ticks.sinceBoot();
        long at = store.getLong(AT, 0);
        boolean sameBoot = store.getLong(BOOT, -1) == ticks.bootCount() && now >= at;
        return store.getLong(TOTAL, 0) + (sameBoot ? now - at : now);
    }

    /** Call often (every check-in): after a restart, counting goes on from the last save. */
    public synchronized void save() {
        store.put(state(runningMs()));
    }

    private Map<String, String> state(long total) {
        Map<String, String> m = new HashMap<>();
        m.put(TOTAL, String.valueOf(total));
        m.put(AT, String.valueOf(ticks.sinceBoot()));
        m.put(BOOT, String.valueOf(ticks.bootCount()));
        return m;
    }

    /** Server time in seconds, 0 when none was ever heard. */
    public synchronized long serverTime() {
        long heard = store.getLong(SERVER, 0);
        return heard == 0 ? 0 : heard + Math.max(0, runningMs() - store.getLong(SERVER_AT, 0)) / 1000;
    }

    /** Takes over a server time, unless it is behind what we know already. */
    public synchronized void heard(long serverTime) {
        long total = runningMs();
        Map<String, String> m = state(total);
        if (serverTime > serverTime()) {
            m.put(SERVER, String.valueOf(serverTime));
            m.put(SERVER_AT, String.valueOf(total));
        }
        store.put(m);
    }
}
