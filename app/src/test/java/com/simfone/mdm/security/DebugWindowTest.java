/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.security;

import static org.junit.Assert.assertEquals;

import com.simfone.mdm.MemoryStore;

import org.junit.Test;

public class DebugWindowTest {
    private static final long NOW = 1_800_000_000L;
    private static final long HOUR = 3600;
    private final long[] sinceBoot = {1000};
    private final MemoryStore store = new MemoryStore();
    private final RunningClock clock = new RunningClock(store, () -> sinceBoot[0]);
    private final DebugWindow window = new DebugWindow(store, clock);

    private void pass(long seconds) {
        sinceBoot[0] += seconds * 1000;
    }

    @Test
    public void closesByItself() {
        assertEquals(0, window.leftMs());
        clock.heard(NOW);
        window.set(NOW + 2 * HOUR);
        pass(HOUR);
        assertEquals(HOUR * 1000, window.leftMs());
        pass(HOUR);
        assertEquals(0, window.leftMs());
    }

    @Test
    public void neverLongerThanADayAlsoWhenToldAgain() {
        clock.heard(NOW);
        window.set(NOW + 300 * HOUR);
        assertEquals(24 * HOUR * 1000, window.leftMs());
        pass(20 * HOUR);
        window.set(NOW + 300 * HOUR);
        assertEquals(4 * HOUR * 1000, window.leftMs());
        pass(5 * HOUR);
        window.set(NOW + 300 * HOUR);
        assertEquals(0, window.leftMs());
    }

    @Test
    public void goesOnOverARestart() {
        clock.heard(NOW);
        window.set(NOW + 3 * HOUR);
        pass(HOUR);
        clock.save();
        sinceBoot[0] = 0;
        clock.save();  // BootReceiver
        assertEquals(2 * HOUR * 1000, new DebugWindow(store, new RunningClock(store, () -> sinceBoot[0])).leftMs());
        pass(2 * HOUR);
        assertEquals(0, window.leftMs());
    }

    @Test
    public void closesWhenTheServerSaysSoOrItsTimeIsOver() {
        clock.heard(NOW);
        window.set(NOW + 3 * HOUR);
        window.set(0);
        assertEquals(0, window.leftMs());
        window.set(NOW + 3 * HOUR);
        clock.heard(NOW + 4 * HOUR);  // the phone was switched off meanwhile
        assertEquals(0, window.leftMs());
        window.set(NOW);
        assertEquals(0, window.leftMs());
    }

    @Test
    public void closedWithoutAServerTimeOrStorage() {
        window.set(NOW);
        assertEquals(0, window.leftMs());
        clock.heard(NOW);
        store.broken = true;
        window.set(NOW + HOUR);
        assertEquals(0, window.leftMs());
    }
}
