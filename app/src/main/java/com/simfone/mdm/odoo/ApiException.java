/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

/** An error answer from the server (docs/mdm-api.md, "Basics"). */
public final class ApiException extends Exception {
    public final int status;
    public final String code;
    /** Seconds, 0 when not given. */
    public final int retryAfter;

    public ApiException(int status, String code, int retryAfter) {
        super(status + " " + code);
        this.status = status;
        this.code = code;
        this.retryAfter = retryAfter;
    }
}
