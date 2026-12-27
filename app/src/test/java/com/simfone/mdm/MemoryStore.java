/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm;

import com.simfone.mdm.util.KeyValue;

import java.util.HashMap;
import java.util.Map;

/** Storage for tests. {@link #broken} makes writes fail, as on a full phone. */
public final class MemoryStore implements KeyValue {
    public final Map<String, String> data = new HashMap<>();
    public boolean broken;

    @Override
    public String get(String key) {
        return data.get(key);
    }

    @Override
    public boolean put(Map<String, String> changes) {
        if (broken) return false;
        data.putAll(changes);
        data.values().removeIf(v -> v == null);
        return true;
    }
}
