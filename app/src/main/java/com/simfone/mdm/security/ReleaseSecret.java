/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.security;

import com.simfone.mdm.BuildConfig;
import com.simfone.mdm.odoo.Seal;

import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

/** The release secret K: made here, kept in the Keystore, sent out sealed for the owner's offline key. */
public final class ReleaseSecret {
    private ReleaseSecret() {
    }

    /** @return the sealed secret for the join request */
    public static String create(String slot) throws GeneralSecurityException {
        byte[] secret = new byte[32];
        new SecureRandom().nextBytes(secret);
        try {
            PhoneKeys.importSecret(slot, secret);
            return Seal.seal(secret, BuildConfig.SEAL_PUBLIC_KEY);
        } finally {
            Arrays.fill(secret, (byte) 0);
        }
    }
}
