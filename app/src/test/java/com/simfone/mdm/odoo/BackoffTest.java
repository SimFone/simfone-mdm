/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class BackoffTest {
    @Test
    public void waitsLongerEachTime() {
        int[] minutes = {1, 2, 4, 8, 16, 32, 60, 60, 60};
        for (int i = 0; i < minutes.length; i++) assertEquals(minutes[i] * 60, Backoff.afterFailure(i + 1));
        assertEquals(60, Backoff.afterFailure(0));
        assertEquals(3600, Backoff.afterFailure(Integer.MAX_VALUE));
    }

    @Test
    public void keepsTheIntervalInBounds() {
        assertEquals(300, Backoff.interval(0));
        assertEquals(900, Backoff.interval(900));
        assertEquals(86400, Backoff.interval(Long.MAX_VALUE));
    }

    @Test
    public void spreadsByFivePercent() {
        assertEquals(950, Backoff.spread(1000, 0));
        assertEquals(1000, Backoff.spread(1000, 0.5));
        assertEquals(1050, Backoff.spread(1000, 1));
    }
}
