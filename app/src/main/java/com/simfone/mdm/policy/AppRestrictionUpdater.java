/*
 * SimFone MDM
 * Based on Headwind MDM (https://h-mdm.com), Copyright (C) 2019 Headwind Solutions LLC.
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.policy;

import android.content.Context;
import android.content.RestrictionEntry;
import android.content.RestrictionsManager;
import android.os.Bundle;

import com.simfone.mdm.Mdm;
import com.simfone.mdm.odoo.Rules;
import com.simfone.mdm.util.MdmLog;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Hands app settings to apps as Android managed configuration. Values can be phone numbers: never logged.
 *
 * Values are text. Only where the app itself declares another type for a setting is the text turned into that
 * type. (Guessing from the value, as Headwind did, turned a list with one plain number into an integer.)
 */
final class AppRestrictionUpdater {
    private AppRestrictionUpdater() {
    }

    static void apply(Mdm mdm, PolicyLedger ledger, Map<String, Map<String, String>> settings,
                      Collection<String> keep, List<Rules.Problem> problems) {
        for (Map.Entry<String, Map<String, String>> app : settings.entrySet()) {
            String pkg = app.getKey();
            try {
                Bundle wanted = bundle(types(mdm.context, pkg), app.getValue());
                if (!same(wanted, mdm.dpm.getApplicationRestrictions(mdm.admin, pkg))) {
                    mdm.dpm.setApplicationRestrictions(mdm.admin, pkg, wanted);
                    MdmLog.write("app settings sent: " + pkg);
                }
                ledger.add(PolicyLedger.APP_SETTINGS, Collections.singleton(pkg));
            } catch (RuntimeException e) {
                problems.add(new Rules.Problem("app_settings:" + pkg, "failed"));
                MdmLog.write("app settings " + pkg, e);
            }
        }
        for (String pkg : ledger.get(PolicyLedger.APP_SETTINGS)) {
            if (settings.containsKey(pkg) || keep.contains(pkg)) continue;
            try {
                mdm.dpm.setApplicationRestrictions(mdm.admin, pkg, new Bundle());
                ledger.remove(PolicyLedger.APP_SETTINGS, Collections.singleton(pkg));
            } catch (RuntimeException e) {
                problems.add(new Rules.Problem("app_settings:" + pkg, "not_removed"));
            }
        }
    }

    private static Map<String, Integer> types(Context context, String pkg) {
        Map<String, Integer> types = new HashMap<>();
        try {
            RestrictionsManager manager = context.getSystemService(RestrictionsManager.class);
            List<RestrictionEntry> entries = manager.getManifestRestrictions(pkg);
            if (entries != null) for (RestrictionEntry e : entries) types.put(e.getKey(), e.getType());
        } catch (RuntimeException e) {
            // Not installed yet, or it declares nothing. The settings are sent again after an install.
        }
        return types;
    }

    private static Bundle bundle(Map<String, Integer> types, Map<String, String> values) {
        Bundle b = new Bundle();
        for (Map.Entry<String, String> v : values.entrySet()) {
            Integer type = types.get(v.getKey());
            String text = v.getValue();
            if (type != null && type == RestrictionEntry.TYPE_BOOLEAN) {
                b.putBoolean(v.getKey(), "true".equalsIgnoreCase(text.trim()));
            } else if (type != null && type == RestrictionEntry.TYPE_INTEGER && text.trim().matches("-?\\d{1,9}")) {
                b.putInt(v.getKey(), Integer.parseInt(text.trim()));
            } else if (type != null && type == RestrictionEntry.TYPE_MULTI_SELECT) {
                List<String> parts = new ArrayList<>();
                for (String p : text.split(",")) if (!p.trim().isEmpty()) parts.add(p.trim());
                b.putStringArray(v.getKey(), parts.toArray(new String[0]));
            } else {
                b.putString(v.getKey(), text);
            }
        }
        return b;
    }

    @SuppressWarnings("deprecation")
    private static boolean same(Bundle a, Bundle b) {
        if (b == null || !a.keySet().equals(b.keySet())) return false;
        for (String k : a.keySet()) {
            if (!java.util.Objects.deepEquals(a.get(k), b.get(k))) return false;
        }
        return true;
    }
}
