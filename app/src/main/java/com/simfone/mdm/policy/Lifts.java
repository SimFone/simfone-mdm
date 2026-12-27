/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.policy;

import android.os.UserManager;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

/** Which restrictions are lifted for the moment, and by what. The rules themselves don't change. */
final class Lifts {
    /** Fixed: in force whatever Odoo sends. */
    static final Set<String> FIXED = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
            UserManager.DISALLOW_SAFE_BOOT, UserManager.DISALLOW_FACTORY_RESET)));

    /** These also stop our own installs and removals. */
    private static final Set<String> INSTALL = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            UserManager.DISALLOW_INSTALL_APPS, UserManager.DISALLOW_UNINSTALL_APPS)));

    /** An offline code was entered. */
    boolean unlocked;
    /** Odoo's "debugging_until" hasn't passed. */
    boolean debugging;
    /** This app is installing or removing something. */
    boolean installing;
    /** A "location" command is running. */
    boolean locating;
    /** A "wipe" command is running. */
    boolean wiping;

    boolean cover(String restriction) {
        switch (restriction) {
            case UserManager.DISALLOW_SAFE_BOOT:
                return false;
            case UserManager.DISALLOW_FACTORY_RESET:
                return wiping;
            // With either of these two gone, the user of an unlocked Android 7 phone could stop this app for good
            case UserManager.DISALLOW_APPS_CONTROL:
                return false;
            case UserManager.DISALLOW_DEBUGGING_FEATURES:
                return debugging;
            case UserManager.DISALLOW_SHARE_LOCATION:
                return unlocked || locating;
            default:
                return unlocked || (installing && INSTALL.contains(restriction));
        }
    }
}
