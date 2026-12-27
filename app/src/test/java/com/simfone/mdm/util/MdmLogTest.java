/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class MdmLogTest {
    @Test
    public void hidesPrivateValues() {
        assertEquals("at # #", MdmLog.redact("at 41.40338 -2.17403"));
        assertEquals("call #", MdmLog.redact("call +1 (555) 123-4567"));
        assertEquals("imei #", MdmLog.redact("imei 356938035643809"));
        assertFalse(MdmLog.redact("t dGVzdC1qb2luLWNvZGUtdGVzdC1qb2luLWNvZGU=").contains("dGVz"));
    }

    @Test
    public void keepsWhatHelps() {
        assertEquals("installed com.busycall.app", MdmLog.redact("installed com.busycall.app"));
        assertEquals("a b", MdmLog.redact("a\nb"));
        assertTrue(MdmLog.redact(new String(new char[900]).replace("\0", "x ")).length() <= 400);
    }
}
