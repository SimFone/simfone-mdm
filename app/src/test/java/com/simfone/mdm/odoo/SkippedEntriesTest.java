/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** One entry the phone can't read, or must not follow, never stops the rest. */
public class SkippedEntriesTest {
    private static Rules parse(String more) throws Exception {
        return Rules.parse(new JSONObject("{\"version\":\"x\",\"state\":\"active\"," + more + "}"), "com.simfone.mdm");
    }

    private static List<String> refused(Rules r) {
        List<String> out = new ArrayList<>();
        for (Rules.Problem p : r.refused) out.add(p.rule + " " + p.error);
        return out;
    }

    @Test
    public void corePackagesAreNeverHiddenSuspendedOrRemoved() throws Exception {
        for (String pkg : new String[]{"com.android.systemui", "com.android.phone", "com.android.settings"}) {
            Rules r = parse("\"packages\":{\"hidden\":[\"" + pkg + "\",\"com.example.app\"],\"suspended\":[\"" + pkg
                    + "\"]},\"apps\":[{\"package\":\"" + pkg + "\",\"action\":\"remove\"}]");
            assertEquals(Collections.singleton("com.example.app"), r.hidden);
            assertTrue(r.suspendedPackages.isEmpty());
            assertTrue(r.apps.isEmpty());
            assertEquals(3, r.refused.size());
        }
    }

    @Test
    public void lockSettingsStaysItsOwnSetting() throws Exception {
        assertTrue(parse("\"settings\":{\"lock_settings\":true}").lockSettings);
        assertFalse(parse("\"packages\":{\"suspended\":[\"com.android.settings\"]}").lockSettings);
    }

    @Test
    public void oddNamesAreSkippedAndReported() throws Exception {
        Rules r = parse("\"restrictions\":[\"allow_parent_profile_app_linking\",\"no_sms\",7],"
                + "\"packages\":{\"protected\":[\"android\",\"com.example.a\"],\"hidden\":[\"com.example._a\",\"com.example.b\"]},"
                + "\"apps\":[{\"package\":\"bad\",\"action\":\"remove\"},{\"package\":\"com.example.c\",\"action\":\"remove\"}],"
                + "\"app_settings\":{\"odd\":{\"k\":\"secret\"},\"com.example.d\":{\"k\":\"v\"}}");
        assertEquals(Collections.singleton("no_sms"), r.restrictions);
        assertEquals(Collections.singleton("com.example.a"), r.protectedPackages);
        assertEquals(Collections.singleton("com.example.b"), r.hidden);
        assertEquals(1, r.apps.size());
        assertEquals(Collections.singleton("com.example.d"), r.appSettings.keySet());
        assertTrue(refused(r).toString(), refused(r).contains("allow_parent_profile_app_linking bad_name"));
        assertTrue(refused(r).toString(), refused(r).contains("app:com.example._a bad_name"));
        assertEquals(6, r.refused.size());
        assertFalse(refused(r).toString().contains("secret"));
    }
}
