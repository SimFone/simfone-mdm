/*
 * SimFone MDM
 * Based on Headwind MDM (https://h-mdm.com), Copyright (C) 2019 Headwind Solutions LLC.
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.policy;

import com.simfone.mdm.odoo.Rules;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The texting app's filter (com.dpadsms). Its settings may be listed under that app or, as in the Headwind
 * days, under the MDM app itself. A filter mode the texting app doesn't know would count as "off", so it is
 * reported and the filter in force is kept.
 */
final class SmsFilterManager {
    static final String MESSAGING_PACKAGE = "com.dpadsms";
    private static final String MODE = "sms_filter_mode";
    private static final List<String> KEYS = Arrays.asList(MODE, "sms_allowed_numbers", "sms_blocked_numbers");
    private static final List<String> MODES = Arrays.asList("off", "whitelist", "blocklist");

    private SmsFilterManager() {
    }

    /** @return the settings to send, for each package; packages with a wrong filter are left out and reported */
    static Map<String, Map<String, String>> resolve(Map<String, Map<String, String>> settings, String self,
                                                    List<Rules.Problem> problems) {
        Map<String, Map<String, String>> out = new LinkedHashMap<>(settings);
        Map<String, String> own = out.remove(self);
        Map<String, String> sms = new LinkedHashMap<>();
        if (own != null) {
            for (String key : KEYS) if (own.containsKey(key)) sms.put(key, own.get(key));
        }
        if (out.containsKey(MESSAGING_PACKAGE)) sms.putAll(out.get(MESSAGING_PACKAGE));
        if (sms.isEmpty()) return out;
        String mode = sms.get(MODE);
        if (mode != null && !MODES.contains(mode.trim())) {
            problems.add(new Rules.Problem("app_settings:" + MESSAGING_PACKAGE, "unknown_filter_mode"));
            out.remove(MESSAGING_PACKAGE);
        } else {
            if (mode != null) sms.put(MODE, mode.trim());
            out.put(MESSAGING_PACKAGE, sms);
        }
        return out;
    }
}
