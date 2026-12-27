/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

import com.simfone.mdm.util.KeyValue;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Which commands this phone has started, and their results. An id is written before the command runs, so a
 * crash can't run it twice. Entries stay until the command has expired (an expired one is never run).
 * Coordinates are never put in here.
 */
public final class CommandStore {
    static final int MAX = 500;
    private static final long KEEP_AFTER_EXPIRY = 86400;
    private static final String KEY = "commands";

    public static final String STARTED = "started";
    public static final String ACCEPTED = "accepted";
    public static final String DONE = "done";
    public static final String FAILED = "failed";
    public static final String REFUSED = "refused";
    public static final String EXPIRED = "expired";

    public static final class Entry {
        public final String id;
        public final String status;
        public final String error;
        public final boolean delivered;
        public final long expires;

        Entry(String id, String status, String error, boolean delivered, long expires) {
            this.id = id;
            this.status = status;
            this.error = error;
            this.delivered = delivered;
            this.expires = expires;
        }
    }

    private final KeyValue store;

    public CommandStore(KeyValue store) {
        this.store = store;
    }

    public synchronized Entry get(String id) {
        for (Entry e : load()) if (e.id.equals(id)) return e;
        return null;
    }

    /** Notes that {@code id} is about to run. False: seen before, or it can't be stored. Then it must not run. */
    public synchronized boolean start(String id, long expires, long now) {
        List<Entry> all = load();
        for (Entry e : all) if (e.id.equals(id)) return false;
        for (int i = all.size() - 1; i >= 0; i--) {
            if (all.get(i).expires + KEEP_AFTER_EXPIRY < now) all.remove(i);
        }
        if (all.size() >= MAX) return false;
        all.add(new Entry(id, STARTED, "", false, expires));
        return save(all);
    }

    public synchronized boolean finish(String id, String status, String error) {
        return replace(id, status, error, false);
    }

    public synchronized void delivered(String id) {
        Entry e = get(id);
        if (e != null && !e.delivered) replace(id, e.status, e.error, true);
    }

    /** Finished, but Odoo hasn't confirmed the result yet. */
    public synchronized List<Entry> undelivered() {
        List<Entry> out = new ArrayList<>();
        for (Entry e : load()) if (!e.delivered && !STARTED.equals(e.status)) out.add(e);
        return out;
    }

    private boolean replace(String id, String status, String error, boolean delivered) {
        List<Entry> all = load();
        for (int i = 0; i < all.size(); i++) {
            Entry e = all.get(i);
            if (e.id.equals(id)) {
                all.set(i, new Entry(id, status, error == null ? "" : error, delivered, e.expires));
                return save(all);
            }
        }
        return false;
    }

    private List<Entry> load() {
        List<Entry> out = new ArrayList<>();
        String text = store.get(KEY);
        if (text == null) return out;
        try {
            JSONArray a = new JSONArray(text);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                out.add(new Entry(o.getString("id"), o.getString("s"), o.optString("e"), o.optBoolean("d"),
                        o.getLong("x")));
            }
            return out;
        } catch (JSONException e) {
            // Written by us in one piece. If it is damaged, run nothing rather than something twice.
            throw new IllegalStateException("command store damaged");
        }
    }

    private boolean save(List<Entry> all) {
        JSONArray a = new JSONArray();
        try {
            for (Entry e : all) {
                a.put(new JSONObject().put("id", e.id).put("s", e.status).put("e", e.error).put("d", e.delivered)
                        .put("x", e.expires));
            }
        } catch (JSONException e) {
            return false;
        }
        return store.put(KEY, a.toString());
    }
}
