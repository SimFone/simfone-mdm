/*
 * SimFone MDM
 * Based on Headwind MDM (https://h-mdm.com), Copyright (C) 2019 Headwind Solutions LLC.
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.policy;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.IntentSender;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;

import com.simfone.mdm.util.Hex;
import com.simfone.mdm.util.MdmLog;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Asks Android's package installer for something and waits for its answer. The answer is only a hint: callers
 * check the result with the package manager. Not for the main thread.
 */
final class InstallerCall {
    static final int NO_ANSWER = -100;
    private static final long TIMEOUT_S = 120;

    interface Request {
        void send(IntentSender answer) throws IOException;
    }

    private InstallerCall() {
    }

    /** @return a PackageInstaller.STATUS_… value or {@link #NO_ANSWER} */
    static int run(Context context, Request request) {
        byte[] random = new byte[16];
        new SecureRandom().nextBytes(random);
        // Below Android 13 any app may send to a receiver registered here, so the name can't be guessed
        String action = context.getPackageName() + ".INSTALLER." + Hex.encode(random);
        int[] status = {NO_ANSWER};
        CountDownLatch done = new CountDownLatch(1);
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                status[0] = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                done.countDown();
            }
        };
        HandlerThread thread = new HandlerThread("installer");
        thread.start();
        Handler handler = new Handler(thread.getLooper());
        IntentFilter filter = new IntentFilter(action);
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, null, handler, Context.RECEIVER_NOT_EXPORTED);
        } else {
            context.registerReceiver(receiver, filter, null, handler);
        }
        try {
            // Mutable: the installer adds its answer
            int flags = PendingIntent.FLAG_ONE_SHOT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            request.send(PendingIntent.getBroadcast(context, 0,
                    new Intent(action).setPackage(context.getPackageName()), flags).getIntentSender());
            done.await(TIMEOUT_S, TimeUnit.SECONDS);
        } catch (IOException | RuntimeException e) {
            MdmLog.write("package installer", e);
            status[0] = PackageInstaller.STATUS_FAILURE;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            context.unregisterReceiver(receiver);
            thread.quitSafely();
        }
        return status[0];
    }

    static String name(int status) {
        switch (status) {
            case PackageInstaller.STATUS_PENDING_USER_ACTION: return "needs_user";
            case PackageInstaller.STATUS_FAILURE_BLOCKED: return "blocked";
            case PackageInstaller.STATUS_FAILURE_ABORTED: return "aborted";
            case PackageInstaller.STATUS_FAILURE_INVALID: return "invalid_apk";
            case PackageInstaller.STATUS_FAILURE_CONFLICT: return "conflict";
            case PackageInstaller.STATUS_FAILURE_STORAGE: return "no_space";
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE: return "incompatible";
            case NO_ANSWER: return "no_answer";
            default: return "failed";
        }
    }
}
