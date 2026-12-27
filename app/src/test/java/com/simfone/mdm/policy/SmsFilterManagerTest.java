/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.policy;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.simfone.mdm.odoo.Rules;

import org.junit.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class SmsFilterManagerTest {
    private static final String SELF = "com.simfone.mdm";
    private static final String SMS = SmsFilterManager.MESSAGING_PACKAGE;
    private final List<Rules.Problem> problems = new ArrayList<>();
    private final Map<String, Map<String, String>> settings = new HashMap<>();

    private void set(String pkg, String key, String value) {
        settings.computeIfAbsent(pkg, p -> new HashMap<>()).put(key, value);
    }

    @Test
    public void movesOurOwnKeysToTheTextingApp() {
        set(SELF, "sms_filter_mode", " whitelist ");
        set(SELF, "other", "x");
        set("com.busycall.app", "call_filter_mode", "off");
        Map<String, Map<String, String>> out = SmsFilterManager.resolve(settings, SELF, problems);
        assertEquals("{sms_filter_mode=whitelist}", out.get(SMS).toString());
        assertFalse(out.containsKey(SELF));
        assertTrue(out.containsKey("com.busycall.app"));
        assertTrue(problems.isEmpty());
    }

    @Test
    public void theTextingAppsOwnSettingWins() {
        set(SELF, "sms_filter_mode", "off");
        set(SMS, "sms_filter_mode", "blocklist");
        assertEquals("blocklist", SmsFilterManager.resolve(settings, SELF, problems).get(SMS).get("sms_filter_mode"));
    }

    @Test
    public void unknownModeIsReportedAndNotSent() {
        set(SMS, "sms_filter_mode", "whitelst");
        assertFalse(SmsFilterManager.resolve(settings, SELF, problems).containsKey(SMS));
        assertEquals("unknown_filter_mode", problems.get(0).error);
    }
}
