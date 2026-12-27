/*
 * SimFone MDM
 * Based on Headwind MDM (https://h-mdm.com), Copyright (C) 2019 Headwind Solutions LLC.
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.policy;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * What this app has applied to the phone. A rule that disappears from Odoo's set is reversed because it is
 * listed here, and without readable rules the ledger alone is re-applied.
 *
 * Kept in device-protected storage, as before 2.0, so an updated phone keeps its ledger.
 */
final class PolicyLedger {
    private static final String PREFS = "simfone_policy_ledger";

    static final String HIDDEN = "hidden";
    static final String SUSPENDED = "suspended";
    static final String UNINSTALL_BLOCKED = "uninstall_blocked";
    static final String RESTRICTIONS = "restrictions";
    /** Packages that got managed configuration. */
    static final String APP_SETTINGS = "app_settings";

    private static PolicyLedger instance;
    private final SharedPreferences prefs;

    static synchronized PolicyLedger get(Context context) {
        if (instance == null) instance = new PolicyLedger(context);
        return instance;
    }

    private PolicyLedger(Context context) {
        prefs = context.getApplicationContext().createDeviceProtectedStorageContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    synchronized Set<String> get(String name) {
        return Collections.unmodifiableSet(new LinkedHashSet<>(prefs.getStringSet(name, new HashSet<>())));
    }

    synchronized void add(String name, Collection<String> values) {
        Set<String> s = new HashSet<>(prefs.getStringSet(name, new HashSet<>()));
        if (s.addAll(values)) prefs.edit().putStringSet(name, s).commit();
    }

    synchronized void remove(String name, Collection<String> values) {
        Set<String> s = new HashSet<>(prefs.getStringSet(name, new HashSet<>()));
        if (s.removeAll(values)) prefs.edit().putStringSet(name, s).commit();
    }

    /** Only after everything was reversed. */
    synchronized void wipe() {
        prefs.edit().clear().commit();
    }
}
