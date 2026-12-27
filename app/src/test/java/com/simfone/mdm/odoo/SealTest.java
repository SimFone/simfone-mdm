/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.simfone.mdm.Vectors;
import com.simfone.mdm.util.B64;
import com.simfone.mdm.util.Hex;

import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public class SealTest {
    private JSONObject vectors;
    private String publicKey;

    @Before
    public void setUp() throws Exception {
        vectors = Vectors.load();
        publicKey = vectors.getJSONObject("public_keys").getString("seal");
    }

    /** The same steps as tools/mdm-keys. */
    private byte[] open(String sealed) throws Exception {
        PrivateKey key = KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(
                B64.decode(vectors.getJSONObject("private_keys_pkcs8").getString("seal"))));
        JSONObject box = new JSONObject(new String(B64.decode(sealed), StandardCharsets.US_ASCII));
        assertEquals(1, box.getInt("v"));
        byte[] aes = Seal.key(key, Signatures.publicKey(box.getString("epk")), B64.decode(box.getString("epk")));
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(aes, "AES"), new GCMParameterSpec(128, B64.decode(box.getString("iv"))));
        c.updateAAD("simfone-mdm-seal-1".getBytes(StandardCharsets.US_ASCII));
        return c.doFinal(B64.decode(box.getString("ct")));
    }

    @Test
    public void opensTheSharedVector() throws Exception {
        JSONObject v = vectors.getJSONObject("seal");
        assertEquals(v.getString("secret_hex"), Hex.encode(open(v.getString("sealed_secret"))));
    }

    @Test
    public void sealsForTheOwnerOnly() throws Exception {
        byte[] secret = new byte[32];
        secret[0] = 7;
        String sealed = Seal.seal(secret, publicKey);
        assertArrayEquals(secret, open(sealed));
        assertNotEquals(sealed, Seal.seal(secret, publicKey));
        assertThrows(GeneralSecurityException.class, () -> Seal.seal(secret, ""));
    }

    @Test
    public void joinAndSessionTexts() throws Exception {
        String phone = vectors.getJSONObject("public_keys").getString("phone");
        JSONObject join = vectors.getJSONObject("join");
        String text = Signatures.joinText(join.getString("code"), phone, join.getString("sealed_secret"));
        assertEquals(join.getString("signed_text"), text);
        assertTrue(Signatures.verify(phone, B64.decode(join.getString("signature")), text.getBytes(StandardCharsets.UTF_8)));
        JSONObject session = vectors.getJSONObject("session");
        text = Signatures.sessionText(vectors.getString("device_id"), session.getString("challenge"));
        assertEquals(session.getString("signed_text"), text);
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        assertTrue(Signatures.verify(phone, B64.decode(session.getString("signature")), bytes));
        assertTrue(!Signatures.verify(phone, B64.decode(vectors.getString("bad_session_signature")), bytes));
    }
}
