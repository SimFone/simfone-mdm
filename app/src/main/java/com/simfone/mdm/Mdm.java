/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm;

import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.os.SystemClock;
import android.provider.Settings;

import com.simfone.mdm.odoo.Api;
import com.simfone.mdm.odoo.CommandStore;
import com.simfone.mdm.odoo.Nonces;
import com.simfone.mdm.odoo.PhoneState;
import com.simfone.mdm.policy.PolicyEnforcer;
import com.simfone.mdm.security.OfflineCode;
import com.simfone.mdm.security.PhoneKeys;
import com.simfone.mdm.security.RunningClock;
import com.simfone.mdm.util.Prefs;

/** The app's long-lived parts, made once per process. */
public final class Mdm {
    private static Mdm instance;

    public final Context context;
    public final PhoneState state;
    public final RunningClock clock;
    public final CommandStore commands;
    public final Nonces nonces;
    public final OfflineCode codes;
    public final Api api;
    public final DevicePolicyManager dpm;
    public final ComponentName admin;

    private Mdm(Context app) {
        context = app;
        state = new PhoneState(app);
        Prefs time = new Prefs(app, "mdm_time");
        clock = new RunningClock(time, new RunningClock.Ticks() {
            @Override
            public long sinceBoot() {
                return SystemClock.elapsedRealtime();
            }

            @Override
            public int bootCount() {
                return Settings.Global.getInt(app.getContentResolver(), Settings.Global.BOOT_COUNT, 0);
            }
        });
        commands = new CommandStore(new Prefs(app, "mdm_commands"));
        nonces = new Nonces(new Prefs(app, "mdm_nonces"));
        codes = new OfflineCode(time, clock, text -> PhoneKeys.releaseMac(state.slot(), text));
        api = new Api(state, clock);
        dpm = app.getSystemService(DevicePolicyManager.class);
        admin = new ComponentName(app, AdminReceiver.class);
    }

    public static synchronized Mdm get(Context context) {
        if (instance == null) instance = new Mdm(context.getApplicationContext());
        return instance;
    }

    public boolean isOwner() {
        return dpm.isDeviceOwnerApp(context.getPackageName());
    }

    /** Owner of the phone, not released, and joined (or still locked by version 1.x): rules are kept in force. */
    public boolean isManaging() {
        return !state.isReleased() && isOwner() && (state.isJoined() || PolicyEnforcer.hasApplied(context));
    }
}
