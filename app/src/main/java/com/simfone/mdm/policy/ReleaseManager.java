/*
 * SimFone MDM
 * Based on Headwind MDM (https://h-mdm.com), Copyright (C) 2019 Headwind Solutions LLC.
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.policy;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.admin.DevicePolicyManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.net.Uri;
import android.os.Bundle;

import com.simfone.mdm.Mdm;
import com.simfone.mdm.R;
import com.simfone.mdm.receiver.TickReceiver;
import com.simfone.mdm.security.PhoneKeys;
import com.simfone.mdm.service.Notices;
import com.simfone.mdm.util.MdmLog;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Hands the phone back without a factory reset: reverses everything, gives up device ownership and asks the
 * user to uninstall the app. Apps and their data are never removed.
 *
 * Triggers: a signed command, an offline code, or the screen while the phone was never joined.
 */
public final class ReleaseManager {
    private ReleaseManager() {
    }

    public static void release(Mdm mdm, String reason) {
        // Nothing applies rules meanwhile, and whatever waited for this finds the phone released
        synchronized (PolicyEnforcer.class) {
            MdmLog.write("release: " + reason);
            // Stored first: after a crash halfway, boot doesn't put rules back but finishes the release
            if (!mdm.state.setReleased(true)) {
                mdm.state.setReleased(false);  // what is in memory would count until the next start
                MdmLog.write("release not stored, not done");
                return;
            }
            finish(mdm);
        }
    }

    /** At a start: the phone or the app stopped during a release. */
    public static void finishIfInterrupted(Mdm mdm) {
        synchronized (PolicyEnforcer.class) {
            if (mdm.state.isReleased() && (mdm.isOwner() || isAnythingLeft(mdm))) finish(mdm);
        }
    }

    /** The phone was set up again: nothing of the time before the release may count. */
    public static void startAfresh(Mdm mdm) {
        synchronized (PolicyEnforcer.class) {
            if (!mdm.state.isReleased()) return;
            if (isAnythingLeft(mdm)) forget(mdm);
            mdm.state.setReleased(false);
        }
    }

    private static boolean isAnythingLeft(Mdm mdm) {
        return mdm.state.isJoined() || PolicyEnforcer.hasApplied(mdm.context);
    }

    private static void forget(Mdm mdm) {
        PhoneKeys.deleteAll();
        mdm.debugging.set(0);
        mdm.state.clear();
        // Last: as long as it is there, a start finishes this
        PolicyLedger.get(mdm.context).wipe();
    }

    /** Can be repeated. Only with the enforcer's lock. */
    private static void finish(Mdm mdm) {
        TickReceiver.cancelAll(mdm.context);
        LocationSwitch.giveBack(mdm);
        if (mdm.isOwner()) {
            reverseAll(mdm);
            //noinspection deprecation: still the only way for an owner to step down
            PolicyEnforcer.attempt("give up ownership", () ->
                    mdm.dpm.clearDeviceOwnerApp(mdm.context.getPackageName()));
        }
        if (mdm.isOwner()) return;  // failed: tried again at the next start
        PolicyEnforcer.attempt("remove admin", () -> {
            if (mdm.dpm.isAdminActive(mdm.admin)) mdm.dpm.removeActiveAdmin(mdm.admin);
        });
        forget(mdm);
        MdmLog.write("released");
        askToUninstall(mdm.context);
    }

    /** The ledger first, then a sweep of the phone for anything it missed. */
    private static void reverseAll(Mdm mdm) {
        PolicyLedger ledger = PolicyLedger.get(mdm.context);
        // First: while installing is forbidden, Android doesn't bring back preinstalled apps either
        Set<String> restrictions = new HashSet<>(ledger.get(PolicyLedger.RESTRICTIONS));
        quietly(() -> restrictions.addAll(mdm.dpm.getUserRestrictions(mdm.admin).keySet()));
        for (String r : restrictions) {
            PolicyEnforcer.attempt("clear " + r, () -> mdm.dpm.clearUserRestriction(mdm.admin, r));
        }
        List<PackageInfo> all = packages(mdm.context.getPackageManager());
        Set<String> names = new HashSet<>();
        for (PackageInfo p : all) names.add(p.packageName);
        names.addAll(ledger.get(PolicyLedger.HIDDEN));
        names.addAll(ledger.get(PolicyLedger.SUSPENDED));
        names.addAll(ledger.get(PolicyLedger.UNINSTALL_BLOCKED));
        for (String pkg : names) reversePackage(mdm, pkg);
        for (PackageInfo p : all) {
            restoreSystemApp(mdm, p);
            resetPermissions(mdm, p);
            quietly(() -> {
                Bundle settings = mdm.dpm.getApplicationRestrictions(mdm.admin, p.packageName);
                if (!settings.isEmpty()) mdm.dpm.setApplicationRestrictions(mdm.admin, p.packageName, new Bundle());
            });
        }
        for (String pkg : ledger.get(PolicyLedger.APP_SETTINGS)) {
            quietly(() -> mdm.dpm.setApplicationRestrictions(mdm.admin, pkg, new Bundle()));
        }
        quietly(() -> mdm.dpm.setSystemUpdatePolicy(mdm.admin, null));
        quietly(() -> mdm.dpm.setStatusBarDisabled(mdm.admin, false));
        quietly(() -> mdm.dpm.setScreenCaptureDisabled(mdm.admin, false));
        quietly(() -> mdm.dpm.setAutoTimeRequired(mdm.admin, false));
    }

    @SuppressWarnings("deprecation")
    private static List<PackageInfo> packages(PackageManager pm) {
        try {
            return pm.getInstalledPackages(PackageManager.MATCH_UNINSTALLED_PACKAGES | PackageManager.GET_PERMISSIONS);
        } catch (RuntimeException e) {
            MdmLog.write("list apps", e);
            return new ArrayList<>();
        }
    }

    private static void reversePackage(Mdm mdm, String pkg) {
        quietly(() -> {
            if (mdm.dpm.isApplicationHidden(mdm.admin, pkg)) mdm.dpm.setApplicationHidden(mdm.admin, pkg, false);
        });
        try {
            if (mdm.dpm.isPackageSuspended(mdm.admin, pkg)) {
                mdm.dpm.setPackagesSuspended(mdm.admin, new String[]{pkg}, false);
            }
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            // Not installed: nothing to resume
        }
        quietly(() -> {
            if (mdm.dpm.isUninstallBlocked(mdm.admin, pkg)) mdm.dpm.setUninstallBlocked(mdm.admin, pkg, false);
        });
    }

    /** Preinstalled apps that were turned off, by the App Toolbox or the user: an owner can't turn them on. */
    public static List<String> turnedOffApps(Context context) {
        PackageManager pm = context.getPackageManager();
        List<String> out = new ArrayList<>();
        for (ApplicationInfo a : pm.getInstalledApplications(PackageManager.MATCH_DISABLED_COMPONENTS)) {
            if (a.enabled || (a.flags & ApplicationInfo.FLAG_SYSTEM) == 0) continue;
            int how = pm.getApplicationEnabledSetting(a.packageName);
            if (how == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
                    || how == PackageManager.COMPONENT_ENABLED_STATE_DISABLED) out.add(a.loadLabel(pm).toString());
        }
        return out;
    }

    /** Preinstalled apps the App Toolbox took away ("pm uninstall --user 0") come back. */
    private static void restoreSystemApp(Mdm mdm, PackageInfo p) {
        if (p.applicationInfo == null) return;
        int flags = p.applicationInfo.flags;
        if ((flags & ApplicationInfo.FLAG_SYSTEM) != 0 && (flags & ApplicationInfo.FLAG_INSTALLED) == 0) {
            quietly(() -> {
                mdm.dpm.enableSystemApp(mdm.admin, p.packageName);
                MdmLog.write("restored " + p.packageName);
            });
        }
    }

    private static void resetPermissions(Mdm mdm, PackageInfo p) {
        if (p.requestedPermissions == null) return;
        PackageManager pm = mdm.context.getPackageManager();
        for (String permission : p.requestedPermissions) {
            if (!isDangerous(pm, permission)) continue;
            quietly(() -> {
                if (mdm.dpm.getPermissionGrantState(mdm.admin, p.packageName, permission)
                        != DevicePolicyManager.PERMISSION_GRANT_STATE_DEFAULT) {
                    mdm.dpm.setPermissionGrantState(mdm.admin, p.packageName, permission,
                            DevicePolicyManager.PERMISSION_GRANT_STATE_DEFAULT);
                }
            });
        }
    }

    @SuppressWarnings("deprecation")
    private static boolean isDangerous(PackageManager pm, String permission) {
        try {
            return (pm.getPermissionInfo(permission, 0).protectionLevel & PermissionInfo.PROTECTION_MASK_BASE)
                    == PermissionInfo.PROTECTION_DANGEROUS;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /** An app can't uninstall itself silently once it no longer owns the phone. */
    @SuppressLint("MissingPermission")
    private static void askToUninstall(Context context) {
        Intent uninstall = new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + context.getPackageName()))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        quietly(() -> {
            Notification n = Notices.builder(context, R.string.released_title, R.string.released_text)
                    .setContentIntent(PendingIntent.getActivity(context, 0, uninstall,
                            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE))
                    .setAutoCancel(true).build();
            context.getSystemService(NotificationManager.class).notify(Notices.RELEASED, n);
        });
        quietly(() -> context.startActivity(uninstall));
    }

    /** For the sweep: most apps have nothing to reverse, and a missing one is no news. */
    private static void quietly(Runnable r) {
        try {
            r.run();
        } catch (RuntimeException | LinkageError e) {
            if (com.simfone.mdm.BuildConfig.DEBUG) android.util.Log.v("SimFoneMDM", "sweep", e);
        }
    }
}
