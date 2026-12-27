/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

import com.simfone.mdm.policy.CorePackages;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** One rule set from Odoo, fully checked for shape. Never logged: it can hold phone numbers. */
public final class Rules {
    public static final long MAX_APK = 300L * 1024 * 1024;
    private static final int MAX_LIST = 1000;
    private static final int MAX_VALUE = 200_000;

    /** An app to install or remove. */
    public static final class App {
        public String packageName;
        public boolean remove;
        public long versionCode;
        public String sha256;
        public String certSha256;
        public long size;
        public String url;
    }

    /** A rule that could not be applied, for the status report. */
    public static final class Problem {
        public final String rule;
        public final String error;

        public Problem(String rule, String error) {
            this.rule = rule;
            this.error = error;
        }
    }

    public String version;
    public boolean suspended;
    public boolean intentionalRelax;
    public final Set<String> restrictions = new LinkedHashSet<>();
    public final Set<String> hidden = new LinkedHashSet<>();
    public final Set<String> suspendedPackages = new LinkedHashSet<>();
    public final Set<String> unlocked = new LinkedHashSet<>();
    public final Set<String> protectedPackages = new LinkedHashSet<>();
    public final List<App> apps = new ArrayList<>();
    public final Map<String, Map<String, String>> appSettings = new LinkedHashMap<>();
    public boolean lockSettings;
    public boolean blockStatusBar;
    public boolean disableScreenshots;
    public boolean autoTime;
    /** null: leave as it is */
    public Boolean bluetooth;
    public Boolean gps;
    public Boolean wifi;
    /** Server time until which "no_debugging_features" is lifted; 0 for not at all. */
    public long debuggingUntil;
    /** 0 phone default, 1 install at once, 2 within the window, 3 postpone */
    public int updateType;
    public int updateFrom;
    public int updateTo;
    /** What was left out: names this app can't read, and what it never does to itself or to Android's core. */
    public final List<Problem> refused = new ArrayList<>();

    public Rules() {
    }

    /** @param self this app's package */
    public static Rules parse(JSONObject o, String self) throws BadMessage {
        Rules r = new Rules();
        r.version = StrictJson.text(o, "version", 100);
        String state = StrictJson.text(o, "state", 20);
        if (!"active".equals(state) && !"suspended".equals(state)) throw new BadMessage("state");
        r.suspended = "suspended".equals(state);
        r.intentionalRelax = StrictJson.flag(o, "intentional_relax", false);
        List<String> odd = new ArrayList<>();
        r.restrictions.addAll(StrictJson.texts(o, "restrictions", 200, Formats.RESTRICTION, odd));
        for (String name : odd) r.refused.add(new Problem(name, "bad_name"));
        r.readSettings(StrictJson.object(o, "settings"));
        r.readPackages(StrictJson.object(o, "packages"), self);
        r.readApps(StrictJson.objects(o, "apps", 200), self);
        r.readAppSettings(StrictJson.object(o, "app_settings"));
        return r;
    }

    private void readSettings(JSONObject s) throws BadMessage {
        lockSettings = StrictJson.flag(s, "lock_settings", false);
        blockStatusBar = StrictJson.flag(s, "block_status_bar", false);
        disableScreenshots = StrictJson.flag(s, "disable_screenshots", false);
        autoTime = StrictJson.flag(s, "auto_time", true);
        bluetooth = StrictJson.flag(s, "bluetooth");
        gps = StrictJson.flag(s, "gps");
        wifi = StrictJson.flag(s, "wifi");
        if (!s.isNull("debugging_until")) debuggingUntil = StrictJson.whole(s, "debugging_until", 0, 1L << 40);
        JSONObject update = StrictJson.object(s, "system_update");
        if (!update.has("type")) return;
        updateType = (int) StrictJson.whole(update, "type", 0, 3);
        if (updateType == 2) {
            updateFrom = minutes(StrictJson.text(update, "from", Formats.CLOCK));
            updateTo = minutes(StrictJson.text(update, "to", Formats.CLOCK));
        }
    }

    private static int minutes(String clock) {
        return Integer.parseInt(clock.substring(0, 2)) * 60 + Integer.parseInt(clock.substring(3));
    }

    private void readPackages(JSONObject p, String self) throws BadMessage {
        List<String> odd = new ArrayList<>();
        hidden.addAll(StrictJson.texts(p, "hidden", MAX_LIST, Formats.PACKAGE, odd));
        suspendedPackages.addAll(StrictJson.texts(p, "suspended", MAX_LIST, Formats.PACKAGE, odd));
        unlocked.addAll(StrictJson.texts(p, "unlocked", MAX_LIST, Formats.PACKAGE, odd));
        protectedPackages.addAll(StrictJson.texts(p, "protected", MAX_LIST, Formats.PACKAGE, odd));
        for (String name : odd) refused.add(new Problem("app:" + name, "bad_name"));
        keepCore(hidden, "hide_refused", self);
        keepCore(suspendedPackages, "suspend_refused", self);
        hidden.removeAll(unlocked);
        suspendedPackages.removeAll(unlocked);
    }

    private static boolean isCore(String pkg, String self) {
        return pkg.equals(self) || CorePackages.ALL.contains(pkg);
    }

    private void keepCore(Collection<String> list, String error, String self) {
        for (Iterator<String> i = list.iterator(); i.hasNext(); ) {
            String pkg = i.next();
            if (!isCore(pkg, self)) continue;
            i.remove();
            refused.add(new Problem("app:" + pkg, error));
        }
    }

    private void readApps(List<JSONObject> list, String self) throws BadMessage {
        Set<String> seen = new LinkedHashSet<>();
        for (JSONObject o : list) {
            App a = new App();
            a.packageName = StrictJson.text(o, "package", 4096);
            if (!Formats.PACKAGE.matcher(a.packageName).matches()) {
                refused.add(new Problem("app:" + StrictJson.shorten(a.packageName), "bad_name"));
                continue;
            }
            String action = StrictJson.text(o, "action", 20);
            a.remove = "remove".equals(action);
            if (!a.remove && !"install".equals(action)) throw new BadMessage("action");
            if (!seen.add(a.packageName)) throw new BadMessage("apps");
            if (!a.remove) {
                a.versionCode = StrictJson.whole(o, "version_code", 1, Long.MAX_VALUE);
                a.sha256 = StrictJson.text(o, "sha256", Formats.HEX64);
                a.certSha256 = StrictJson.text(o, "cert_sha256", Formats.HEX64);
                a.size = StrictJson.whole(o, "size", 1, MAX_APK);
                a.url = StrictJson.text(o, "url", Formats.PATH);
            }
            if (a.remove ? isCore(a.packageName, self) : a.packageName.equals(self)) {
                refused.add(new Problem("app:" + a.packageName, a.remove ? "remove_refused" : "refused"));
            } else {
                apps.add(a);
            }
        }
    }

    private void readAppSettings(JSONObject all) throws BadMessage {
        if (all.length() > 200) throw new BadMessage("app_settings");
        for (Iterator<String> i = all.keys(); i.hasNext(); ) {
            String pkg = i.next();
            if (!Formats.PACKAGE.matcher(pkg).matches()) {
                refused.add(new Problem("app:" + StrictJson.shorten(pkg), "bad_name"));
                continue;
            }
            JSONObject values = StrictJson.object(all, pkg);
            if (values.length() > 200) throw new BadMessage("app_settings");
            Map<String, String> settings = new LinkedHashMap<>();
            for (Iterator<String> j = values.keys(); j.hasNext(); ) {
                String name = j.next();
                Object v = values.opt(name);
                if (name.isEmpty() || name.length() > 200 || !(v instanceof String)
                        || ((String) v).length() > MAX_VALUE) {
                    throw new BadMessage("app_settings");
                }
                settings.put(name, (String) v);
            }
            appSettings.put(pkg, settings);
        }
    }
}
