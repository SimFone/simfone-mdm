/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.simfone.mdm.Vectors;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class RulesTest {
    private static final String SELF = "com.simfone.mdm";
    private static final String HASH = new String(new char[64]).replace('\0', 'a');

    private static JSONObject base() throws Exception {
        return new JSONObject().put("version", "v1").put("state", "active");
    }

    private static JSONObject install(String pkg) throws Exception {
        return new JSONObject().put("package", pkg).put("action", "install").put("version_code", 12).put("sha256", HASH)
                .put("cert_sha256", HASH).put("size", 5).put("url", "/mdm/v1/apk/7");
    }

    private static Rules parse(JSONObject o) throws BadMessage {
        return Rules.parse(o, SELF);
    }

    private static void refused(JSONObject o) throws Exception {
        assertThrows(o.toString(), BadMessage.class, () -> parse(o));
    }

    @Test
    public void sharedVector() throws Exception {
        JSONObject v = Vectors.load().getJSONObject("rules");
        Rules r = parse(v.getJSONObject("rules").put("version", v.getString("version")));
        assertTrue(r.restrictions.contains("no_install_apps"));
        assertEquals("é <&> \"/", r.appSettings.get("com.busycall.app").get("note"));
    }

    @Test
    public void defaults() throws Exception {
        Rules r = parse(base());
        assertFalse(r.suspended || r.intentionalRelax || r.lockSettings || r.blockStatusBar || r.disableScreenshots);
        assertTrue(r.autoTime);
        assertNull(r.wifi);
        assertEquals(0, r.updateType);
    }

    @Test
    public void nothingAgainstItself() throws Exception {
        JSONArray self = new JSONArray().put(SELF).put("com.example.app");
        Rules r = parse(base().put("packages", new JSONObject().put("hidden", self).put("suspended", self))
                .put("apps", new JSONArray().put(install(SELF))));
        assertFalse(r.hidden.contains(SELF));
        assertFalse(r.suspendedPackages.contains(SELF));
        assertTrue(r.apps.isEmpty());
        assertEquals(3, r.refused.size());
    }

    @Test
    public void unlockedWins() throws Exception {
        JSONArray app = new JSONArray().put("com.example.app");
        Rules r = parse(base().put("packages", new JSONObject().put("hidden", app).put("unlocked", app)));
        assertTrue(r.hidden.isEmpty());
    }

    @Test
    public void updateWindow() throws Exception {
        JSONObject update = new JSONObject().put("type", 2).put("from", "02:30").put("to", "05:00");
        Rules r = parse(base().put("settings", new JSONObject().put("system_update", update)));
        assertEquals(150, r.updateFrom);
        assertEquals(300, r.updateTo);
        refused(base().put("settings", new JSONObject().put("system_update", update.put("from", "25:00"))));
    }

    @Test
    public void wrongShapes() throws Exception {
        refused(new JSONObject());
        refused(base().put("state", "off"));
        refused(base().put("version", 5));
        refused(base().put("restrictions", "no_sms"));
        refused(base().put("restrictions", new JSONArray().put(1)));
        refused(base().put("restrictions", new JSONArray().put("sms")));
        refused(base().put("settings", new JSONObject().put("wifi", "yes")));
        refused(base().put("packages", new JSONObject().put("hidden", new JSONArray().put("bad name"))));
        refused(base().put("app_settings", new JSONObject().put("com.a.b", new JSONObject().put("k", 5))));
        refused(base().put("app_settings", new JSONObject().put("bad", new JSONObject())));
        refused(base().put("intentional_relax", 1));
    }

    @Test
    public void wrongApps() throws Exception {
        for (JSONObject bad : new JSONObject[]{install("bad"), install("com.a.b").put("action", "run"),
                install("com.a.b").put("url", "https://evil.org/a.apk"), install("com.a.b").put("sha256", HASH.toUpperCase()),
                install("com.a.b").put("cert_sha256", JSONObject.NULL), install("com.a.b").put("size", 0),
                install("com.a.b").put("size", Rules.MAX_APK + 1), install("com.a.b").put("version_code", "12")}) {
            refused(base().put("apps", new JSONArray().put(bad)));
        }
        refused(base().put("apps", new JSONArray().put(install("com.a.b")).put(install("com.a.b"))));
    }
}
