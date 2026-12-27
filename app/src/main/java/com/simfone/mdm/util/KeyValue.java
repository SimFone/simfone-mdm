/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.util;

import java.util.Map;

/** Small persistent settings. An interface, so the logic above it is tested without a phone. */
public interface KeyValue {
    /** @return null when not set */
    String get(String key);

    /** Writes all changes together and waits for storage; a null value removes the key. False: nothing is safe. */
    boolean put(Map<String, String> changes);

    default boolean put(String key, String value) {
        return put(java.util.Collections.singletonMap(key, value));
    }

    default long getLong(String key, long missing) {
        String v = get(key);
        try {
            return v == null ? missing : Long.parseLong(v);
        } catch (NumberFormatException e) {
            return missing;
        }
    }
}
