/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

import com.simfone.mdm.util.B64;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.X509EncodedKeySpec;

/** What gets signed, and checking it. ECDSA P-256 with SHA-256, DER, base64. */
public final class Signatures {
    static final String ALGORITHM = "SHA256withECDSA";
    static final String COMMAND_LABEL = "simfone-mdm-command-1\n";

    private Signatures() {
    }

    static String joinText(String code, String publicKey, String sealedSecret) {
        return "simfone-mdm-join-1\n" + code + "\n" + publicKey + "\n" + sealedSecret;
    }

    static String sessionText(String deviceId, String challenge) {
        return "simfone-mdm-session-1\n" + deviceId + "\n" + challenge;
    }

    /** A P-256 public key (SubjectPublicKeyInfo, base64). */
    static PublicKey publicKey(String spki) throws GeneralSecurityException {
        byte[] der;
        try {
            der = B64.decode(spki);
        } catch (IllegalArgumentException e) {
            throw new GeneralSecurityException("key is not base64");
        }
        PublicKey key = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(der));
        if (!(key instanceof ECPublicKey) || ((ECPublicKey) key).getParams().getOrder().bitLength() != 256) {
            throw new GeneralSecurityException("not a P-256 key");
        }
        return key;
    }

    static boolean verify(String spki, byte[] signature, byte[]... parts) {
        try {
            Signature s = Signature.getInstance(ALGORITHM);
            s.initVerify(publicKey(spki));
            for (byte[] part : parts) s.update(part);
            return s.verify(signature);
        } catch (GeneralSecurityException | RuntimeException e) {
            return false;
        }
    }
}
