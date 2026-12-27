/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.security;

import android.content.Context;
import android.util.AtomicFile;

import com.simfone.mdm.util.MdmLog;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;

/** One private file, AES-256-GCM with a Keystore key, written atomically. Holds the rules: they contain numbers. */
public final class SecureFile {
    private static final int IV = 12;
    private final AtomicFile file;
    private final byte[] name;

    public SecureFile(Context context, String name) {
        file = new AtomicFile(new File(context.getFilesDir(), name));
        this.name = name.getBytes(StandardCharsets.UTF_8);
    }

    public boolean write(byte[] data) {
        FileOutputStream out = null;
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, PhoneKeys.storageKey());
            c.updateAAD(name);
            byte[] sealed = c.doFinal(data);
            byte[] iv = c.getIV();
            if (iv.length != IV) throw new GeneralSecurityException("iv");
            out = file.startWrite();
            out.write(iv);
            out.write(sealed);
            file.finishWrite(out);
            return true;
        } catch (GeneralSecurityException | IOException | RuntimeException e) {
            if (out != null) file.failWrite(out);
            MdmLog.write("store rules", e);
            return false;
        }
    }

    /** @return null when missing or damaged */
    public byte[] read() {
        if (!file.getBaseFile().exists() && !new File(file.getBaseFile().getPath() + ".bak").exists()) return null;
        try {
            byte[] all = file.readFully();
            if (all.length <= IV) return null;
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, PhoneKeys.storageKey(), new GCMParameterSpec(128, all, 0, IV));
            c.updateAAD(name);
            return c.doFinal(all, IV, all.length - IV);
        } catch (GeneralSecurityException | IOException | RuntimeException e) {
            MdmLog.write("read rules", e);
            return null;
        }
    }

    public void delete() {
        file.delete();
    }
}
