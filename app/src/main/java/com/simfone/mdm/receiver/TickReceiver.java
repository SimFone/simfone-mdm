/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.receiver;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Build;
import android.os.SystemClock;

import com.simfone.mdm.Mdm;
import com.simfone.mdm.odoo.Backoff;
import com.simfone.mdm.odoo.CheckIn;
import com.simfone.mdm.policy.PolicyEnforcer;
import com.simfone.mdm.util.MdmLog;

/**
 * Wakes the app for a check-in, or to lock again after an unlock.
 *
 * An alarm rather than JobScheduler: it works the same on Android 7 to 14, also in Doze, with minutes to spare.
 * Android holds the wake lock while the receiver works, so the app needs none of its own.
 */
public final class TickReceiver extends BroadcastReceiver {
    private static final String TICK = "com.simfone.mdm.TICK";
    private static final String NETWORK = "com.simfone.mdm.NETWORK";
    private static final String RELOCK = "com.simfone.mdm.RELOCK";
    private static final long FLAPPING_MS = 60_000;

    private static volatile long lastNetwork = -FLAPPING_MS;

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (NETWORK.equals(action)) {
            // A network that comes and goes must not mean a request every time; the alarm still stands
            long now = SystemClock.elapsedRealtime();
            if (now - lastNetwork < FLAPPING_MS) return;
            lastNetwork = now;
        }
        Mdm mdm = Mdm.get(context);
        Background.run(this, "tick", () -> {
            if (RELOCK.equals(action)) {
                PolicyEnforcer.endUnlockIfOver(mdm);
                PolicyEnforcer.refresh(mdm);
            } else {
                CheckIn.run(mdm);
            }
        });
    }

    public static void checkInAfter(Context context, int seconds) {
        alarm(context, TICK, Backoff.spread(seconds * 1000L, Math.random()));
    }

    /** Checks that the rules are back in force after an unlock, or if the app died during an install. */
    public static void relockIn(Context context, int seconds) {
        alarm(context, RELOCK, seconds * 1000L);
    }

    private static void alarm(Context context, String action, long ms) {
        context.getSystemService(AlarmManager.class).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + ms, intent(context, action));
    }

    /** Checks in as soon as there is a network. Only call without one, or it fires at once. */
    public static void onNetwork(Context context) {
        try {
            context.getSystemService(ConnectivityManager.class).registerNetworkCallback(new NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), intent(context, NETWORK));
        } catch (RuntimeException e) {
            MdmLog.write("wait for network", e);  // the next alarm still comes
        }
    }

    public static void cancelAll(Context context) {
        AlarmManager alarms = context.getSystemService(AlarmManager.class);
        alarms.cancel(intent(context, TICK));
        alarms.cancel(intent(context, RELOCK));
        try {
            context.getSystemService(ConnectivityManager.class).unregisterNetworkCallback(intent(context, NETWORK));
        } catch (RuntimeException e) {
            // None was waiting
        }
    }

    private static PendingIntent intent(Context context, String action) {
        // Android adds the network to that one, so it has to be mutable
        int mutable = !NETWORK.equals(action) ? PendingIntent.FLAG_IMMUTABLE
                : Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
        return PendingIntent.getBroadcast(context, 0, new Intent(context, TickReceiver.class).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT | mutable);
    }
}
