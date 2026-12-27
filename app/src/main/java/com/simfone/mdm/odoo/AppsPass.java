/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import com.simfone.mdm.Mdm;
import com.simfone.mdm.policy.AppInstaller;
import com.simfone.mdm.policy.AppRemover;
import com.simfone.mdm.util.MdmLog;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Installs and removes the apps in the rules. What fails is tried again later, waiting longer each time. */
final class AppsPass {
    private static final long KEEP_FREE = 50L * 1024 * 1024;
    private static final long FIRST_WAIT_MS = 10 * 60_000;
    private static final long MAX_WAIT_MS = 24 * 3600_000;

    private static final class Failure {
        int count;
        long retryAt;
        String error;
    }

    /** Failures in this process; after a restart, or with new rules, everything may be tried again at once. */
    private static final Map<String, Failure> failures = new HashMap<>();

    private AppsPass() {
    }

    /** Apps that aren't as the rules want them and may be tried now. */
    static List<Rules.App> todo(Mdm mdm, Rules rules) {
        PackageManager pm = mdm.context.getPackageManager();
        List<Rules.App> out = new ArrayList<>();
        for (Rules.App a : rules.apps) if (!isDone(pm, a) && waiting(mdm, a) == null) out.add(a);
        return out;
    }

    private static boolean isDone(PackageManager pm, Rules.App a) {
        PackageInfo there = AppRemover.installed(pm, a.packageName);
        if (a.remove) {
            return there == null || AppRemover.isFactoryApp(there);
        }
        return there != null && AppInstaller.version(there) >= a.versionCode
                && a.certSha256.equals(AppInstaller.installedCert(pm, a.packageName));
    }

    /** For new rules: what was wrong may have been put right. */
    static synchronized void retryAll() {
        failures.clear();
    }

    /** The error of the last try while it is too early for another, otherwise null. */
    private static synchronized String waiting(Mdm mdm, Rules.App a) {
        Failure f = failures.get(a.packageName);
        return f == null || mdm.clock.runningMs() >= f.retryAt ? null : f.error;
    }

    private static synchronized void failed(Mdm mdm, Rules.App a, String error) {
        Failure f = failures.computeIfAbsent(a.packageName, k -> new Failure());
        f.count++;
        f.error = error;
        f.retryAt = mdm.clock.runningMs() + Math.min(MAX_WAIT_MS, FIRST_WAIT_MS << Math.min(f.count - 1, 10));
    }

    static void run(Mdm mdm, Rules rules) {
        List<Rules.Problem> problems = new ArrayList<>();
        for (Rules.App a : rules.apps) {
            if (isDone(mdm.context.getPackageManager(), a)) continue;
            String error = waiting(mdm, a);
            if (error == null) {
                error = a.remove ? AppRemover.remove(mdm, a.packageName) : install(mdm, a);
                if (error == null) continue;
                failed(mdm, a, error);
            }
            problems.add(new Rules.Problem("app:" + a.packageName, error));
        }
        mdm.state.setAppProblems(problems);
    }

    private static String install(Mdm mdm, Rules.App a) {
        return install(mdm, a.packageName, a.versionCode, a.certSha256, a.url, a.size, a.sha256, null);
    }

    /**
     * @param beforeInstall last step before Android gets the checked APK; false stops it. May be null
     * @return null when installed, otherwise a short code
     */
    static String install(Mdm mdm, String pkg, long version, String cert, String url, long size, String sha256,
                          java.util.function.BooleanSupplier beforeInstall) {
        // Before spending data on it
        String problem = AppInstaller.checkInstalled(mdm.context.getPackageManager(), pkg, version, cert);
        if (problem != null) return problem;
        File folder = new File(mdm.context.getCacheDir(), "apk");
        clean(folder);
        if (!folder.mkdirs() && !folder.isDirectory()) return "storage";
        if (folder.getUsableSpace() < 2 * size + KEEP_FREE) return "no_space";
        File apk = new File(folder, "new.apk");
        try {
            mdm.api.download(url, size, sha256, apk);
            problem = AppInstaller.checkFile(mdm.context.getPackageManager(), apk, pkg, version, cert);
            if (problem == null && beforeInstall != null && !beforeInstall.getAsBoolean()) problem = "storage";
            return problem != null ? problem : AppInstaller.install(mdm, apk, pkg, version, cert);
        } catch (ApiException e) {
            return e.code;
        } catch (IOException e) {
            MdmLog.write("download " + pkg, e);
            return "network";
        } finally {
            clean(folder);
        }
    }

    private static void clean(File folder) {
        File[] files = folder.listFiles();
        //noinspection ResultOfMethodCallIgnored
        if (files != null) for (File f : files) f.delete();
    }
}
