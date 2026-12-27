/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.simfone.mdm.MemoryStore;
import com.simfone.mdm.Vectors;
import com.simfone.mdm.util.B64;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;

public class SignedCommandTest {
    private static final String PHONE = "00112233445566778899aabbccddeeff";
    private JSONObject vectors;
    private long now;
    private Nonces nonces;

    @Before
    public void setUp() throws Exception {
        vectors = Vectors.load();
        now = vectors.getLong("now");
        nonces = new Nonces(new MemoryStore());
    }

    private String commandKey() throws Exception {
        return vectors.getJSONObject("public_keys").getString("command");
    }

    private SignedCommand check(JSONObject envelope) throws Exception {
        return SignedCommand.check(envelope, commandKey(), PHONE, now, nonces);
    }

    private String refusal(JSONObject envelope) throws Exception {
        return assertThrows(SignedCommand.Refused.class, () -> check(envelope)).code;
    }

    private JSONObject sign(String payload, String label) throws Exception {
        PrivateKey key = KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(
                B64.decode(vectors.getJSONObject("private_keys_pkcs8").getString("command"))));
        Signature s = Signature.getInstance("SHA256withECDSA");
        s.initSign(key);
        s.update(label.getBytes(StandardCharsets.UTF_8));
        s.update(payload.getBytes(StandardCharsets.UTF_8));
        return new JSONObject().put("payload", B64.encode(payload.getBytes(StandardCharsets.UTF_8)))
                .put("sig", B64.encode(s.sign()));
    }

    private JSONObject sign(JSONObject payload) throws Exception {
        return sign(payload.toString(), Signatures.COMMAND_LABEL);
    }

    private JSONObject release() throws Exception {
        return new JSONObject().put("v", 2).put("action", "release").put("targets", new JSONArray().put(PHONE))
                .put("not_before", now - 3600).put("expires", now + 86400).put("nonce", "0123456789abcdef");
    }

    private JSONObject update() throws Exception {
        return release().put("action", "update_mdm").put("targets", "*").put("package", "com.simfone.mdm")
                .put("version_code", 2000199).put("size", 100).put("url", "/mdm/v1/apk/9")
                .put("sha256", new String(new char[64]).replace('\0', 'a'));
    }

    @Test
    public void sharedVectors() throws Exception {
        JSONArray all = vectors.getJSONArray("envelopes");
        assertTrue(all.length() >= 13);
        for (int i = 0; i < all.length(); i++) {
            JSONObject v = all.getJSONObject(i);
            boolean ok;
            try {
                SignedCommand.check(v.getJSONObject("envelope"), commandKey(), PHONE, now, new Nonces(new MemoryStore()));
                ok = true;
            } catch (SignedCommand.Refused e) {
                ok = false;
            }
            assertEquals(v.getString("name"), v.getBoolean("ok"), ok);
        }
    }

    @Test
    public void anyChangedByteIsRefused() throws Exception {
        JSONObject good = sign(release());
        check(good);
        byte[] payload = B64.decode(good.getString("payload"));
        for (int i = 0; i < payload.length; i++) {
            byte[] changed = payload.clone();
            changed[i] ^= 1;
            assertEquals("bad_signature",
                    refusal(new JSONObject(good.toString()).put("payload", B64.encode(changed))));
        }
    }

    @Test
    public void otherLabelsAndKeysAreRefused() throws Exception {
        assertEquals("bad_signature", refusal(sign(release().toString(), "")));
        assertEquals("bad_signature", refusal(sign(release().toString(), "simfone-mdm-join-1\n")));
        String other = vectors.getJSONObject("public_keys").getString("other");
        JSONObject good = sign(release());
        for (String key : new String[]{other, "", "AAAA", "not base64"}) {
            assertEquals("bad_signature", assertThrows(SignedCommand.Refused.class,
                    () -> SignedCommand.check(good, key, PHONE, now, nonces)).code);
        }
    }

    @Test
    public void targets() throws Exception {
        assertEquals("other_phone", refusal(sign(release().put("targets", "*"))));
        assertEquals("other_phone", refusal(sign(release().put("targets", new JSONArray()))));
        assertEquals("other_phone", refusal(sign(release().put("targets", new JSONArray().put("*")))));
        assertEquals("other_phone", refusal(sign(release().put("targets", PHONE))));
        check(sign(release().put("targets", new JSONArray().put("ff").put(PHONE))));
        check(sign(update()));
        assertThrows(SignedCommand.Refused.class,
                () -> SignedCommand.check(sign(release()), commandKey(), null, now, nonces));
    }

    @Test
    public void dates() throws Exception {
        assertEquals("not_yet_valid", refusal(sign(release().put("not_before", now + 1))));
        assertEquals("expired", refusal(sign(release().put("expires", now))));
        assertEquals("bad_dates", refusal(sign(release().put("expires", now - 3600))));
        assertEquals("bad_dates", refusal(sign(release().put("expires", now + 30 * 86400 + 1))));
        check(sign(release().put("expires", now + 30 * 86400)));
        check(sign(update().put("expires", now + 365 * 86400)));
        assertEquals("bad_dates", refusal(sign(update().put("expires", now + 366 * 86400))));
        JSONObject good = sign(release());
        assertEquals("no_time", assertThrows(SignedCommand.Refused.class,
                () -> SignedCommand.check(good, commandKey(), PHONE, 0, nonces)).code);
    }

    /** Made by mdm-installer's tools/mdm-keys with the test key and the longest validity it offers. */
    @Test
    public void longestCommandsFromTheKeyTool() throws Exception {
        JSONObject made = Vectors.load("/key-tool-envelopes.json");
        assertEquals("release", check(made.getJSONObject("release 30 days")).action);
        assertEquals("update_mdm", check(made.getJSONObject("update 365 days")).action);
    }

    @Test
    public void nonceWorksOnce() throws Exception {
        JSONObject good = sign(release());
        SignedCommand c = check(good);
        assertTrue(nonces.use(c.nonce, c.expires, now));
        assertEquals("already_used", refusal(good));
        assertFalse(nonces.use(c.nonce, c.expires, now));
        assertEquals("bad_nonce", refusal(sign(release().put("nonce", "short"))));
    }

    @Test
    public void nonceIsKeptUntilTheCommandHasExpired() throws Exception {
        MemoryStore store = new MemoryStore();
        Nonces n = new Nonces(store);
        assertTrue(n.use("first-first-first", now + 100, now));
        assertTrue(n.use("second-second-second", now + 200, now + 150));
        assertTrue(new Nonces(store).used("first-first-first"));
        store.broken = true;
        assertFalse(n.use("third-third-third", now + 200, now));
    }

    @Test
    public void wrongFields() throws Exception {
        assertEquals("bad_version", refusal(sign(release().put("v", 1))));
        assertEquals("bad_payload", refusal(sign(release().put("v", "2"))));
        assertEquals("bad_action", refusal(sign(release().put("action", "wipe"))));
        assertEquals("bad_payload", refusal(sign(release().put("expires", "2000000000"))));
        assertEquals("bad_payload", refusal(sign(release().put("action", "server"))));
        assertEquals("bad_payload", refusal(sign(release().put("action", "server").put("url", "http://simfone.org"))));
        assertEquals("bad_payload", refusal(sign(update().put("url", "https://evil.org/a.apk"))));
        assertEquals("bad_payload", refusal(sign(update().put("sha256", "abc"))));
        assertEquals("bad_payload", refusal(sign(update().put("size", 0))));
        assertEquals("bad_payload", refusal(sign("[]", Signatures.COMMAND_LABEL)));
        String twice = release().toString().replace("\"v\":2", "\"v\":2,\"v\":2");
        assertEquals("bad_payload", refusal(sign(twice, Signatures.COMMAND_LABEL)));
    }

    @Test
    public void brokenEnvelopes() throws Exception {
        assertEquals("bad_envelope", refusal(new JSONObject()));
        assertEquals("bad_envelope", refusal(new JSONObject().put("payload", 1).put("sig", 2)));
        assertEquals("bad_envelope", refusal(new JSONObject().put("payload", "!!!!").put("sig", "AAAA")));
        String huge = new String(new char[20_000]).replace('\0', 'A');
        assertEquals("bad_envelope", refusal(new JSONObject().put("payload", huge).put("sig", "AAAA")));
        assertEquals("bad_signature", refusal(new JSONObject().put("payload", "AAAA").put("sig", "AAAA")));
    }
}
