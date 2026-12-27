/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm;

import org.json.JSONObject;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** docs/mdm-api-vectors.json, which Odoo and the key tool are tested with too. */
public final class Vectors {
    private Vectors() {
    }

    public static JSONObject load() throws Exception {
        return load("/mdm-api-vectors.json");
    }

    public static JSONObject load(String name) throws Exception {
        try (InputStream in = Vectors.class.getResourceAsStream(name)) {
            return new JSONObject(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }
}
