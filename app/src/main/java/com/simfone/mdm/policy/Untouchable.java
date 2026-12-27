/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.policy;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.telecom.TelecomManager;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;

import com.simfone.mdm.Mdm;
import com.simfone.mdm.util.MdmLog;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Apps that are never hidden, suspended or removed: this one, Android's core, and whatever this phone uses to call,
 * type, show its home screen and receive emergency alerts. Where Android can't say which app that is, every app that could be it counts.
 */
final class Untouchable {
    /** Emergency alerts, before and since Android 11. Makers ship their own app for them (Kyocera does). */
    private static final String[] ALERTS = {"android.provider.Telephony.SMS_EMERGENCY_CB_RECEIVED",
            "android.provider.action.SMS_EMERGENCY_CB_RECEIVED"};

    private Untouchable() {
    }

    static Set<String> all(Mdm mdm) {
        Set<String> out = inUse(mdm);
        out.addAll(CorePackages.ALL);
        return out;
    }

    /** Without the core packages. */
    static Set<String> inUse(Mdm mdm) {
        Context context = mdm.context;
        PackageManager pm = context.getPackageManager();
        Set<String> out = new LinkedHashSet<>();
        out.add(context.getPackageName());

        Intent dial = new Intent(Intent.ACTION_DIAL, Uri.parse("tel:"));
        TelecomManager telecom = context.getSystemService(TelecomManager.class);
        String builtIn = Build.VERSION.SDK_INT < 29 ? null : ask("built-in dialer", () -> telecom.getSystemDialerPackage());
        if (builtIn != null) out.add(builtIn);
        else addAll(out, pm, dial, true);
        String dialer = ask("dialer", () -> telecom.getDefaultDialerPackage());
        if (dialer != null) out.add(dialer);
        else addAll(out, pm, dial, false);

        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        String screen = ask("home screen", () -> {
            ResolveInfo r = pm.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
            return r == null || r.activityInfo == null ? null : r.activityInfo.packageName;
        });
        // "android" is Android's question which one to use; the other is its stand-in while there is none
        if (screen != null && !"android".equals(screen) && !CorePackages.SETTINGS.equals(screen)) out.add(screen);
        else addAll(out, pm, home, false);

        String keyboard = ask("keyboard", () -> {
            ComponentName c = ComponentName.unflattenFromString(Settings.Secure.getString(
                    context.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD));
            return c == null ? null : c.getPackageName();
        });
        if (keyboard != null) {
            out.add(keyboard);
        } else {
            ask("keyboards", () -> {
                for (InputMethodInfo i : context.getSystemService(InputMethodManager.class).getInputMethodList()) {
                    out.add(i.getPackageName());
                }
                return null;
            });
        }
        for (String alert : ALERTS) {
            ask("emergency alerts", () -> {
                addApps(out, pm.queryBroadcastReceivers(new Intent(alert), PackageManager.MATCH_UNINSTALLED_PACKAGES), true);
                return null;
            });
        }
        out.removeAll(CorePackages.ALL);
        return out;
    }

    /** Hidden apps too: a rule from before may have hidden the wrong one. */
    private static void addAll(Set<String> out, PackageManager pm, Intent intent, boolean builtInOnly) {
        ask("apps for " + intent.getAction(), () -> {
            addApps(out, pm.queryIntentActivities(intent, PackageManager.MATCH_UNINSTALLED_PACKAGES), builtInOnly);
            return null;
        });
    }

    private static void addApps(Set<String> out, List<ResolveInfo> found, boolean builtInOnly) {
        for (ResolveInfo r : found) {
            if (r.activityInfo == null) continue;
            boolean builtIn = (r.activityInfo.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            if (builtIn || !builtInOnly) out.add(r.activityInfo.packageName);
        }
    }

    /** @return null when Android doesn't know or the question fails */
    private static String ask(String what, Supplier<String> question) {
        try {
            String answer = question.get();
            return answer == null || answer.isEmpty() ? null : answer;
        } catch (RuntimeException | LinkageError e) {
            MdmLog.write(what, e);
            return null;
        }
    }
}
