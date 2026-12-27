/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.os.Build;

import com.simfone.mdm.R;

/** The app's notifications. */
public final class Notices {
    static final int WORK = 1;
    public static final int RELEASED = 2;
    static final int LOCATED = 3;
    private static final String CHANNEL = "mdm";

    private Notices() {
    }

    @SuppressWarnings("deprecation")
    public static Notification.Builder builder(Context context, int title, int text) {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            context.getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(
                    CHANNEL, context.getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW));
            b = new Notification.Builder(context, CHANNEL);
        } else {
            b = new Notification.Builder(context);
        }
        String line = context.getString(text);
        return b.setSmallIcon(R.drawable.ic_notice).setContentTitle(context.getString(title)).setContentText(line)
                .setStyle(new Notification.BigTextStyle().bigText(line));
    }

    /** Stays after the work is done: a short notice could be missed with the phone closed. */
    public static void located(Context context, boolean found) {
        context.getSystemService(NotificationManager.class).notify(LOCATED, builder(context, R.string.location_title,
                found ? R.string.location_sent : R.string.location_not_found).setAutoCancel(true)
                .setShowWhen(true).build());
    }
}
