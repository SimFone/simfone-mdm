/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;

public class HttpTest {
    /** A hacked server could set the phone's time for good, and no signed command would be valid any more. */
    @Test
    public void refusesATimeAfterTheCertificatesEnd() throws Exception {
        long end = 1_800_000_000L;
        Http.checkTime(new JSONObject(), end);
        Http.checkTime(new JSONObject().put("server_time", end), end);
        ApiException e = assertThrows(ApiException.class,
                () -> Http.checkTime(new JSONObject().put("server_time", 1L << 40), end));
        assertEquals("bad_time", e.code);
        assertThrows(ApiException.class, () -> Http.checkTime(new JSONObject().put("server_time", end + 1), end));
        assertThrows(BadMessage.class, () -> Http.checkTime(new JSONObject().put("server_time", "1"), end));
    }

    /** Each byte comes within the read timeout, but the answer never ends. */
    @Test(timeout = 20_000)
    public void aRequestHasAnOverallLimit() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
            Thread drip = new Thread(() -> {
                try (Socket s = server.accept(); OutputStream out = s.getOutputStream()) {
                    out.write("HTTP/1.1 200 OK\r\nContent-Length: 100000\r\n\r\n{".getBytes("US-ASCII"));
                    while (true) {
                        out.write(' ');
                        out.flush();
                        Thread.sleep(50);
                    }
                } catch (IOException | InterruptedException e) {
                    // The phone hung up
                }
            });
            drip.setDaemon(true);
            drip.start();
            long start = System.nanoTime();
            Http http = new Http("http://127.0.0.1:" + server.getLocalPort(), 1000);
            assertThrows(IOException.class, () -> http.postJson("/mdm/v1/checkin", null, new JSONObject()));
            assertTrue((System.nanoTime() - start) / 1_000_000 < 5000);
        }
    }
}
