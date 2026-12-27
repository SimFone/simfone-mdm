/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

import java.util.regex.Pattern;

/** Shapes of the values in docs/mdm-api.md, defined once. Odoo's are in simfone_mdm/models/phone/wire.py. */
public final class Formats {
    public static final Pattern HEX64 = Pattern.compile("[0-9a-f]{64}");
    public static final Pattern DEVICE_ID = Pattern.compile("[0-9a-f]{32}");
    public static final Pattern PACKAGE = Pattern.compile("(?=.{3,255}$)[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+");
    public static final Pattern PATH = Pattern.compile("/(?!/)(?!.*\\.\\.)[A-Za-z0-9/_.-]{1,200}");
    public static final Pattern SERVER = Pattern.compile("https://[a-z0-9]([a-z0-9.-]{0,250}[a-z0-9])?(:[0-9]{1,5})?");
    public static final Pattern TEST_SERVER = Pattern.compile("http://127\\.0\\.0\\.1(:[0-9]{1,5})?");
    public static final Pattern FILE_NAME = Pattern.compile("(?!\\.)[A-Za-z0-9 ._()-]{1,100}");
    public static final Pattern COMMAND_ID = Pattern.compile("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
    public static final Pattern JOIN_CODE = Pattern.compile("[A-Za-z0-9_-]{20,100}");
    public static final Pattern RESTRICTION = Pattern.compile("(no|disallow|ensure)_[a-z0-9_]{2,60}");
    public static final Pattern CODE = Pattern.compile("[a-z0-9_]{1,40}");
    public static final Pattern CLOCK = Pattern.compile("([01][0-9]|2[0-3]):[0-5][0-9]");

    private Formats() {
    }

    /** @param test true in debug builds only: plain HTTP to this phone itself (adb reverse) */
    public static boolean isServer(String url, boolean test) {
        return url != null && (SERVER.matcher(url).matches() || (test && TEST_SERVER.matcher(url).matches()));
    }
}
