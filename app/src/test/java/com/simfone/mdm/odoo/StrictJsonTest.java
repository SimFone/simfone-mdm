/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Random;

public class StrictJsonTest {
    private static JSONObject parse(String text) throws BadMessage {
        return StrictJson.parse(text.getBytes(StandardCharsets.UTF_8), 100_000);
    }

    @Test
    public void readsJson() throws Exception {
        JSONObject o = parse(" {\"a\": [1, -2.5e+3, true, null, {}], \"b\\u00e9\": \"x\\n\\\"é\"} ");
        assertEquals(5, o.getJSONArray("a").length());
        assertEquals("x\n\"é", o.getString("bé"));
    }

    @Test
    public void refusesWhatIsNotJson() {
        for (String bad : new String[]{"", " ", "null", "[]", "1", "\"a\"", "{", "}", "{]", "{\"a\"}", "{\"a\":}",
                "{\"a\":1,}", "{,}", "{a:1}", "{'a':1}", "{\"a\":'b'}", "{\"a\"=1}", "{\"a\":1;\"b\":2}", "{\"a\":01}",
                "{\"a\":.5}", "{\"a\":1.}", "{\"a\":+1}", "{\"a\":NaN}", "{\"a\":1e}", "{\"a\":tru}", "{\"a\":[1,]}",
                "{\"a\":[1 2]}", "{\"a\":\"\n\"}", "{\"a\":\"\\x\"}", "{\"a\":\"\\u12g4\"}", "{\"a\":\"b}",
                "{\"a\":1} x", "{\"a\":1}{}", "// c\n{}", "{\"a\":1/*c*/}", "{\"a\":\"\\", "{\"a\":\"\\u1", "{\"a\":-}"}) {
            assertThrows(bad, BadMessage.class, () -> parse(bad));
        }
    }

    @Test
    public void refusesDuplicateNames() {
        assertThrows(BadMessage.class, () -> parse("{\"a\":1,\"a\":2}"));
        assertThrows(BadMessage.class, () -> parse("{\"b\":{\"a\":1,\"a\":2}}"));
    }

    @Test
    public void limitsDepthAndSize() throws Exception {
        String open = String.join("", Collections.nCopies(StrictJson.MAX_DEPTH - 1, "["));
        String close = String.join("", Collections.nCopies(StrictJson.MAX_DEPTH - 1, "]"));
        parse("{\"a\":" + open + close + "}");
        assertThrows(BadMessage.class, () -> parse("{\"a\":[" + open + close + "]}"));
        String bomb = "{\"a\":" + String.join("", Collections.nCopies(50_000, "["));
        assertThrows(BadMessage.class, () -> parse(bomb));
        assertThrows(BadMessage.class, () -> StrictJson.parse(new byte[101], 100));
    }

    @Test
    public void refusesBadUtf8() {
        byte[] raw = "{\"a\":\"x\"}".getBytes(StandardCharsets.UTF_8);
        raw[6] = (byte) 0xff;
        assertThrows(BadMessage.class, () -> StrictJson.parse(raw, 100));
    }

    /** Whatever arrives: an object or BadMessage, never another exception. */
    @Test
    public void survivesDamagedInput() throws Exception {
        byte[] good = com.simfone.mdm.Vectors.load().getJSONObject("rules").toString().getBytes(StandardCharsets.UTF_8);
        Random random = new Random(7);
        for (int i = 0; i < 20_000; i++) {
            byte[] raw = java.util.Arrays.copyOf(good, 1 + random.nextInt(good.length));
            for (int n = random.nextInt(4); n >= 0; n--) raw[random.nextInt(raw.length)] = (byte) random.nextInt(256);
            try {
                StrictJson.parse(raw, 100_000);
            } catch (BadMessage e) {
                // Expected for most
            }
        }
    }

    @Test
    public void neverConvertsTypes() throws Exception {
        JSONObject o = parse("{\"s\":\"1\",\"i\":1,\"d\":1.0,\"b\":true,\"n\":null,\"e\":\"\",\"big\":99999999999999999999}");
        assertEquals(1, StrictJson.whole(o, "i", 0, 5));
        for (String key : new String[]{"s", "d", "b", "n", "big", "missing"}) {
            assertThrows(key, BadMessage.class, () -> StrictJson.whole(o, key, 0, 5));
        }
        for (String key : new String[]{"i", "b", "n", "e", "missing"}) {
            assertThrows(key, BadMessage.class, () -> StrictJson.text(o, key, 10));
        }
        assertThrows(BadMessage.class, () -> StrictJson.flag(o, "i"));
        assertThrows(BadMessage.class, () -> StrictJson.flag(o, "s"));
        assertNull(StrictJson.flag(o, "n"));
        assertNull(StrictJson.flag(o, "missing"));
        assertThrows(BadMessage.class, () -> StrictJson.object(o, "s"));
        assertThrows(BadMessage.class, () -> StrictJson.objects(o, "s", 5));
    }
}
