/*
 * SimFone MDM
 * Based on Headwind MDM (https://h-mdm.com), Copyright (C) 2019 Headwind Solutions LLC.
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.policy;

import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;

import com.simfone.mdm.Mdm;
import com.simfone.mdm.util.Hex;
import com.simfone.mdm.util.MdmLog;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Installs an APK whose size and hash were checked while downloading. Before Android gets it: the package
 * name, the version and the signing certificate must be the expected ones, and it must not be older than, or
 * signed by someone else than, the app that is there.
 */
public final class AppInstaller {
    private AppInstaller() {
    }

    /** @return null when the installed app allows this install, otherwise a short code */
    public static String checkInstalled(PackageManager pm, String pkg, long version, String certSha256) {
        PackageInfo there = AppRemover.installed(pm, pkg);
        if (there == null) return null;
        String cert = installedCert(pm, pkg);
        if (cert == null || !cert.equals(certSha256)) return "other_certificate";
        return version(there) > version ? "older" : null;
    }

    /** @return null when installed, otherwise a short code */
    public static String install(Mdm mdm, File apk, String pkg, long version, String certSha256) {
        PackageManager pm = mdm.context.getPackageManager();
        String problem = checkFile(pm, apk, pkg, version, certSha256);
        if (problem == null) problem = checkInstalled(pm, pkg, version, certSha256);
        if (problem != null) return problem;
        int status = PolicyEnforcer.whileInstallsAllowed(mdm, () -> InstallerCall.run(mdm.context, answer -> {
            PackageInstaller installer = pm.getPackageInstaller();
            PackageInstaller.SessionParams params =
                    new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(pkg);
            params.setSize(apk.length());
            int id = installer.createSession(params);
            try (PackageInstaller.Session session = installer.openSession(id)) {
                try (InputStream in = new FileInputStream(apk);
                     OutputStream out = session.openWrite("app", 0, apk.length())) {
                    byte[] buffer = new byte[64 * 1024];
                    for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
                    session.fsync(out);
                } catch (IOException | RuntimeException e) {
                    session.abandon();
                    throw e;
                }
                session.commit(answer);
            }
        }));
        PackageInfo after = AppRemover.installed(pm, pkg);
        if (after != null && version(after) == version) {
            MdmLog.write("installed " + pkg);
            return null;
        }
        String name = InstallerCall.name(status);
        MdmLog.write("install " + pkg + ": " + name);
        return name;
    }

    /** @return null when the file is the expected app, otherwise a short code */
    public static String checkFile(PackageManager pm, File apk, String pkg, long version, String certSha256) {
        PackageInfo info = archive(pm, apk);
        if (info == null) return "invalid_apk";
        if (!pkg.equals(info.packageName)) return "other_package";
        if (version(info) != version) return "other_version";
        String cert = cert(info);
        return cert != null && cert.equals(certSha256) ? null : "other_certificate";
    }

    @SuppressWarnings("deprecation")
    private static PackageInfo archive(PackageManager pm, File apk) {
        if (Build.VERSION.SDK_INT >= 28) {
            PackageInfo info = pm.getPackageArchiveInfo(apk.getPath(), PackageManager.GET_SIGNING_CERTIFICATES);
            if (info != null && info.signingInfo != null) return info;
        }
        return pm.getPackageArchiveInfo(apk.getPath(), PackageManager.GET_SIGNATURES);
    }

    /** SHA-256 of the certificate an installed app was first signed with; null when absent or signed by several. */
    @SuppressWarnings("deprecation")
    public static String installedCert(PackageManager pm, String pkg) {
        try {
            return cert(pm.getPackageInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES
                    | (Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES)));
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private static String cert(PackageInfo info) {
        Signature[] signers = info.signatures;
        if (Build.VERSION.SDK_INT >= 28 && info.signingInfo != null) {
            if (info.signingInfo.hasMultipleSigners()) return null;
            // Oldest first: the one Android 7 sees too, also after a change of key
            Signature[] history = info.signingInfo.getSigningCertificateHistory();
            return history == null || history.length == 0 ? null : Hex.sha256(history[0].toByteArray());
        }
        return signers == null || signers.length != 1 ? null : Hex.sha256(signers[0].toByteArray());
    }

    @SuppressWarnings("deprecation")
    public static long version(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }
}
