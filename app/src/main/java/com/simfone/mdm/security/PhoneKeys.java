/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.security;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyInfo;
import android.security.keystore.KeyProperties;
import android.security.keystore.KeyProtection;

import com.simfone.mdm.util.B64;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;

import javax.crypto.KeyGenerator;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

/**
 * This phone's keys, all in the Android Keystore and not exportable: the signing-in key, the release secret K
 * and the key for stored rules. There are two slots, so that joining again only replaces the keys in use once
 * the server has accepted the new ones.
 */
public final class PhoneKeys {
    private static final String STORE = "AndroidKeyStore";
    private static final String STORAGE = "mdm_storage";

    private PhoneKeys() {
    }

    private static KeyStore keyStore() throws GeneralSecurityException {
        try {
            KeyStore ks = KeyStore.getInstance(STORE);
            ks.load(null);
            return ks;
        } catch (IOException e) {
            throw new GeneralSecurityException(e);
        }
    }

    public static String otherSlot(String slot) {
        return "a".equals(slot) ? "b" : "a";
    }

    /** Makes a new signing-in key in {@code slot}. @return the public half, SPKI in base64 */
    public static String create(String slot) throws GeneralSecurityException {
        delete(slot);
        KeyPairGenerator g = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, STORE);
        g.initialize(new KeyGenParameterSpec.Builder("mdm_phone_" + slot, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256).build());
        g.generateKeyPair();
        return publicKey(slot);
    }

    public static String publicKey(String slot) throws GeneralSecurityException {
        java.security.cert.Certificate c = keyStore().getCertificate("mdm_phone_" + slot);
        if (c == null) throw new GeneralSecurityException("no phone key");
        return B64.encode(c.getPublicKey().getEncoded());
    }

    public static String sign(String slot, String text) throws GeneralSecurityException {
        PrivateKey key = (PrivateKey) keyStore().getKey("mdm_phone_" + slot, null);
        if (key == null) throw new GeneralSecurityException("no phone key");
        Signature s = Signature.getInstance("SHA256withECDSA");
        s.initSign(key);
        s.update(text.getBytes(StandardCharsets.UTF_8));
        return B64.encode(s.sign());
    }

    public static boolean inHardware(String slot) {
        try {
            PrivateKey key = (PrivateKey) keyStore().getKey("mdm_phone_" + slot, null);
            return key != null && KeyFactory.getInstance(key.getAlgorithm(), STORE)
                    .getKeySpec(key, KeyInfo.class).isInsideSecureHardware();
        } catch (GeneralSecurityException | RuntimeException e) {
            return false;
        }
    }

    static void importSecret(String slot, byte[] secret) throws GeneralSecurityException {
        keyStore().setEntry("mdm_release_" + slot,
                new KeyStore.SecretKeyEntry(new SecretKeySpec(secret, "HmacSHA256")),
                new KeyProtection.Builder(KeyProperties.PURPOSE_SIGN).build());
    }

    public static byte[] releaseMac(String slot, String text) throws GeneralSecurityException {
        SecretKey key = (SecretKey) keyStore().getKey("mdm_release_" + slot, null);
        if (key == null) throw new GeneralSecurityException("no release secret");
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(key);
        return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
    }

    static boolean hasReleaseSecret(String slot) {
        try {
            return keyStore().containsAlias("mdm_release_" + slot);
        } catch (GeneralSecurityException e) {
            return false;
        }
    }

    static SecretKey storageKey() throws GeneralSecurityException {
        SecretKey key = (SecretKey) keyStore().getKey(STORAGE, null);
        if (key != null) return key;
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE);
        g.init(new KeyGenParameterSpec.Builder(STORAGE, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());
        return g.generateKey();
    }

    public static void delete(String slot) throws GeneralSecurityException {
        KeyStore ks = keyStore();
        for (String alias : new String[]{"mdm_phone_" + slot, "mdm_release_" + slot}) {
            if (ks.containsAlias(alias)) ks.deleteEntry(alias);
        }
    }

    public static void deleteAll() {
        try {
            delete("a");
            delete("b");
            keyStore().deleteEntry(STORAGE);
        } catch (GeneralSecurityException e) {
            com.simfone.mdm.util.MdmLog.write("delete keys", e);
        }
    }
}
