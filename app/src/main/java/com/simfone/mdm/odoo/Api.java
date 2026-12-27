/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

import android.os.SystemClock;

import com.simfone.mdm.security.PhoneKeys;
import com.simfone.mdm.security.RunningClock;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.HashMap;
import java.util.Map;

/** The server's endpoints (docs/mdm-api.md). The token lives in this object only. */
public final class Api {
    private final PhoneState state;
    private final RunningClock clock;
    private String token;
    private String tokenServer;
    private long tokenUntil;

    public Api(PhoneState state, RunningClock clock) {
        this.state = state;
        this.clock = clock;
    }

    private interface Call<T> {
        T run(Http http, String token) throws IOException, ApiException;
    }

    JSONObject join(String server, JSONObject body) throws IOException, ApiException {
        return new Http(server).postJson("/mdm/v1/join", null, body);
    }

    JSONObject checkIn(JSONObject body) throws IOException, ApiException {
        return signedIn((http, t) -> http.postJson("/mdm/v1/checkin", t, body));
    }

    void result(JSONObject body) throws IOException, ApiException {
        signedIn((http, t) -> http.postJson("/mdm/v1/result", t, body));
    }

    void upload(String commandId, String sha256, File file) throws IOException, ApiException {
        Map<String, String> headers = new HashMap<>();
        headers.put("X-Command-Id", commandId);
        headers.put("X-Content-Sha256", sha256);
        signedIn((http, t) -> http.postFile("/mdm/v1/upload", t, headers, file));
    }

    void download(String path, long size, String sha256, File target) throws IOException, ApiException {
        signedIn((http, t) -> {
            http.download(path, t, size, sha256, target);
            return null;
        });
    }

    synchronized void forgetToken() {
        token = null;
    }

    /** Runs a request with a token. When the server no longer takes the token: signs in again, once. */
    private <T> T signedIn(Call<T> call) throws IOException, ApiException {
        String server = state.server();
        Http http = new Http(server);
        String used = token(http, server, null);
        try {
            return call.run(http, used);
        } catch (ApiException e) {
            if (e.status != 401) throw e;
            return call.run(http, token(http, server, used));
        }
    }

    /** @param refused a token the server didn't accept; another thread may have replaced it already */
    private synchronized String token(Http http, String server, String refused) throws IOException, ApiException {
        boolean usable = token != null && !token.equals(refused) && server.equals(tokenServer)
                && SystemClock.elapsedRealtime() < tokenUntil;
        if (usable) return token;
        token = null;
        String id = state.deviceId();
        if (id == null) throw new IOException("not joined");
        try {
            JSONObject first = http.postJson("/mdm/v1/session", null, Http.json("device_id", id));
            String challenge = StrictJson.text(first, "challenge", 200);
            String signature = PhoneKeys.sign(state.slot(), Signatures.sessionText(id, challenge));
            JSONObject second = http.postJson("/mdm/v1/session", null,
                    Http.json("device_id", id, "challenge", challenge, "signature", signature));
            String fresh = StrictJson.text(second, "token", 500);
            if (!fresh.matches("[\\x21-\\x7e]+")) throw new BadMessage("token");
            long seconds = StrictJson.whole(second, "expires_in", 1, 86400);
            clock.heard(StrictJson.whole(second, "server_time", 1, 1L << 40));
            tokenUntil = SystemClock.elapsedRealtime() + Math.max(1, seconds - 60) * 1000;
            tokenServer = server;
            token = fresh;
            return fresh;
        } catch (BadMessage e) {
            throw new ApiException(200, "bad_answer", 0);
        } catch (GeneralSecurityException e) {
            com.simfone.mdm.util.MdmLog.write("sign in", e);
            throw new ApiException(0, "phone_key", 0);
        }
    }
}
