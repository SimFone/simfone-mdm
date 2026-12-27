/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.policy;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.simfone.mdm.odoo.Rules;

import org.junit.Test;

import java.util.Arrays;

public class ConfigSanityTest {
    private static Rules rules(String... restrictions) {
        Rules r = new Rules();
        r.restrictions.addAll(Arrays.asList(restrictions));
        return r;
    }

    private static Rules hiding(Rules r, String... packages) {
        r.hidden.addAll(Arrays.asList(packages));
        return r;
    }

    @Test
    public void refusesAnEmptySet() {
        assertEquals("empty_rules", ConfigSanity.check(rules("a", "b"), rules()));
        assertEquals("empty_rules", ConfigSanity.check(null, rules()));
    }

    @Test
    public void refusesHalfTheRestrictionsGone() {
        Rules now = rules("a", "b", "c", "d");
        assertEquals("too_many_restrictions_removed", ConfigSanity.check(now, rules("a", "b")));
        assertNull(ConfigSanity.check(now, rules("a", "b", "c")));
        assertEquals("too_many_restrictions_removed", ConfigSanity.check(now, rules("w", "x", "y", "z")));
    }

    @Test
    public void refusesHalfTheAppsShown() {
        Rules now = hiding(rules("a"), "p1", "p2", "p3");
        assertEquals("too_many_apps_unlocked", ConfigSanity.check(now, hiding(rules("a"), "p1")));
        assertNull(ConfigSanity.check(now, hiding(rules("a"), "p1", "p2")));
    }

    @Test
    public void suspendedInsteadOfHiddenIsStillLocked() {
        Rules now = hiding(rules("a"), "p1", "p2");
        Rules next = rules("a");
        next.suspendedPackages.addAll(Arrays.asList("p1", "p2"));
        assertNull(ConfigSanity.check(now, next));
    }

    @Test
    public void staffMayLoosen() {
        Rules next = rules();
        next.intentionalRelax = true;
        assertNull(ConfigSanity.check(rules("a", "b"), next));
    }

    @Test
    public void resumingServiceMayGiveMuchBack() {
        Rules now = hiding(rules("a", "b", "c", "d"), "p1", "p2");
        now.suspended = true;
        assertNull(ConfigSanity.check(now, rules("a")));
        assertEquals("empty_rules", ConfigSanity.check(now, rules()));
        Rules stillSuspended = rules("a");
        stillSuspended.suspended = true;
        assertEquals("too_many_restrictions_removed", ConfigSanity.check(now, stillSuspended));
    }

    @Test
    public void newPhoneTakesAnyNonEmptySet() {
        assertNull(ConfigSanity.check(null, rules("a")));
        assertNull(ConfigSanity.check(rules(), rules("a")));
    }
}
