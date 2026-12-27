/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.util;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import org.junit.Test;

import java.util.Base64;
import java.util.Random;

public class B64Test {
    @Test
    public void matchesJava() {
        Random random = new Random(1);
        for (int size = 0; size < 70; size++) {
            byte[] data = new byte[size];
            random.nextBytes(data);
            String text = Base64.getEncoder().encodeToString(data);
            assertEquals(text, B64.encode(data));
            assertArrayEquals(data, B64.decode(text));
        }
    }

    @Test
    public void refusesOtherSpellings() {
        for (String bad : new String[]{"A", "AB", "ABC", "AB=C", "A===", "====", "=", "QQ==\n", "QR==", "QUJ=",
                "Q-==", "Q_==", "QQ==QQ==", " QQ=", "é==="}) {
            assertThrows(bad, IllegalArgumentException.class, () -> B64.decode(bad));
        }
    }
}
