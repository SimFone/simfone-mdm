/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

import com.simfone.mdm.util.KeyValue;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** One-time numbers of signed commands that ran. Kept until the command would be refused as expired anyway. */
public final class Nonces {
    private static final String KEY = "nonces";
    private static final long KEEP_AFTER_EXPIRY = 86400;
    private final KeyValue store;

    public Nonces(KeyValue store) {
        this.store = store;
    }

    public synchronized boolean used(String nonce) {
        return load().has(nonce);
    }

    /** @return false when it could not be stored: the action must not run */
    public synchronized boolean use(String nonce, long expires, long now) {
        JSONObject all = load();
        if (all.has(nonce)) return false;
        List<String> old = new ArrayList<>();
        for (Iterator<String> i = all.keys(); i.hasNext(); ) {
            String key = i.next();
            if (all.optLong(key) + KEEP_AFTER_EXPIRY < now) old.add(key);
        }
        for (String key : old) all.remove(key);
        try {
            all.put(nonce, expires);
        } catch (JSONException e) {
            return false;
        }
        return store.put(KEY, all.toString());
    }

    private JSONObject load() {
        String text = store.get(KEY);
        if (text == null) return new JSONObject();
        try {
            return new JSONObject(text);
        } catch (JSONException e) {
            // Written by us in one piece, so this can't happen; don't let a replay through if it does
            throw new IllegalStateException("nonce store damaged");
        }
    }
}
