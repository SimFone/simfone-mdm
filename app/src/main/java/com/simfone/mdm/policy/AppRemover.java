/*
 * SimFone MDM
 * Based on Headwind MDM (https://h-mdm.com), Copyright (C) 2019 Headwind Solutions LLC.
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.policy;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import com.simfone.mdm.Mdm;
import com.simfone.mdm.util.MdmLog;

import java.util.Collections;

/**
 * Uninstalls an app and checks that it is gone. First clears what would make that fail or be skipped: hidden
 * (Android reports hidden apps as not installed), suspended, uninstall blocked.
 */
public final class AppRemover {
    private AppRemover() {
    }

    /** @return null when gone, or a preinstalled app that {@link PolicyEnforcer} hides; otherwise a short code */
    public static String remove(Mdm mdm, String pkg) {
        PackageManager pm = mdm.context.getPackageManager();
        if (PolicyEnforcer.untouchable(mdm).contains(pkg)) return "refused";
        PackageInfo info = installed(pm, pkg);
        if (info == null) return forget(mdm, pkg);
        if (isFactoryApp(info)) return null;

        quietly(() -> mdm.dpm.setUninstallBlocked(mdm.admin, pkg, false));
        quietly(() -> mdm.dpm.setApplicationHidden(mdm.admin, pkg, false));
        quietly(() -> mdm.dpm.setPackagesSuspended(mdm.admin, new String[]{pkg}, false));
        int status = PolicyEnforcer.whileInstallsAllowed(mdm, () -> InstallerCall.run(mdm.context,
                answer -> pm.getPackageInstaller().uninstall(pkg, answer)));

        PackageInfo after = installed(pm, pkg);
        for (int i = 0; i < 10 && after != null && isUpdated(after) == isUpdated(info); i++) {
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            after = installed(pm, pkg);
        }
        if (after == null) {
            MdmLog.write("removed " + pkg);
            return forget(mdm, pkg);
        }
        // Updates of a preinstalled app are gone; the factory version stays and gets hidden
        if (isUpdated(info) && !isUpdated(after)) return null;
        MdmLog.write("remove " + pkg + ": " + InstallerCall.name(status));
        return "not_removed";
    }

    /** Installed for this user, hidden apps included; otherwise null. */
    public static PackageInfo installed(PackageManager pm, String pkg) {
        try {
            PackageInfo info = pm.getPackageInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES);
            boolean here = info.applicationInfo != null
                    && (info.applicationInfo.flags & ApplicationInfo.FLAG_INSTALLED) != 0;
            return here ? info : null;
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    static boolean isPreinstalled(PackageInfo info) {
        return (info.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
    }

    /** Preinstalled and never updated: an app can't remove it, so it is hidden. */
    public static boolean isFactoryApp(PackageInfo info) {
        return isPreinstalled(info) && !isUpdated(info);
    }

    private static boolean isUpdated(PackageInfo info) {
        return (info.applicationInfo.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
    }

    private static String forget(Mdm mdm, String pkg) {
        PolicyLedger ledger = PolicyLedger.get(mdm.context);
        for (String list : new String[]{PolicyLedger.HIDDEN, PolicyLedger.SUSPENDED, PolicyLedger.UNINSTALL_BLOCKED}) {
            ledger.remove(list, Collections.singleton(pkg));
        }
        return null;
    }

    private static void quietly(Runnable r) {
        try {
            r.run();
        } catch (RuntimeException e) {
            MdmLog.write("prepare removal", e);
        }
    }
}
