/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

import com.simfone.mdm.util.B64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;

/**
 * A command signed with the owner's offline key (docs/mdm-api.md, "Signed commands").
 * Odoo only carries it: everything is checked here, in the order the contract gives.
 */
public final class SignedCommand {
    static final int MAX_SIZE = 16 * 1024;
    private static final long DAY = 86400;
    /** The key tool starts the validity an hour early, on top of the days asked for; the contract allows for it. */
    private static final long SLACK = 3600;
    private static final long MAX_TIME = 1L << 40;

    public static final String RELEASE = "release";
    public static final String SERVER = "server";
    public static final String UPDATE = "update_mdm";

    /** Why a command was refused: a short code for Odoo. */
    public static final class Refused extends Exception {
        public final String code;

        Refused(String code) {
            super(code);
            this.code = code;
        }
    }

    public String action;
    public String nonce;
    public long expires;
    /** For {@link #SERVER} the new address, for {@link #UPDATE} a path on the current one. */
    public String url;
    public String packageName;
    public String sha256;
    public long versionCode;
    public long size;

    private SignedCommand() {
    }

    /**
     * @param now trusted server time in seconds, 0 when the phone never heard one
     */
    public static SignedCommand check(JSONObject envelope, String publicKey, String deviceId, long now, Nonces nonces)
            throws Refused {
        byte[] payload;
        byte[] signature;
        try {
            String text = StrictJson.text(envelope, "payload", MAX_SIZE);
            String sig = StrictJson.text(envelope, "sig", 200);
            if (text.length() + sig.length() > MAX_SIZE) throw new Refused("too_large");
            payload = B64.decode(text);
            signature = B64.decode(sig);
        } catch (BadMessage | IllegalArgumentException e) {
            throw new Refused("bad_envelope");
        }
        if (!Signatures.verify(publicKey, signature,
                Signatures.COMMAND_LABEL.getBytes(StandardCharsets.US_ASCII), payload)) {
            throw new Refused("bad_signature");
        }
        SignedCommand c = new SignedCommand();
        try {
            JSONObject p = StrictJson.parse(payload, MAX_SIZE);
            if (StrictJson.whole(p, "v", 0, 1000) != 2) throw new Refused("bad_version");
            c.action = StrictJson.text(p, "action", Formats.CODE);
            boolean update = UPDATE.equals(c.action);
            if (!update && !RELEASE.equals(c.action) && !SERVER.equals(c.action)) throw new Refused("bad_action");
            if (!targets(p.opt("targets"), deviceId, update)) throw new Refused("other_phone");
            long from = StrictJson.whole(p, "not_before", 0, MAX_TIME);
            c.expires = StrictJson.whole(p, "expires", 0, MAX_TIME);
            if (c.expires <= from || c.expires - from > (update ? 365 : 30) * DAY + SLACK) {
                throw new Refused("bad_dates");
            }
            if (now <= 0) throw new Refused("no_time");
            if (now < from) throw new Refused("not_yet_valid");
            if (now >= c.expires) throw new Refused("expired");
            c.nonce = StrictJson.text(p, "nonce", 200);
            if (c.nonce.length() < 16) throw new Refused("bad_nonce");
            if (nonces.used(c.nonce)) throw new Refused("already_used");
            if (SERVER.equals(c.action)) c.url = StrictJson.text(p, "url", Formats.SERVER);
            if (update) {
                c.url = StrictJson.text(p, "url", Formats.PATH);
                c.packageName = StrictJson.text(p, "package", Formats.PACKAGE);
                c.sha256 = StrictJson.text(p, "sha256", Formats.HEX64);
                c.versionCode = StrictJson.whole(p, "version_code", 1, Integer.MAX_VALUE);
                c.size = StrictJson.whole(p, "size", 1, Rules.MAX_APK);
            }
        } catch (BadMessage e) {
            throw new Refused("bad_payload");
        }
        return c;
    }

    private static boolean targets(Object targets, String deviceId, boolean everyoneAllowed) {
        if (targets instanceof String) return everyoneAllowed && "*".equals(targets);
        if (!(targets instanceof JSONArray) || deviceId == null) return false;
        JSONArray list = (JSONArray) targets;
        for (int i = 0; i < list.length(); i++) {
            if (deviceId.equals(list.opt(i))) return true;
        }
        return false;
    }
}
