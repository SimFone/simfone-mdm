/*
 * SimFone MDM
 * Based on Headwind MDM (https://h-mdm.com), Copyright (C) 2019 Headwind Solutions LLC.
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.policy;

import android.Manifest;
import android.app.admin.DevicePolicyManager;
import android.app.admin.SystemUpdatePolicy;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.location.LocationManager;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.UserManager;
import android.provider.Settings;
import android.telecom.TelecomManager;

import com.simfone.mdm.Mdm;
import com.simfone.mdm.odoo.Rules;
import com.simfone.mdm.receiver.TickReceiver;
import com.simfone.mdm.util.MdmLog;
import com.simfone.mdm.util.Prefs;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntSupplier;

/**
 * Applies the rules through Android's DevicePolicyManager. Works offline from the last accepted rules, and can
 * be repeated at any time.
 *
 * Nothing is loosened on an error. A rule is reversed only when it is missing from a newer set that
 * {@link ConfigSanity} accepted, or by {@link ReleaseManager}. Without readable rules the ledger is re-applied.
 */
public final class PolicyEnforcer {
    /** Fixed: applied whatever Odoo sends, also during a temporary unlock. */
    static final Set<String> FIXED = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
            UserManager.DISALLOW_SAFE_BOOT, UserManager.DISALLOW_FACTORY_RESET)));

    /** These also stop our own installs and removals, so they are lifted around them. */
    private static final Set<String> INSTALL = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            UserManager.DISALLOW_INSTALL_APPS, UserManager.DISALLOW_UNINSTALL_APPS)));

    private static final String UNLOCKED_UNTIL = "unlocked_until";
    private static final long UNLOCK_MS = 15 * 60_000;
    private static final int INSTALL_WINDOW_S = 20 * 60;

    /** In memory on purpose: if the process dies during an install, the next start locks again. */
    private static int installWindows;

    private PolicyEnforcer() {
    }

    // ------------------------------------------------------------------ entry points

    /** Applies {@code rules} and keeps the list of what didn't work for the status report. */
    public static synchronized void apply(Mdm mdm, Rules rules) {
        if (!mdm.isOwner() || mdm.state.isReleased()) return;
        PolicyLedger ledger = PolicyLedger.get(mdm.context);
        List<Rules.Problem> problems = new ArrayList<>(rules.refused);
        protectSelf(mdm);
        applyRestrictions(mdm, ledger, rules.restrictions, problems);
        applyPackages(mdm, ledger, rules, problems);
        applySettings(mdm, rules, problems);
        Map<String, Map<String, String>> settings =
                SmsFilterManager.resolve(rules.appSettings, mdm.context.getPackageName(), problems);
        AppRestrictionUpdater.apply(mdm, ledger, settings, rules.appSettings.keySet(), problems);
        applySwitches(mdm, rules);
        mdm.state.setRuleProblems(problems);
    }

    /** Puts everything back as it should be: at boot, after an update, after a crash, when a window ends. */
    public static synchronized void applyCached(Mdm mdm) {
        if (!mdm.isManaging()) return;
        Rules rules = mdm.state.rules();
        if (rules != null) {
            apply(mdm, rules);
        } else {
            reassertLedger(mdm);
        }
    }

    /** The cheap part, at every check-in: restrictions that are missing, and the on/off switches. */
    public static synchronized void refresh(Mdm mdm) {
        if (!mdm.isManaging()) return;
        addRestrictions(mdm, PolicyLedger.get(mdm.context).get(PolicyLedger.RESTRICTIONS), new ArrayList<>());
        Rules rules = mdm.state.rules();
        if (rules != null) applySwitches(mdm, rules);
    }

    /** True when this app has ever set a rule here: also on a phone updated from 1.x that hasn't joined Odoo yet. */
    public static boolean hasApplied(Context context) {
        return !PolicyLedger.get(context).get(PolicyLedger.RESTRICTIONS).isEmpty();
    }

    /** What the ledger says is in force, for comparing new rules when the last ones can't be read. */
    public static Rules fromLedger(Mdm mdm) {
        PolicyLedger ledger = PolicyLedger.get(mdm.context);
        Rules r = new Rules();
        r.restrictions.addAll(ledger.get(PolicyLedger.RESTRICTIONS));
        r.restrictions.removeAll(FIXED);
        r.hidden.addAll(ledger.get(PolicyLedger.HIDDEN));
        r.suspendedPackages.addAll(ledger.get(PolicyLedger.SUSPENDED));
        return r;
    }

    // ------------------------------------------------------------------ install window

    static int whileInstallsAllowed(Mdm mdm, IntSupplier work) {
        synchronized (PolicyEnforcer.class) {
            installWindows++;
            for (String r : INSTALL) clearRestriction(mdm, r);
        }
        // In case this process dies meanwhile
        TickReceiver.relockIn(mdm.context, INSTALL_WINDOW_S);
        try {
            return work.getAsInt();
        } finally {
            synchronized (PolicyEnforcer.class) {
                installWindows--;
                addRestrictions(mdm, PolicyLedger.get(mdm.context).get(PolicyLedger.RESTRICTIONS), new ArrayList<>());
            }
        }
    }

    // ------------------------------------------------------------------ temporary unlock (offline code)

    /** Lifts everything but the fixed rules' restrictions for 15 minutes of running time, or until a restart. */
    public static synchronized void unlock(Mdm mdm) {
        time(mdm).put(UNLOCKED_UNTIL, String.valueOf(mdm.clock.runningMs() + UNLOCK_MS));
        MdmLog.write("temporary unlock");
        TickReceiver.relockIn(mdm.context, (int) (UNLOCK_MS / 1000) + 5);
        for (String r : PolicyLedger.get(mdm.context).get(PolicyLedger.RESTRICTIONS)) {
            if (!FIXED.contains(r)) clearRestriction(mdm, r);
        }
        applyCached(mdm);
    }

    public static synchronized void endUnlock(Mdm mdm) {
        time(mdm).put(UNLOCKED_UNTIL, null);
        applyCached(mdm);
    }

    public static void endUnlockIfOver(Mdm mdm) {
        if (time(mdm).get(UNLOCKED_UNTIL) != null && unlockedMs(mdm) == 0) endUnlock(mdm);
    }

    public static long unlockedMs(Mdm mdm) {
        return Math.max(0, time(mdm).getLong(UNLOCKED_UNTIL, 0) - mdm.clock.runningMs());
    }

    private static Prefs time(Mdm mdm) {
        return new Prefs(mdm.context, "mdm_time");
    }

    // ------------------------------------------------------------------ fixed rules

    /** Apps that are never hidden, suspended or removed: this one, and the dialer, so that calls keep working. */
    static Set<String> untouchable(Mdm mdm) {
        Set<String> out = new LinkedHashSet<>(Collections.singleton(mdm.context.getPackageName()));
        TelecomManager telecom = mdm.context.getSystemService(TelecomManager.class);
        String dialer = telecom == null ? null : telecom.getDefaultDialerPackage();
        if (dialer != null) out.add(dialer);
        return out;
    }

    private static void protectSelf(Mdm mdm) {
        String self = mdm.context.getPackageName();
        attempt("protect self", () -> mdm.dpm.setUninstallBlocked(mdm.admin, self, true));
        if (Build.VERSION.SDK_INT >= 30) {
            attempt("no force stop", () ->
                    mdm.dpm.setUserControlDisabledPackages(mdm.admin, Collections.singletonList(self)));
        }
        grantOwnPermissions(mdm);
    }

    /** The permissions this app declares; the owner of the phone grants them to itself. */
    public static void grantOwnPermissions(Mdm mdm) {
        List<String> wanted = new ArrayList<>(Arrays.asList(Manifest.permission.READ_PHONE_STATE,
                Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION));
        if (Build.VERSION.SDK_INT >= 29) wanted.add(Manifest.permission.ACCESS_BACKGROUND_LOCATION);
        if (Build.VERSION.SDK_INT <= 29) {
            wanted.add(Manifest.permission.READ_EXTERNAL_STORAGE);
            wanted.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
        }
        if (Build.VERSION.SDK_INT >= 31) wanted.add(Manifest.permission.BLUETOOTH_CONNECT);
        if (Build.VERSION.SDK_INT >= 33) wanted.add(Manifest.permission.POST_NOTIFICATIONS);
        for (String p : wanted) {
            if (mdm.context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED) continue;
            attempt("grant", () -> mdm.dpm.setPermissionGrantState(mdm.admin, mdm.context.getPackageName(), p,
                    DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED));
        }
    }

    // ------------------------------------------------------------------ restrictions

    private static void applyRestrictions(Mdm mdm, PolicyLedger ledger, Set<String> wanted,
                                          List<Rules.Problem> problems) {
        Set<String> all = new LinkedHashSet<>(FIXED);
        all.addAll(wanted);
        Set<String> gone = new LinkedHashSet<>(ledger.get(PolicyLedger.RESTRICTIONS));
        gone.removeAll(all);
        // Recorded first: if this stops halfway, the next run still knows what to put back
        ledger.add(PolicyLedger.RESTRICTIONS, all);
        addRestrictions(mdm, all, problems);
        for (String r : gone) {
            if (clearRestriction(mdm, r)) ledger.remove(PolicyLedger.RESTRICTIONS, Collections.singleton(r));
        }
    }

    private static void addRestrictions(Mdm mdm, Collection<String> wanted, List<Rules.Problem> problems) {
        boolean unlocked = unlockedMs(mdm) > 0;
        for (String r : wanted) {
            if (!FIXED.contains(r) && (unlocked || (installWindows > 0 && INSTALL.contains(r)))) continue;
            if (isRestricted(mdm, r)) continue;
            attempt("restriction " + r, () -> mdm.dpm.addUserRestriction(mdm.admin, r));
            if (!isRestricted(mdm, r)) problems.add(new Rules.Problem("restriction:" + r, "not_supported"));
        }
    }

    private static boolean isRestricted(Mdm mdm, String restriction) {
        return mdm.dpm.getUserRestrictions(mdm.admin).getBoolean(restriction);
    }

    private static boolean clearRestriction(Mdm mdm, String restriction) {
        return attempt("clear " + restriction, () -> mdm.dpm.clearUserRestriction(mdm.admin, restriction));
    }

    // ------------------------------------------------------------------ apps: hidden, suspended, protected

    private static void applyPackages(Mdm mdm, PolicyLedger ledger, Rules rules, List<Rules.Problem> problems) {
        PackageManager pm = mdm.context.getPackageManager();
        String self = mdm.context.getPackageName();

        Set<String> hidden = new LinkedHashSet<>(rules.hidden);
        for (Rules.App a : rules.apps) {
            // Preinstalled apps can't be removed by an app: hidden instead
            PackageInfo info = a.remove ? AppRemover.installed(pm, a.packageName) : null;
            if (info != null && AppRemover.isPreinstalled(info)) hidden.add(a.packageName);
        }
        Set<String> untouchable = untouchable(mdm);
        for (String pkg : untouchable) {
            if (hidden.remove(pkg)) problems.add(new Rules.Problem("hidden:" + pkg, "refused"));
        }
        Set<String> nowHidden = new LinkedHashSet<>();
        for (String pkg : hidden) {
            if (AppRemover.installed(pm, pkg) == null) continue;  // done when it appears, see CheckIn
            attempt("hide " + pkg, () -> mdm.dpm.setApplicationHidden(mdm.admin, pkg, true));
            if (mdm.dpm.isApplicationHidden(mdm.admin, pkg)) nowHidden.add(pkg);
            else problems.add(new Rules.Problem("hidden:" + pkg, "failed"));
        }
        ledger.add(PolicyLedger.HIDDEN, nowHidden);
        for (String pkg : ledger.get(PolicyLedger.HIDDEN)) {
            if (hidden.contains(pkg)) continue;
            if (attempt("show " + pkg, () -> mdm.dpm.setApplicationHidden(mdm.admin, pkg, false))) {
                ledger.remove(PolicyLedger.HIDDEN, Collections.singleton(pkg));
            }
        }

        Set<String> suspended = new LinkedHashSet<>(rules.suspendedPackages);
        if (rules.lockSettings && unlockedMs(mdm) == 0) suspended.addAll(settingsApps(pm));
        suspended.removeAll(hidden);
        for (String pkg : untouchable) {
            if (suspended.remove(pkg)) problems.add(new Rules.Problem("suspended:" + pkg, "refused"));
        }
        suspend(mdm, ledger, suspended, problems);

        Set<String> blocked = new LinkedHashSet<>(rules.protectedPackages);
        blocked.add(self);
        for (String pkg : blocked) {
            if (attempt("protect " + pkg, () -> mdm.dpm.setUninstallBlocked(mdm.admin, pkg, true))) {
                ledger.add(PolicyLedger.UNINSTALL_BLOCKED, Collections.singleton(pkg));
            } else {
                problems.add(new Rules.Problem("protected:" + pkg, "failed"));
            }
        }
        for (String pkg : ledger.get(PolicyLedger.UNINSTALL_BLOCKED)) {
            if (blocked.contains(pkg)) continue;
            if (attempt("unprotect " + pkg, () -> mdm.dpm.setUninstallBlocked(mdm.admin, pkg, false))) {
                ledger.remove(PolicyLedger.UNINSTALL_BLOCKED, Collections.singleton(pkg));
            }
        }
    }

    private static void suspend(Mdm mdm, PolicyLedger ledger, Set<String> wanted, List<Rules.Problem> problems) {
        PackageManager pm = mdm.context.getPackageManager();
        Set<String> here = new LinkedHashSet<>();
        for (String pkg : wanted) if (AppRemover.installed(pm, pkg) != null) here.add(pkg);
        Set<String> failed = new HashSet<>(here);
        if (!here.isEmpty()) {
            attempt("suspend", () -> {
                failed.clear();
                failed.addAll(Arrays.asList(mdm.dpm.setPackagesSuspended(mdm.admin, here.toArray(new String[0]), true)));
            });
        }
        for (String pkg : failed) problems.add(new Rules.Problem("suspended:" + pkg, "failed"));
        here.removeAll(failed);
        ledger.add(PolicyLedger.SUSPENDED, here);
        Set<String> gone = new LinkedHashSet<>(ledger.get(PolicyLedger.SUSPENDED));
        gone.removeAll(wanted);
        if (!gone.isEmpty() && attempt("resume", () ->
                mdm.dpm.setPackagesSuspended(mdm.admin, gone.toArray(new String[0]), false))) {
            ledger.remove(PolicyLedger.SUSPENDED, gone);
        }
    }

    /** Whatever opens as "Settings" on this phone. */
    private static Set<String> settingsApps(PackageManager pm) {
        Set<String> out = new LinkedHashSet<>();
        for (ResolveInfo r : pm.queryIntentActivities(new Intent(Settings.ACTION_SETTINGS), 0)) {
            if (r.activityInfo != null) out.add(r.activityInfo.packageName);
        }
        return out;
    }

    // ------------------------------------------------------------------ other settings

    private static void applySettings(Mdm mdm, Rules r, List<Rules.Problem> problems) {
        DevicePolicyManager dpm = mdm.dpm;
        setting("block_status_bar", problems, () -> {
            if (!dpm.setStatusBarDisabled(mdm.admin, r.blockStatusBar)) throw new IllegalStateException();
        });
        setting("disable_screenshots", problems, () -> dpm.setScreenCaptureDisabled(mdm.admin, r.disableScreenshots));
        setting("auto_time", problems, () -> dpm.setAutoTimeRequired(mdm.admin, r.autoTime));
        setting("system_update", problems, () -> dpm.setSystemUpdatePolicy(mdm.admin,
                r.updateType == 1 ? SystemUpdatePolicy.createAutomaticInstallPolicy()
                        : r.updateType == 2 ? SystemUpdatePolicy.createWindowedInstallPolicy(r.updateFrom, r.updateTo)
                        : r.updateType == 3 ? SystemUpdatePolicy.createPostponeInstallPolicy() : null));
    }

    private static void setting(String name, List<Rules.Problem> problems, Runnable r) {
        if (!attempt(name, r)) problems.add(new Rules.Problem("setting:" + name, "failed"));
    }

    /** Wi-Fi, Bluetooth and GPS: the user can change these, so they are set again at every check-in. */
    @SuppressWarnings({"deprecation", "MissingPermission"})
    private static void applySwitches(Mdm mdm, Rules r) {
        if (r.wifi != null) attempt("wifi", () -> {
            WifiManager wifi = mdm.context.getSystemService(WifiManager.class);
            if (wifi != null && wifi.isWifiEnabled() != r.wifi) wifi.setWifiEnabled(r.wifi);
        });
        if (r.bluetooth != null) attempt("bluetooth", () -> {
            BluetoothManager manager = mdm.context.getSystemService(BluetoothManager.class);
            BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
            if (adapter == null || adapter.isEnabled() == r.bluetooth) return;
            if (r.bluetooth) adapter.enable();
            else adapter.disable();
        });
        if (r.gps != null && !LocationSwitch.isBorrowed(mdm)) attempt("gps", () -> {
            LocationManager location = mdm.context.getSystemService(LocationManager.class);
            if (location != null && location.isProviderEnabled(LocationManager.GPS_PROVIDER) != r.gps) {
                LocationSwitch.set(mdm, r.gps);
            }
        });
    }

    // ------------------------------------------------------------------ without readable rules

    private static void reassertLedger(Mdm mdm) {
        PolicyLedger ledger = PolicyLedger.get(mdm.context);
        protectSelf(mdm);
        Set<String> restrictions = new LinkedHashSet<>(FIXED);
        restrictions.addAll(ledger.get(PolicyLedger.RESTRICTIONS));
        ledger.add(PolicyLedger.RESTRICTIONS, FIXED);
        addRestrictions(mdm, restrictions, new ArrayList<>());
        Set<String> untouchable = untouchable(mdm);
        for (String pkg : ledger.get(PolicyLedger.HIDDEN)) {
            if (untouchable.contains(pkg)) continue;
            attempt("hide " + pkg, () -> mdm.dpm.setApplicationHidden(mdm.admin, pkg, true));
        }
        Set<String> toSuspend = new LinkedHashSet<>(ledger.get(PolicyLedger.SUSPENDED));
        toSuspend.removeAll(untouchable);
        String[] suspended = toSuspend.toArray(new String[0]);
        if (suspended.length > 0) {
            attempt("suspend", () -> mdm.dpm.setPackagesSuspended(mdm.admin, suspended, true));
        }
        for (String pkg : ledger.get(PolicyLedger.UNINSTALL_BLOCKED)) {
            attempt("protect " + pkg, () -> mdm.dpm.setUninstallBlocked(mdm.admin, pkg, true));
        }
    }

    /** One rule that can't be applied must not stop the others. */
    static boolean attempt(String what, Runnable r) {
        try {
            r.run();
            return true;
        } catch (RuntimeException | LinkageError e) {
            MdmLog.write(what, e);
            return false;
        }
    }
}
