/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.policy;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** Without these a phone can't start, call or be repaired. The same list as CORE_PACKAGES in Odoo's device_rules.py. */
public final class CorePackages {
    /** Android's Settings: only the "lock_settings" setting may suspend it. */
    static final String SETTINGS = "com.android.settings";

    public static final Set<String> ALL = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "android", "com.android.systemui", "com.android.phone", SETTINGS, "com.android.shell",
            "com.android.server.telecom", "com.android.packageinstaller", "com.google.android.packageinstaller",
            "com.android.permissioncontroller", "com.google.android.permissioncontroller",
            "com.android.providers.settings", "com.android.providers.telephony", "com.android.providers.contacts",
            "com.android.providers.media", "com.android.inputdevices", "com.android.keychain",
            "com.android.location.fused", "com.android.networkstack", "com.google.android.networkstack",
            // Calling, emergency calls and alerts
            "com.android.dialer", "com.google.android.dialer", "com.android.contacts", "com.android.emergency",
            "com.android.incallui", "com.android.cellbroadcastreceiver", "com.android.stk")));

    private CorePackages() {
    }
}
