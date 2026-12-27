/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

import com.simfone.mdm.Mdm;
import com.simfone.mdm.R;
import com.simfone.mdm.policy.PolicyEnforcer;
import com.simfone.mdm.policy.ReleaseManager;
import com.simfone.mdm.security.PhoneKeys;
import com.simfone.mdm.security.ReleaseSecret;
import com.simfone.mdm.service.WorkService;
import com.simfone.mdm.util.Hex;
import com.simfone.mdm.util.MdmLog;

import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.regex.Pattern;

/** Joins the phone to Odoo with a one-time code from the App Toolbox (docs/mdm-api.md, "Joining"). */
public final class Joiner {
    /** The App Toolbox waits 60 seconds for the outcome. */
    private static final long GIVE_UP_MS = 45_000;
    /** Before the second try; doubled each time: 5 tries at most. */
    private static final long FIRST_WAIT_MS = 2_000;
    private static final Pattern NUMBER = Pattern.compile("[A-Za-z0-9 ._/-]{1,60}");

    private static volatile boolean joining;

    private Joiner() {
    }

    /** "joining", "joined &lt;number&gt;", "failed &lt;code&gt;" or "not_joined": what the App Toolbox reads. */
    public static String status(Mdm mdm) {
        if (joining) return "joining";
        String error = mdm.state.joinError();
        if (error != null) return "failed " + error;
        return mdm.state.isJoined() ? "joined " + mdm.state.number() : "not_joined";
    }

    /** Starts joining and returns the status at once. */
    public static synchronized String start(Mdm mdm, String code, String server) {
        if (joining) return "joining";
        if (!mdm.isOwner()) return fail(mdm, "not_owner");
        if (code == null || !Formats.JOIN_CODE.matcher(code).matches()) return fail(mdm, "bad_code");
        joining = true;
        ReleaseManager.startAfresh(mdm);
        mdm.state.setJoinError("interrupted");  // stays if the app is stopped meanwhile
        boolean started = WorkService.run(mdm.context, R.string.joining, false, () -> {
            boolean joined = false;
            try {
                String error = join(mdm, code, server);
                joined = error == null;
                MdmLog.write(joined ? "joined" : "join failed: " + error);
                mdm.state.setJoinError(error);
            } finally {
                joining = false;
            }
            if (joined) {
                PolicyEnforcer.applyCached(mdm);  // the fixed rules, even if the first check-in fails
                CheckIn.run(mdm);
            }
        });
        if (started) return "joining";
        joining = false;
        return fail(mdm, "not_started");
    }

    private static String fail(Mdm mdm, String code) {
        mdm.state.setJoinError(code);
        return "failed " + code;
    }

    /** @return null when joined, otherwise a short code */
    private static String join(Mdm mdm, String code, String server) {
        PhoneState state = mdm.state;
        String slot = state.joiningSlot();
        JSONObject body;
        try {
            // If an earlier answer got lost, the server only repeats it for the same code and key
            String codeHash = Hex.sha256(code.getBytes(StandardCharsets.US_ASCII));
            String sealed = state.pendingSealed(codeHash, server);
            if (sealed == null) {
                PhoneKeys.create(slot);
                sealed = ReleaseSecret.create(slot);
                if (!state.setPending(codeHash, server, sealed)) return "storage";
            }
            String publicKey = PhoneKeys.publicKey(slot);
            PolicyEnforcer.grantOwnPermissions(mdm);  // to read the IMEI and serial number
            body = Http.json("code", code, "public_key", publicKey,
                    "signature", PhoneKeys.sign(slot, Signatures.joinText(code, publicKey, sealed)),
                    "sealed_secret", sealed, "device", DeviceStatus.forJoin(mdm));
        } catch (GeneralSecurityException | RuntimeException e) {
            MdmLog.write("join keys", e);
            state.setPending(null, server, null);
            return "phone_key";
        }
        long giveUp = android.os.SystemClock.elapsedRealtime() + GIVE_UP_MS;
        for (long wait = FIRST_WAIT_MS; ; wait *= 2) {
            String error;
            try {
                return accept(mdm, slot, server, mdm.api.join(server, body));
            } catch (ApiException e) {
                if (e.status < 500) {
                    state.setPending(null, server, null);
                    return e.code;
                }
                error = e.code;
            } catch (IOException e) {
                MdmLog.write("join", e);
                error = "network";
            }
            if (android.os.SystemClock.elapsedRealtime() + wait > giveUp) return error;
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return "interrupted";
            }
        }
    }

    private static String accept(Mdm mdm, String slot, String server, JSONObject answer) {
        try {
            String id = StrictJson.text(answer, "device_id", Formats.DEVICE_ID);
            String number = StrictJson.text(answer, "number", NUMBER);
            long time = StrictJson.whole(answer, "server_time", 1, 1L << 40);
            String old = mdm.state.isJoined() ? mdm.state.slot() : null;
            if (!mdm.state.joined(id, number, slot, server)) return "storage";
            mdm.clock.heard(time);
            mdm.api.forgetToken();
            if (old != null && !old.equals(slot)) PhoneKeys.delete(old);
        } catch (BadMessage e) {
            return "bad_answer";
        } catch (GeneralSecurityException e) {
            MdmLog.write("old key not deleted", e);
        }
        return null;
    }
}
