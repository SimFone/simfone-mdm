/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.policy;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LiftsTest {
    @Test
    public void nothingIsLiftedByItself() {
        for (String r : new String[]{"no_safe_boot", "no_factory_reset", "no_debugging_features", "no_control_apps",
                "no_share_location", "no_install_apps", "no_sms"}) assertFalse(r, new Lifts().cover(r));
    }

    @Test
    public void anUnlockKeepsWhatWouldLetTheAppBeStopped() {
        Lifts l = new Lifts();
        l.unlocked = true;
        for (String r : new String[]{"no_safe_boot", "no_factory_reset", "no_debugging_features", "no_control_apps"}) {
            assertFalse(r, l.cover(r));
        }
        for (String r : new String[]{"no_share_location", "no_install_apps", "no_sms"}) assertTrue(r, l.cover(r));
    }

    @Test
    public void theOthersLiftOnlyTheirOwn() {
        Lifts debugging = new Lifts();
        debugging.debugging = true;
        assertTrue(debugging.cover("no_debugging_features"));
        assertFalse(debugging.cover("no_control_apps") || debugging.cover("no_install_apps"));
        Lifts installing = new Lifts();
        installing.installing = true;
        assertTrue(installing.cover("no_install_apps") && installing.cover("no_uninstall_apps"));
        assertFalse(installing.cover("no_sms") || installing.cover("no_debugging_features"));
        Lifts locating = new Lifts();
        locating.locating = true;
        assertTrue(locating.cover("no_share_location"));
        assertFalse(locating.cover("no_install_apps"));
        Lifts wiping = new Lifts();
        wiping.wiping = true;
        assertTrue(wiping.cover("no_factory_reset"));
        assertFalse(wiping.cover("no_safe_boot") || wiping.cover("no_sms"));
    }
}
