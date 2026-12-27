/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.policy;

import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiManager;

import com.simfone.mdm.Mdm;
import com.simfone.mdm.odoo.Rules;
import com.simfone.mdm.util.MdmLog;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * The rule "wifi: false". It could cut the phone off for good, so it is carried out only right after a check-in
 * worked and while another network is connected. Takes up to 20 seconds; not for the main thread.
 */
public final class WifiOff {
    private static final long WAIT_S = 20;

    private WifiOff() {
    }

    public static void afterCheckIn(Mdm mdm) {
        try {
            mdm.state.setWifiProblem(run(mdm));
        } catch (RuntimeException e) {
            MdmLog.write("wifi", e);
            mdm.state.setWifiProblem("failed");
        }
    }

    /** @return null when there is nothing left to do, otherwise a short code */
    @SuppressWarnings("deprecation")
    private static String run(Mdm mdm) {
        WifiManager wifi = mdm.context.getSystemService(WifiManager.class);
        if (wifi == null || !wifi.isWifiEnabled() || !isWanted(mdm)) return null;
        ConnectivityManager networks = mdm.context.getSystemService(ConnectivityManager.class);
        if (isOtherConnected(networks)) return off(mdm, wifi);
        // While on Wi-Fi, Android closes the mobile connection. Asking for it shows whether there is one.
        CountDownLatch mobile = new CountDownLatch(1);
        ConnectivityManager.NetworkCallback answer = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network network) {
                mobile.countDown();
            }
        };
        networks.requestNetwork(new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), answer);
        try {
            return mobile.await(WAIT_S, TimeUnit.SECONDS) ? off(mdm, wifi) : "no_other_network";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "no_other_network";
        } finally {
            networks.unregisterNetworkCallback(answer);
        }
    }

    private static boolean isWanted(Mdm mdm) {
        Rules rules = mdm.state.rules();
        return mdm.isManaging() && PolicyEnforcer.unlockedMs(mdm) == 0 && rules != null
                && Boolean.FALSE.equals(rules.wifi);
    }

    @SuppressWarnings("deprecation")
    private static boolean isOtherConnected(ConnectivityManager networks) {
        for (Network n : networks.getAllNetworks()) {
            NetworkCapabilities c = networks.getNetworkCapabilities(n);
            if (c != null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    && !c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return true;
        }
        return false;
    }

    @SuppressWarnings("deprecation")
    private static String off(Mdm mdm, WifiManager wifi) {
        // Asked again: an unlock or a release may have come in between
        synchronized (PolicyEnforcer.class) {
            return !isWanted(mdm) || wifi.setWifiEnabled(false) ? null : "failed";
        }
    }
}
