/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.security;

import static org.junit.Assert.assertEquals;

import com.simfone.mdm.MemoryStore;

import org.junit.Test;

public class RunningClockTest {
    private static final class Phone implements RunningClock.Ticks {
        long sinceBoot;
        @Override
        public long sinceBoot() {
            return sinceBoot;
        }

        void restart() {
            sinceBoot = 0;
        }
    }

    private final Phone phone = new Phone();
    private final MemoryStore store = new MemoryStore();
    private final RunningClock clock = new RunningClock(store, phone);

    @Test
    public void countsOverRestarts() {
        phone.sinceBoot = 5000;
        clock.save();
        phone.sinceBoot = 8000;
        assertEquals(8000, clock.runningMs());
        phone.restart();
        phone.sinceBoot = 1000;
        // 3 seconds after the last save are lost: slow, never fast
        assertEquals(6000, clock.runningMs());
        clock.save();
        assertEquals(6000, clock.runningMs());
    }

    @Test
    public void aRestartThatCannotBeSeenOnlyMakesItSlower() {
        phone.sinceBoot = 1000;
        clock.save();
        phone.restart();
        phone.sinceBoot = 9000;
        assertEquals(9000, clock.runningMs());
    }

    /** It used to go by Android's boot counter, and "settings put global boot_count" moved the time forward. */
    @Test
    public void savingOftenDoesNotMakeTimeFast() {
        phone.sinceBoot = 2 * 86_400_000L;
        clock.heard(1_800_000_000L);
        for (int i = 0; i < 200; i++) {
            phone.sinceBoot += 5000;
            clock.save();
        }
        assertEquals(1_800_001_000L, clock.serverTime());
    }

    @Test
    public void noticesARestartWithoutABootCounter() {
        phone.sinceBoot = 5000;
        clock.save();
        phone.sinceBoot = 1000;
        assertEquals(6000, clock.runningMs());
    }

    @Test
    public void serverTimeOnlyMovesForward() {
        assertEquals(0, clock.serverTime());
        clock.heard(1_000_000);
        phone.sinceBoot = 60_000;
        assertEquals(1_000_060, clock.serverTime());
        clock.heard(999_000);
        assertEquals(1_000_060, clock.serverTime());
        clock.save();
        phone.restart();
        phone.sinceBoot = 10_000;
        assertEquals(1_000_070, new RunningClock(store, phone).serverTime());
        clock.heard(2_000_000);
        assertEquals(2_000_000, clock.serverTime());
    }
}
