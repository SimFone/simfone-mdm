/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.util;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Map;

/** {@link KeyValue} in the app's private storage. */
public final class Prefs implements KeyValue {
    private final SharedPreferences prefs;

    public Prefs(Context context, String name) {
        prefs = context.getApplicationContext().getSharedPreferences(name, Context.MODE_PRIVATE);
    }

    @Override
    public String get(String key) {
        return prefs.getString(key, null);
    }

    @Override
    public boolean put(Map<String, String> changes) {
        SharedPreferences.Editor e = prefs.edit();
        for (Map.Entry<String, String> c : changes.entrySet()) e.putString(c.getKey(), c.getValue());
        return e.commit();
    }
}
