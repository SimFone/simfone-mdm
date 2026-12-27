/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.SystemClock;
import android.telephony.TelephonyManager;

import com.simfone.mdm.BuildConfig;
import com.simfone.mdm.Mdm;
import com.simfone.mdm.policy.AppInstaller;
import com.simfone.mdm.policy.PolicyEnforcer;
import com.simfone.mdm.security.PhoneKeys;
import com.simfone.mdm.util.Hex;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.List;

/** What the phone tells Odoo about itself: only the fields in docs/mdm-api.md. */
final class DeviceStatus {
    private static final int MAX_ABIS = 8;
    private static final int MAX_APPS = 1000;
    /** Leaves room for the rest of the status in the 256 KB of a request. */
    private static final int MAX_APPS_TEXT = 200 * 1024;

    private DeviceStatus() {
    }

    static JSONObject forJoin(Mdm mdm) {
        JSONObject o = Http.json("manufacturer", cut(Build.MANUFACTURER, 60), "model", cut(Build.MODEL, 60),
                "package", mdm.context.getPackageName());
        common(o, mdm.context);
        return o;
    }

    static JSONObject forCheckIn(Mdm mdm) {
        Intent battery = mdm.context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int level = battery == null ? -1 : battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = battery == null ? 100 : Math.max(1, battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100));
        JSONObject o = Http.json("charging", battery != null && battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0,
                "uptime_s", SystemClock.elapsedRealtime() / 1000,
                "free_mb", mdm.context.getFilesDir().getUsableSpace() / (1024 * 1024),
                "state", PolicyEnforcer.unlockedMs(mdm) > 0 ? "unlocked" : "managed",
                "key_in_hardware", PhoneKeys.inHardware(mdm.state.slot()));
        common(o, mdm.context);
        JSONArray errors = new JSONArray();
        for (Rules.Problem p : mdm.state.problems()) errors.put(Http.json("rule", p.rule, "error", p.error));
        try {
            if (level >= 0) o.put("battery", Math.min(100, level * 100 / scale));
            o.put("rule_errors", errors);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        return o;
    }

    private static void common(JSONObject o, Context context) {
        try {
            o.put("android", cut(Build.VERSION.RELEASE, 20)).put("sdk", Build.VERSION.SDK_INT)
                    .put("build", cut(Build.DISPLAY, 100)).put("app_version", BuildConfig.VERSION_NAME)
                    .put("app_version_code", BuildConfig.VERSION_CODE);
            JSONArray abis = new JSONArray();
            for (String abi : Build.SUPPORTED_ABIS) if (abis.length() < MAX_ABIS) abis.put(cut(abi, 30));
            o.put("abis", abis);
            String imei = imei(context);
            if (imei != null) o.put("imei", imei);
            String serial = serial();
            if (serial != null) o.put("serial", serial);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Installed apps, hidden ones included, in a fixed order. */
    @SuppressWarnings("deprecation")
    static JSONArray apps(Mdm mdm) {
        List<PackageInfo> all = mdm.context.getPackageManager()
                .getInstalledPackages(PackageManager.MATCH_UNINSTALLED_PACKAGES);
        all.sort((a, b) -> a.packageName.compareTo(b.packageName));
        JSONArray out = new JSONArray();
        int text = 0;
        for (PackageInfo p : all) {
            ApplicationInfo app = p.applicationInfo;
            if (app == null || (app.flags & ApplicationInfo.FLAG_INSTALLED) == 0 || out.length() >= MAX_APPS) continue;
            JSONObject o = Http.json("package", p.packageName, "version", cut(p.versionName, 60),
                    "version_code", Math.min(AppInstaller.version(p), Integer.MAX_VALUE), "system", (app.flags & ApplicationInfo.FLAG_SYSTEM) != 0,
                    "enabled", app.enabled && !mdm.dpm.isApplicationHidden(mdm.admin, p.packageName));
            text += o.toString().getBytes(StandardCharsets.UTF_8).length + 1;
            if (text > MAX_APPS_TEXT) break;
            out.put(o);
        }
        return out;
    }

    static String hash(JSONArray apps) {
        return Hex.sha256(apps.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static String cut(String s, int max) {
        return s == null ? "" : s.length() > max ? s.substring(0, max) : s;
    }

    @SuppressLint({"MissingPermission", "HardwareIds"})
    @SuppressWarnings("deprecation")
    private static String imei(Context context) {
        try {
            TelephonyManager phone = context.getSystemService(TelephonyManager.class);
            String imei = phone == null ? null : Build.VERSION.SDK_INT >= 26 ? phone.getImei(0) : phone.getDeviceId(0);
            return imei != null && imei.matches("\\d{14,16}") ? imei : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** The one "adb devices" shows, which is what the App Toolbox knows. */
    @SuppressLint({"MissingPermission", "HardwareIds"})
    @SuppressWarnings("deprecation")
    private static String serial() {
        try {
            String s = Build.VERSION.SDK_INT >= 26 ? Build.getSerial() : Build.SERIAL;
            return s == null || s.isEmpty() || Build.UNKNOWN.equals(s) ? null : cut(s, 60);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
