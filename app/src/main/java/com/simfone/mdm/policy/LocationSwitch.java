/*
 * SimFone MDM
 * Based on Headwind MDM (https://h-mdm.com), Copyright (C) 2019 Headwind Solutions LLC.
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.policy;

import android.os.Build;
import android.provider.Settings;

import com.simfone.mdm.Mdm;

/** The phone's location setting. A "location" command may borrow it and must give it back. */
public final class LocationSwitch {
    private static volatile boolean inUse;

    private LocationSwitch() {
    }

    @SuppressWarnings("deprecation")
    private static int mode(Mdm mdm) {
        return Settings.Secure.getInt(mdm.context.getContentResolver(), Settings.Secure.LOCATION_MODE,
                Settings.Secure.LOCATION_MODE_OFF);
    }

    @SuppressWarnings("deprecation")
    static void set(Mdm mdm, boolean on) {
        set(mdm, on ? Settings.Secure.LOCATION_MODE_HIGH_ACCURACY : Settings.Secure.LOCATION_MODE_OFF);
    }

    @SuppressWarnings("deprecation")
    private static void set(Mdm mdm, int mode) {
        if (Build.VERSION.SDK_INT >= 30) {
            mdm.dpm.setLocationEnabled(mdm.admin, mode != Settings.Secure.LOCATION_MODE_OFF);
        } else {
            mdm.dpm.setSecureSetting(mdm.admin, Settings.Secure.LOCATION_MODE, String.valueOf(mode));
        }
    }

    /** Switches GPS on for one request, and lifts "no_share_location". What it was is stored first, so a crash can't leave it on. */
    @SuppressWarnings("deprecation")
    public static boolean borrow(Mdm mdm) {
        inUse = true;
        // Before the switch: with it in force, Android keeps location off
        PolicyEnforcer.setLocating(mdm, true);
        int before = mode(mdm);
        if (before == Settings.Secure.LOCATION_MODE_HIGH_ACCURACY
                || before == Settings.Secure.LOCATION_MODE_SENSORS_ONLY) return true;
        return mdm.state.setLocationBefore(String.valueOf(before))
                && PolicyEnforcer.attempt("location on", () -> set(mdm, true));
    }

    static boolean isBorrowed(Mdm mdm) {
        return mdm.state.locationBefore() != null;
    }

    /** After a crash during a request. */
    public static void restoreIfForgotten(Mdm mdm) {
        if (!inUse) giveBack(mdm);
    }

    public static void giveBack(Mdm mdm) {
        inUse = false;
        String before = mdm.state.locationBefore();
        if (before != null
                && PolicyEnforcer.attempt("location restore", () -> set(mdm, Integer.parseInt(before)))) {
            mdm.state.setLocationBefore(null);
        }
        PolicyEnforcer.setLocating(mdm, false);
    }
}
