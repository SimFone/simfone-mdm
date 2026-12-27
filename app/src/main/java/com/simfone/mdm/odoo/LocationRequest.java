/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

import android.annotation.SuppressLint;
import android.content.Context;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.HandlerThread;
import android.os.SystemClock;

import com.simfone.mdm.Mdm;
import com.simfone.mdm.policy.LocationSwitch;
import com.simfone.mdm.policy.PolicyEnforcer;
import com.simfone.mdm.util.MdmLog;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** One location for a "location" command. The coordinates are only ever in memory: not stored, not logged. */
final class LocationRequest {
    private static final float GOOD_ENOUGH_M = 100;
    private static final long SWITCH_ON_MS = 1500;

    private LocationRequest() {
    }

    /** @return the best location measured since this call, or null; never an older one */
    @SuppressLint("MissingPermission")
    static Location get(Mdm mdm, int timeoutS) throws InterruptedException {
        long start = SystemClock.elapsedRealtimeNanos();
        PolicyEnforcer.grantOwnPermissions(mdm);
        LocationManager manager = (LocationManager) mdm.context.getSystemService(Context.LOCATION_SERVICE);
        if (manager == null) return null;
        HandlerThread thread = new HandlerThread("location");
        thread.start();
        Location[] best = {null};
        CountDownLatch done = new CountDownLatch(1);
        LocationListener listener = new LocationListener() {
            @Override
            public void onLocationChanged(Location l) {
                if (l.isFromMockProvider() || l.getElapsedRealtimeNanos() < start) return;
                synchronized (best) {
                    if (best[0] == null || l.getAccuracy() < best[0].getAccuracy()) best[0] = l;
                }
                if (l.hasAccuracy() && l.getAccuracy() <= GOOD_ENOUGH_M) done.countDown();
            }

            // Not optional before Android 11
            @Override
            public void onStatusChanged(String provider, int status, Bundle extras) {
            }

            @Override
            public void onProviderEnabled(String provider) {
            }

            @Override
            public void onProviderDisabled(String provider) {
            }
        };
        try {
            if (!LocationSwitch.borrow(mdm)) return null;
            Thread.sleep(SWITCH_ON_MS);
            List<String> providers = manager.getProviders(true);
            MdmLog.write("location: providers " + providers);
            for (String p : providers) {
                if (!LocationManager.PASSIVE_PROVIDER.equals(p)) {
                    manager.requestLocationUpdates(p, 0, 0, listener, thread.getLooper());
                }
            }
            done.await(timeoutS, TimeUnit.SECONDS);
        } catch (RuntimeException e) {
            MdmLog.write("location", e);
        } finally {
            manager.removeUpdates(listener);
            LocationSwitch.giveBack(mdm);
            thread.quitSafely();
        }
        synchronized (best) {
            return best[0];
        }
    }
}
