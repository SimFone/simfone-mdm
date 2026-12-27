/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.simfone.mdm.MemoryStore;

import org.junit.Test;

public class CommandStoreTest {
    private static final long DAY = 86400;
    private final MemoryStore storage = new MemoryStore();
    private final CommandStore store = new CommandStore(storage);

    @Test
    public void startsOnlyOnceAlsoAfterACrash() {
        assertTrue(store.start("a", "", 1000, 0));
        assertFalse(store.start("a", "", 1000, 0));
        CommandStore afterCrash = new CommandStore(storage);
        assertFalse(afterCrash.start("a", "", 1000, 0));
        assertEquals(CommandStore.STARTED, afterCrash.get("a").status);
        assertTrue(afterCrash.undelivered().isEmpty());
    }

    @Test
    public void doesNotStartWhatCannotBeStored() {
        storage.broken = true;
        assertFalse(store.start("a", "", 1000, 0));
    }

    @Test
    public void keepsResultsUntilDelivered() {
        store.start("a", "", 1000, 0);
        store.finish("a", CommandStore.FAILED, "no_location");
        CommandStore.Entry e = store.undelivered().get(0);
        assertEquals("failed no_location", e.status + " " + e.error);
        store.delivered("a");
        assertTrue(store.undelivered().isEmpty());
        assertEquals("no_location", store.get("a").error);
        assertFalse(store.start("a", "", 1000, 0));
    }

    @Test
    public void forgetsOnlyExpiredCommands() {
        store.start("old", "", 1000, 0);
        store.start("new", "", 900_000, 0);
        store.start("next", "", 900_000, 1000 + 86400);
        assertNotNull(store.get("old"));
        store.start("later", "", 900_000, 1001 + 86400);
        assertNull(store.get("old"));
        assertNotNull(store.get("new"));
    }

    @Test
    public void refusesWhenFullRatherThanForgetting() {
        for (int i = 0; i < CommandStore.MAX; i++) assertTrue(store.start("c" + i, "", 1000, 0));
        assertFalse(store.start("more", "", 1000, 0));
        assertNotNull(store.get("c0"));
    }

    @Test
    public void damagedStoreRunsNothing() {
        storage.data.put("commands", "[{");
        assertThrows(IllegalStateException.class, () -> store.start("a", "", 1000, 0));
    }

    @Test
    public void nobodyFillsItForAYear() {
        long now = 1_800_000_000L;
        assertTrue(CommandStore.isTooFar("location", now + 399 * DAY, now));
        assertFalse(CommandStore.isTooFar("wipe", now + 30 * DAY, now));
        assertTrue(CommandStore.isTooFar("wipe", now + 31 * DAY, now));
        assertFalse(CommandStore.isTooFar("signed", now + 365 * DAY, now));
        assertTrue(CommandStore.isTooFar("signed", now + 366 * DAY, now));
    }

    @Test
    public void aFullStoreStillTakesWipeAndSignedCommands() {
        for (int i = 0; i < CommandStore.MAX; i++) store.start("c" + i, "reboot", 1000, 0);
        assertFalse(store.start("more", "reboot", 1000, 0));
        assertTrue(store.start("w", "wipe", 1000, 0));
        // Not even if those are what it is full of
        for (int i = 0; i < 2 * CommandStore.MAX_IMPORTANT; i++) {
            assertTrue(store.start("s" + i, "signed", 1000, 0));
            store.finish("s" + i, CommandStore.REFUSED, "bad_signature");
        }
        assertNull(store.get("s0"));
        assertNotNull(store.get("s" + (2 * CommandStore.MAX_IMPORTANT - 1)));
        assertNotNull(store.get("w"));
        assertNotNull(store.get("c0"));
    }

    @Test
    public void remembersAnUnfinishedWipe() {
        store.start("r", "reboot", 1000, 0);
        store.start("w", "wipe", 1000, 0);
        assertEquals("w", new CommandStore(storage).unfinishedWipes().get(0).id);
        store.finish("w", CommandStore.ACCEPTED, "");
        store.delivered("w");
        assertEquals(1000, store.unfinishedWipes().get(0).expires);
        assertEquals(1, store.unfinishedWipes().size());
        store.finish("w", CommandStore.FAILED, "not_possible");
        assertTrue(store.unfinishedWipes().isEmpty());
    }
}
