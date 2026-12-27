/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

/** A message that doesn't follow docs/mdm-api.md. The text names the field, never its value. */
public final class BadMessage extends Exception {
    public BadMessage(String what) {
        super(what);
    }
}
