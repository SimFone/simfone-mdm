/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

import android.content.Context;

import com.simfone.mdm.BuildConfig;
import com.simfone.mdm.security.SecureFile;
import com.simfone.mdm.util.KeyValue;
import com.simfone.mdm.util.MdmLog;
import com.simfone.mdm.util.Prefs;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** What the phone remembers about itself and its server. No tokens or codes. */
public final class PhoneState {
    /** Twice what a server's answer may be: written again, "/" becomes "\\/". */
    private static final int MAX_RULES = 2 * Http.MAX_JSON;

    private final KeyValue store;
    private final SecureFile rulesFile;
    private final String self;
    private Rules cached;

    PhoneState(Context context, KeyValue store) {
        this.store = store;
        rulesFile = new SecureFile(context, "rules");
        self = context.getPackageName();
    }

    public PhoneState(Context context) {
        this(context, new Prefs(context, "mdm"));
    }

    // ------------------------------------------------------------------ identity

    public boolean isJoined() {
        return deviceId() != null;
    }

    public String deviceId() {
        return store.get("device_id");
    }

    public String number() {
        return store.get("number");
    }

    public String slot() {
        String slot = store.get("slot");
        return slot == null ? "a" : slot;
    }

    /** Which pair of keys a join in progress uses. */
    String joiningSlot() {
        return isJoined() ? com.simfone.mdm.security.PhoneKeys.otherSlot(slot()) : "a";
    }

    public String server() {
        String s = store.get("server");
        return Formats.isServer(s, BuildConfig.DEBUG) ? s : BuildConfig.SERVER_URL;
    }

    boolean setServer(String url) {
        return Formats.isServer(url, BuildConfig.DEBUG) && store.put("server", url);
    }

    boolean joined(String deviceId, String number, String slot, String server) {
        Map<String, String> m = new HashMap<>();
        m.put("device_id", deviceId);
        m.put("number", number);
        m.put("slot", slot);
        m.put("server", server);
        m.put("released", null);
        m.put("join_error", null);
        m.put("pending_code", null);
        m.put("pending_sealed", null);
        m.put("rules_applied", null);
        m.put("apps_hash", null);
        m.put("server_problem", null);
        m.put("failures", null);
        return store.put(m);
    }

    /** A join whose answer may have got lost: the same code must be sent with the same key and secret. */
    String pendingSealed(String codeHash, String server) {
        return (codeHash + server).equals(store.get("pending_code")) ? store.get("pending_sealed") : null;
    }

    boolean setPending(String codeHash, String server, String sealed) {
        Map<String, String> m = new HashMap<>();
        m.put("pending_code", sealed == null ? null : codeHash + server);
        m.put("pending_sealed", sealed);
        return store.put(m);
    }

    /** Code of the last failed join, null when the last one worked. */
    public String joinError() {
        return store.get("join_error");
    }

    void setJoinError(String code) {
        store.put("join_error", code);
    }

    // ------------------------------------------------------------------ released

    public boolean isReleased() {
        return "1".equals(store.get("released"));
    }

    public boolean setReleased(boolean released) {
        return store.put("released", released ? "1" : null);
    }

    /** Forgets everything but the fact that the phone was released. */
    public synchronized void clear() {
        Map<String, String> m = new HashMap<>();
        for (String k : new String[]{"device_id", "number", "slot", "server", "join_error", "pending_code",
                "pending_sealed", "rules_applied", "apps_hash", "server_problem", "failures", "last_ok",
                "rule_problems", "app_problems", "location_before", "refused_rules", "wifi_problem", "updating", "updating_to"}) {
            m.put(k, null);
        }
        store.put(m);
        rulesFile.delete();
        cached = null;
    }

    // ------------------------------------------------------------------ check-ins

    public long lastOk() {
        return store.getLong("last_ok", 0);
    }

    /** Code of what went wrong at the last check-in, or null. */
    public String serverProblem() {
        return store.get("server_problem");
    }

    int failures() {
        return (int) store.getLong("failures", 0);
    }

    void checkedIn(long wallClock, String appsHash) {
        Map<String, String> m = new HashMap<>();
        m.put("last_ok", String.valueOf(wallClock));
        m.put("server_problem", null);
        m.put("failures", null);
        m.put("apps_hash", appsHash);
        store.put(m);
    }

    int failed(String code) {
        int failures = failures() + 1;
        Map<String, String> m = new HashMap<>();
        m.put("server_problem", code);
        m.put("failures", String.valueOf(failures));
        store.put(m);
        return failures;
    }

    String appsHash() {
        return store.get("apps_hash");
    }

    // ------------------------------------------------------------------ rules

    /** The last accepted rules, or null. */
    public synchronized Rules rules() {
        if (cached == null) {
            byte[] raw = rulesFile.read();
            if (raw == null) return null;
            try {
                cached = Rules.parse(StrictJson.parse(raw, MAX_RULES), self);
            } catch (BadMessage e) {
                MdmLog.write("stored rules", e);
            }
        }
        return cached;
    }

    synchronized boolean keepRules(JSONObject raw, Rules rules) {
        // Until these are fully applied, no version is; also when this stops halfway
        if (!store.put("rules_applied", null)) return false;
        if (!rulesFile.write(raw.toString().getBytes(StandardCharsets.UTF_8))) return false;
        cached = rules;
        return true;
    }

    /** Version of the rules that are fully applied; "" when unsure. */
    String rulesApplied() {
        String v = store.get("rules_applied");
        return v == null ? "" : v;
    }

    void setRulesApplied(String version) {
        store.put("rules_applied", version);
    }

    /** Why the newest rules from Odoo were refused, or null. */
    public String refusedRules() {
        return store.get("refused_rules");
    }

    void setRefusedRules(String code) {
        store.put("refused_rules", code);
    }

    public void setRuleProblems(List<Rules.Problem> problems) {
        store.put("rule_problems", write(problems));
    }

    void setAppProblems(List<Rules.Problem> problems) {
        store.put("app_problems", write(problems));
    }

    /** Why Wi-Fi is still on although the rules want it off, or null. */
    public void setWifiProblem(String code) {
        if (!java.util.Objects.equals(code, store.get("wifi_problem"))) store.put("wifi_problem", code);
    }

    /** Everything that could not be applied, at most 100. */
    public List<Rules.Problem> problems() {
        List<Rules.Problem> all = new ArrayList<>();
        if (refusedRules() != null) all.add(new Rules.Problem("rules", refusedRules()));
        if (store.get("wifi_problem") != null) all.add(new Rules.Problem("wifi", store.get("wifi_problem")));
        read("rule_problems", all);
        read("app_problems", all);
        return all.size() > 100 ? all.subList(0, 100) : all;
    }

    private static String write(List<Rules.Problem> problems) {
        if (problems.isEmpty()) return null;
        JSONArray a = new JSONArray();
        for (Rules.Problem p : problems) a.put(new JSONArray().put(p.rule).put(p.error));
        return a.toString();
    }

    private void read(String key, List<Rules.Problem> into) {
        String text = store.get(key);
        if (text == null) return;
        try {
            JSONArray a = new JSONArray(text);
            for (int i = 0; i < a.length(); i++) {
                into.add(new Rules.Problem(a.getJSONArray(i).getString(0), a.getJSONArray(i).getString(1)));
            }
        } catch (JSONException e) {
            MdmLog.write("stored problems", e);
        }
    }

    // ------------------------------------------------------------------ own update

    /** The command that is replacing this app, and with which version. */
    boolean setUpdating(String commandId, long version) {
        Map<String, String> m = new HashMap<>();
        m.put("updating", commandId);
        m.put("updating_to", commandId == null ? null : String.valueOf(version));
        return store.put(m);
    }

    String updating() {
        return store.get("updating");
    }

    long updatingTo() {
        return store.getLong("updating_to", Long.MAX_VALUE);
    }

    // ------------------------------------------------------------------ location switch

    /** What the location switch was before a "location" command changed it; null when nothing to restore. */
    public String locationBefore() {
        return store.get("location_before");
    }

    public boolean setLocationBefore(String mode) {
        return store.put("location_before", mode);
    }
}
