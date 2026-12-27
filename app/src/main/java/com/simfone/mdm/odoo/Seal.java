/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

import com.simfone.mdm.util.B64;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Seals the release secret so that only the owner's offline seal key opens it
 * (docs/mdm-api.md, "Sealed release secret"): ECDH P-256, HKDF-SHA256, AES-256-GCM, all from Android.
 */
public final class Seal {
    private static final byte[] LABEL = "simfone-mdm-seal-1".getBytes(StandardCharsets.US_ASCII);

    private Seal() {
    }

    public static String seal(byte[] secret, String sealPublicKey) throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        return seal(secret, sealPublicKey, generator.generateKeyPair(), iv);
    }

    static String seal(byte[] secret, String sealPublicKey, KeyPair ephemeral, byte[] iv)
            throws GeneralSecurityException {
        byte[] epk = ephemeral.getPublic().getEncoded();
        byte[] key = key(ephemeral.getPrivate(), Signatures.publicKey(sealPublicKey), epk);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
            cipher.updateAAD(LABEL);
            byte[] ct = cipher.doFinal(secret);
            // Base64 needs no JSON escaping
            String box = "{\"v\":1,\"epk\":\"" + B64.encode(epk) + "\",\"iv\":\"" + B64.encode(iv)
                    + "\",\"ct\":\"" + B64.encode(ct) + "\"}";
            return B64.encode(box.getBytes(StandardCharsets.US_ASCII));
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    static byte[] key(PrivateKey mine, PublicKey theirs, byte[] epk) throws GeneralSecurityException {
        KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
        agreement.init(mine);
        agreement.doPhase(theirs, true);
        byte[] shared = agreement.generateSecret();
        byte[] prk = hmac(epk, shared);
        byte[] info = Arrays.copyOf(LABEL, LABEL.length + 1);
        info[LABEL.length] = 1;
        try {
            return hmac(prk, info);
        } finally {
            Arrays.fill(shared, (byte) 0);
            Arrays.fill(prk, (byte) 0);
        }
    }

    private static byte[] hmac(byte[] key, byte[] data) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }
}
