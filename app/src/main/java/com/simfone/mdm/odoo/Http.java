/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

import com.simfone.mdm.BuildConfig;
import com.simfone.mdm.util.Hex;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.HttpsURLConnection;

/**
 * Requests to one server. Which certificates are trusted is set in network_security_config.xml. Redirects are
 * never followed, and nothing is read beyond a limit known before.
 */
final class Http {
    static final int MAX_JSON = 256 * 1024;
    static final int MAX_UPLOAD = 10 * 1024 * 1024;
    private static final int MAX_ERROR = 4096;
    private static final int CONNECT_MS = 10_000;
    private static final int READ_MS = 15_000;
    private static final int READ_FILE_MS = 30_000;
    /** For a whole request, however slowly the other side sends. */
    private static final long JSON_LIMIT_MS = 60_000;
    /** Files get this much more for their size: at least 16 KB in a second. */
    private static final long BYTES_PER_MS = 16;

    private static final ScheduledThreadPoolExecutor limits = limits();

    private final String server;
    private final long jsonLimitMs;

    Http(String server) {
        this(server, JSON_LIMIT_MS);
    }

    Http(String server, long jsonLimitMs) {
        if (!Formats.isServer(server, BuildConfig.DEBUG)) throw new IllegalArgumentException("server address");
        this.server = server;
        this.jsonLimitMs = jsonLimitMs;
    }

    private static ScheduledThreadPoolExecutor limits() {
        ScheduledThreadPoolExecutor e = new ScheduledThreadPoolExecutor(1, work -> {
            Thread t = new Thread(work, "request limit");
            t.setDaemon(true);
            return t;
        });
        e.setRemoveOnCancelPolicy(true);
        return e;
    }

    /** Hangs up when the time is over, which also ends a wait in Android's code, and is checked while reading. */
    private static final class Deadline {
        final long end;
        final Future<?> off;

        Deadline(HttpURLConnection c, long ms) {
            end = System.nanoTime() + ms * 1_000_000;
            off = limits.schedule(c::disconnect, ms, TimeUnit.MILLISECONDS);
        }

        void check() throws IOException {
            if (System.nanoTime() - end > 0) throw new IOException("took too long");
        }
    }

    private HttpURLConnection open(String path, String token, int readMs) throws IOException {
        if (!Formats.PATH.matcher(path).matches()) throw new IOException("path");
        HttpURLConnection c = (HttpURLConnection) new URL(server + path).openConnection();
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(CONNECT_MS);
        c.setReadTimeout(readMs);
        c.setUseCaches(false);
        c.setRequestProperty("Accept-Encoding", "identity");
        c.setRequestProperty("User-Agent", "SimFoneMDM/" + BuildConfig.VERSION_NAME);
        if (token != null) c.setRequestProperty("Authorization", "Bearer " + token);
        return c;
    }

    JSONObject postJson(String path, String token, JSONObject body) throws IOException, ApiException {
        byte[] raw = body.toString().getBytes(StandardCharsets.UTF_8);
        if (raw.length > MAX_JSON) throw new IOException("request too large");
        HttpURLConnection c = open(path, token, READ_MS);
        Deadline deadline = new Deadline(c, jsonLimitMs);
        try {
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            c.setFixedLengthStreamingMode(raw.length);
            try (OutputStream out = c.getOutputStream()) {
                out.write(raw);
            }
            return answer(c, deadline);
        } finally {
            deadline.off.cancel(false);
            c.disconnect();
        }
    }

    JSONObject postFile(String path, String token, Map<String, String> headers, File file)
            throws IOException, ApiException {
        long size = file.length();
        if (size > MAX_UPLOAD) throw new IOException("file too large");
        HttpURLConnection c = open(path, token, READ_FILE_MS);
        Deadline deadline = new Deadline(c, jsonLimitMs + size / BYTES_PER_MS);
        try {
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/octet-stream");
            for (Map.Entry<String, String> h : headers.entrySet()) c.setRequestProperty(h.getKey(), h.getValue());
            c.setFixedLengthStreamingMode(size);
            try (InputStream in = new FileInputStream(file); OutputStream out = c.getOutputStream()) {
                byte[] buffer = new byte[16 * 1024];
                for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
            }
            return answer(c, deadline);
        } finally {
            deadline.off.cancel(false);
            c.disconnect();
        }
    }

    /** Streams a download into {@code target}. It must have exactly this size and hash. */
    void download(String path, String token, long size, String sha256, File target) throws IOException, ApiException {
        HttpURLConnection c = open(path, token, READ_FILE_MS);
        Deadline deadline = new Deadline(c, jsonLimitMs + size / BYTES_PER_MS);
        boolean good = false;
        try {
            if (c.getResponseCode() != 200) throw error(c, deadline);
            if (c.getContentLengthLong() != size) throw new ApiException(0, "wrong_size", 0);
            MessageDigest hash = Hex.sha256();
            long total = 0;
            try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(target)) {
                byte[] buffer = new byte[32 * 1024];
                for (int n; (n = in.read(buffer)) > 0; ) {
                    deadline.check();
                    total += n;
                    if (total > size) throw new ApiException(0, "wrong_size", 0);
                    hash.update(buffer, 0, n);
                    out.write(buffer, 0, n);
                }
                out.getFD().sync();
            }
            if (total != size) throw new IOException("download cut short");
            if (!Hex.encode(hash.digest()).equals(sha256)) throw new ApiException(0, "wrong_hash", 0);
            good = true;
        } finally {
            deadline.off.cancel(false);
            c.disconnect();
            if (!good) //noinspection ResultOfMethodCallIgnored
                target.delete();
        }
    }

    private static JSONObject answer(HttpURLConnection c, Deadline deadline) throws IOException, ApiException {
        if (c.getResponseCode() != 200) throw error(c, deadline);
        try (InputStream in = c.getInputStream()) {
            JSONObject answer = StrictJson.parse(read(in, MAX_JSON, deadline), MAX_JSON);
            checkTime(answer, certificateEnd(c));
            return answer;
        } catch (BadMessage e) {
            throw new ApiException(200, "bad_answer", 0);
        }
    }

    /**
     * A server time that is far ahead would be kept for good, and then no signed command would ever be valid again.
     * The server can't prove its time, but its certificate was valid just now, so the time can't be past its end.
     *
     * @param end when the server's certificate ends, in seconds
     */
    static void checkTime(JSONObject answer, long end) throws ApiException, BadMessage {
        if (answer.isNull("server_time")) return;
        if (StrictJson.whole(answer, "server_time", 1, 1L << 40) > end) throw new ApiException(200, "bad_time", 0);
    }

    private static long certificateEnd(HttpURLConnection c) throws IOException {
        if (c instanceof HttpsURLConnection) {
            Certificate[] chain = ((HttpsURLConnection) c).getServerCertificates();
            if (chain.length > 0 && chain[0] instanceof X509Certificate) {
                return ((X509Certificate) chain[0]).getNotAfter().getTime() / 1000;
            }
        } else if (BuildConfig.DEBUG) {
            return Long.MAX_VALUE;  // tools/fake_server.py on 127.0.0.1
        }
        throw new IOException("no certificate");
    }

    private static ApiException error(HttpURLConnection c, Deadline deadline) throws IOException {
        int status = c.getResponseCode();
        String code = status >= 500 ? "server_error" : status == 429 ? "too_many_tries" : "http_" + status;
        try (InputStream in = c.getErrorStream()) {
            if (in != null) code = StrictJson.text(StrictJson.parse(read(in, MAX_ERROR, deadline), MAX_ERROR), "error", Formats.CODE);
        } catch (BadMessage | IOException e) {
            // Not our server's error format (a proxy, or no /mdm there): the HTTP status has to do
        }
        return new ApiException(status, code, Math.max(0, Math.min(86400, c.getHeaderFieldInt("Retry-After", 0))));
    }

    private static byte[] read(InputStream in, int max, Deadline deadline) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int n; (n = in.read(buffer)) > 0; ) {
            deadline.check();
            if (out.size() + n > max) throw new IOException("answer too large");
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }

    /** For building requests: the names and values here are always valid. */
    static JSONObject json(Object... pairs) {
        JSONObject o = new JSONObject();
        try {
            for (int i = 0; i < pairs.length; i += 2) o.put((String) pairs[i], pairs[i + 1]);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
        return o;
    }
}
