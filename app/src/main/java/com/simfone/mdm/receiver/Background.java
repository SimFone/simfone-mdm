/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.receiver;

import android.content.BroadcastReceiver;
import android.os.Handler;
import android.os.Looper;

import com.simfone.mdm.util.MdmLog;

import java.util.concurrent.atomic.AtomicBoolean;

/** Runs a receiver's work off the main thread, while Android keeps the phone awake for the broadcast. */
final class Background {
    /** Android calls the app frozen when a background broadcast takes 60 seconds. */
    private static final long LIMIT_MS = 50_000;

    private Background() {
    }

    static void run(BroadcastReceiver receiver, String name, Runnable work) {
        BroadcastReceiver.PendingResult result = receiver.goAsync();
        AtomicBoolean finished = new AtomicBoolean();
        Runnable finish = () -> {
            if (finished.compareAndSet(false, true) && result != null) result.finish();
        };
        Handler main = new Handler(Looper.getMainLooper());
        main.postDelayed(finish, LIMIT_MS);
        new Thread(() -> {
            try {
                work.run();
            } catch (RuntimeException e) {
                MdmLog.write(name, e);
            } finally {
                main.removeCallbacks(finish);
                finish.run();
            }
        }, name).start();
    }
}
