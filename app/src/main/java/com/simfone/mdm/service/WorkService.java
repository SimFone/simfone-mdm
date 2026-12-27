/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.service;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import com.simfone.mdm.R;
import com.simfone.mdm.util.MdmLog;

import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Longer work: joining, commands, installs. One piece at a time, in the foreground with a notice, so that Android
 * neither stops it nor cuts its network while the phone is idle. Nothing here is needed after the process dies:
 * the next check-in finds out what is left to do.
 */
public final class WorkService extends Service {
    private static final long MAX_AWAKE_MS = 15 * 60_000;

    private static final class Work {
        final int notice;
        final boolean location;
        final Runnable run;

        Work(int notice, boolean location, Runnable run) {
            this.notice = notice;
            this.location = location;
            this.run = run;
        }
    }

    private static final ConcurrentLinkedQueue<Work> queue = new ConcurrentLinkedQueue<>();
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private int unfinished;

    /** @return false when Android doesn't let the service start; the work is then not run */
    public static boolean run(Context context, int notice, boolean location, Runnable run) {
        Work work = new Work(notice, location, run);
        queue.add(work);
        Intent intent = new Intent(context, WorkService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent);
            else context.startService(intent);
            return true;
        } catch (RuntimeException e) {
            MdmLog.write("start work", e);
            queue.remove(work);
            return false;
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        show(R.string.work_running, false);
        unfinished++;
        worker.execute(() -> {
            Work work = queue.poll();
            if (work != null) runAwake(work);
            main.post(() -> {
                if (--unfinished > 0) return;
                stopForeground(true);
                stopSelf();
            });
        });
        return START_NOT_STICKY;
    }

    private void runAwake(Work work) {
        PowerManager.WakeLock awake = getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "simfone:mdm-work");
        awake.setReferenceCounted(false);
        awake.acquire(MAX_AWAKE_MS);
        try {
            show(work.notice, work.location);
            work.run.run();
        } catch (RuntimeException e) {
            MdmLog.write("work", e);
        } finally {
            awake.release();
        }
    }

    private void show(int text, boolean location) {
        android.app.Notification notice =
                Notices.builder(this, location ? R.string.location_title : R.string.app_name, text).build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(Notices.WORK, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    | (location ? ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION : 0));
        } else {
            startForeground(Notices.WORK, notice);
        }
    }
}
