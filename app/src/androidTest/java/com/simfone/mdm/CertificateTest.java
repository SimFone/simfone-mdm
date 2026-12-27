/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;

import javax.net.ssl.SSLHandshakeException;

/**
 * Tries the release build's network rules against real servers. Needs internet. It is an Instrumentation of its
 * own, because the usual test runner would bring in androidx.
 *
 *   ./gradlew -PcertificateTest -PSIMFONE_COMMAND_PUBKEY=… -PSIMFONE_SEAL_PUBKEY=… assembleRelease assembleReleaseAndroidTest
 *   adb install app-release.apk; adb install app-release-androidTest.apk
 *   adb shell am instrument -w com.simfone.mdm.test/com.simfone.mdm.CertificateTest
 */
public final class CertificateTest extends Instrumentation {
    private final Bundle report = new Bundle();
    private boolean good = true;

    @Override
    public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override
    public void onStart() {
        expect("https://valid.x1.test-certs.letsencrypt.org/", "accepted");
        expect("https://valid.x2.test-certs.letsencrypt.org/", "accepted");
        // Let's Encrypt's newer roots, vouched for by X1 and X2
        expect("https://valid.ye.test-certs.letsencrypt.org/", "accepted");
        expect("https://valid.yr.test-certs.letsencrypt.org/", "accepted");
        expect("https://expired.x1.test-certs.letsencrypt.org/", "certificate refused");
        expect("https://www.google.com/", "certificate refused");
        expect("https://self-signed.badssl.com/", "certificate refused");
        expect("https://wrong.host.badssl.com/", "certificate refused");
        expect("http://example.com/", "plain HTTP refused");
        expect("http://127.0.0.1:8300/", "plain HTTP refused");
        report.putString("result", good ? "OK" : "FAILED");
        finish(good ? Activity.RESULT_OK : Activity.RESULT_CANCELED, report);
    }

    private void expect(String url, String expected) {
        String outcome;
        try {
            // The app's context decides which network rules count
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15_000);
            c.setReadTimeout(15_000);
            c.setInstanceFollowRedirects(false);
            c.getResponseCode();
            c.disconnect();
            outcome = "accepted";
        } catch (SSLHandshakeException | javax.net.ssl.SSLPeerUnverifiedException e) {
            outcome = "certificate refused";
        } catch (IOException e) {
            outcome = String.valueOf(e.getMessage()).contains("Cleartext") ? "plain HTTP refused" : e.toString();
        }
        good &= outcome.equals(expected);
        report.putString(url, outcome + (outcome.equals(expected) ? "" : "   EXPECTED: " + expected));
    }
}
