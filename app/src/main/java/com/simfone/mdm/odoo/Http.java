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
import java.util.Map;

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

    private final String server;

    Http(String server) {
        if (!Formats.isServer(server, BuildConfig.DEBUG)) throw new IllegalArgumentException("server address");
        this.server = server;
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
        try {
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            c.setFixedLengthStreamingMode(raw.length);
            try (OutputStream out = c.getOutputStream()) {
                out.write(raw);
            }
            return answer(c);
        } finally {
            c.disconnect();
        }
    }

    JSONObject postFile(String path, String token, Map<String, String> headers, File file)
            throws IOException, ApiException {
        long size = file.length();
        if (size > MAX_UPLOAD) throw new IOException("file too large");
        HttpURLConnection c = open(path, token, READ_FILE_MS);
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
            return answer(c);
        } finally {
            c.disconnect();
        }
    }

    /** Streams a download into {@code target}. It must have exactly this size and hash. */
    void download(String path, String token, long size, String sha256, File target) throws IOException, ApiException {
        HttpURLConnection c = open(path, token, READ_FILE_MS);
        boolean good = false;
        try {
            if (c.getResponseCode() != 200) throw error(c);
            if (c.getContentLengthLong() != size) throw new ApiException(0, "wrong_size", 0);
            MessageDigest hash = Hex.sha256();
            long total = 0;
            try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(target)) {
                byte[] buffer = new byte[32 * 1024];
                for (int n; (n = in.read(buffer)) > 0; ) {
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
            c.disconnect();
            if (!good) //noinspection ResultOfMethodCallIgnored
                target.delete();
        }
    }

    private static JSONObject answer(HttpURLConnection c) throws IOException, ApiException {
        if (c.getResponseCode() != 200) throw error(c);
        try (InputStream in = c.getInputStream()) {
            return StrictJson.parse(read(in, MAX_JSON), MAX_JSON);
        } catch (BadMessage e) {
            throw new ApiException(200, "bad_answer", 0);
        }
    }

    private static ApiException error(HttpURLConnection c) throws IOException {
        int status = c.getResponseCode();
        String code = status >= 500 ? "server_error" : status == 429 ? "too_many_tries" : "http_" + status;
        try (InputStream in = c.getErrorStream()) {
            if (in != null) code = StrictJson.text(StrictJson.parse(read(in, MAX_ERROR), MAX_ERROR), "error", Formats.CODE);
        } catch (BadMessage | IOException e) {
            // Not our server's error format (a proxy, or no /mdm there): the HTTP status has to do
        }
        return new ApiException(status, code, Math.max(0, Math.min(86400, c.getHeaderFieldInt("Retry-After", 0))));
    }

    private static byte[] read(InputStream in, int max) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int n; (n = in.read(buffer)) > 0; ) {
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
