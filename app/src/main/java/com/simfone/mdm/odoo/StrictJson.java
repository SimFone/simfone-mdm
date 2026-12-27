/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Reads JSON from the server. Android's own parser accepts comments, bare words and any depth, so the text
 * is checked against the JSON grammar first, with a depth limit. The getters never convert between types.
 */
public final class StrictJson {
    static final int MAX_DEPTH = 12;

    private final String text;
    private int at;

    private StrictJson(String text) {
        this.text = text;
    }

    public static JSONObject parse(byte[] raw, int maxBytes) throws BadMessage {
        if (raw.length > maxBytes) throw new BadMessage("too large");
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(raw)).toString();
        } catch (CharacterCodingException e) {
            throw new BadMessage("not UTF-8");
        }
        StrictJson check = new StrictJson(text);
        check.space();
        if (check.peek() != '{') throw new BadMessage("not a JSON object");
        check.value(1);
        check.space();
        if (check.at != text.length()) throw new BadMessage("text after the JSON");
        try {
            return new JSONObject(text);
        } catch (JSONException e) {
            throw new BadMessage("not JSON");
        }
    }

    // ------------------------------------------------------------------ grammar

    private BadMessage bad() {
        return new BadMessage("not JSON at " + at);
    }

    private char peek() {
        return at < text.length() ? text.charAt(at) : 0;
    }

    private void space() {
        while (at < text.length() && " \t\r\n".indexOf(text.charAt(at)) >= 0) at++;
    }

    private void expect(String word) throws BadMessage {
        if (!text.startsWith(word, at)) throw bad();
        at += word.length();
    }

    /** Recursion is bounded by MAX_DEPTH. */
    private void value(int depth) throws BadMessage {
        if (depth > MAX_DEPTH) throw new BadMessage("nested too deeply");
        switch (peek()) {
            case '{': container('}', depth); break;
            case '[': container(']', depth); break;
            case '"': string(); break;
            case 't': expect("true"); break;
            case 'f': expect("false"); break;
            case 'n': expect("null"); break;
            default: number();
        }
    }

    private void container(char end, int depth) throws BadMessage {
        Set<String> names = end == '}' ? new HashSet<>() : null;
        at++;
        space();
        if (peek() == end) {
            at++;
            return;
        }
        while (true) {
            space();
            if (names != null) {
                if (!names.add(string())) throw new BadMessage("a name is used twice");
                space();
                expect(":");
                space();
            }
            value(depth + 1);
            space();
            if (peek() == end) {
                at++;
                return;
            }
            expect(",");
        }
    }

    /** @return the raw text between the quotes */
    private String string() throws BadMessage {
        expect("\"");
        int start = at;
        while (true) {
            char c = peek();
            if (at >= text.length() || c < 0x20) throw bad();
            at++;
            if (c == '"') return text.substring(start, at - 1);
            if (c != '\\') continue;
            char escaped = peek();
            at++;
            if (escaped == 'u') {
                for (int i = 0; i < 4; i++, at++) {
                    if ("0123456789abcdefABCDEF".indexOf(peek()) < 0 || peek() == 0) throw bad();
                }
            } else if (escaped == 0 || "\"\\/bfnrt".indexOf(escaped) < 0) {
                throw bad();
            }
        }
    }

    private void number() throws BadMessage {
        if (peek() == '-') at++;
        if (peek() == '0') at++;
        else digits();
        if (peek() == '.') {
            at++;
            digits();
        }
        if (peek() == 'e' || peek() == 'E') {
            at++;
            if (peek() == '+' || peek() == '-') at++;
            digits();
        }
    }

    private void digits() throws BadMessage {
        int start = at;
        while (peek() >= '0' && peek() <= '9') at++;
        if (at == start) throw bad();
    }

    // ------------------------------------------------------------------ typed fields

    private static Object raw(JSONObject o, String key) {
        Object v = o.opt(key);
        return v == JSONObject.NULL ? null : v;
    }

    /** Required text of 1 to {@code max} characters. */
    public static String text(JSONObject o, String key, int max) throws BadMessage {
        Object v = raw(o, key);
        if (!(v instanceof String) || ((String) v).isEmpty() || ((String) v).length() > max) {
            throw new BadMessage(key);
        }
        return (String) v;
    }

    public static String text(JSONObject o, String key, Pattern allowed) throws BadMessage {
        String v = text(o, key, 4096);
        if (!allowed.matcher(v).matches()) throw new BadMessage(key);
        return v;
    }

    /** Required whole number; 1.0 and "1" are refused. */
    public static long whole(JSONObject o, String key, long low, long high) throws BadMessage {
        Object v = raw(o, key);
        if (!(v instanceof Integer || v instanceof Long)) throw new BadMessage(key);
        long n = ((Number) v).longValue();
        if (n < low || n > high) throw new BadMessage(key);
        return n;
    }

    /** @return null when missing or null */
    public static Boolean flag(JSONObject o, String key) throws BadMessage {
        Object v = raw(o, key);
        if (v != null && !(v instanceof Boolean)) throw new BadMessage(key);
        return (Boolean) v;
    }

    public static boolean flag(JSONObject o, String key, boolean missing) throws BadMessage {
        Boolean v = flag(o, key);
        return v == null ? missing : v;
    }

    /** @return an empty object when missing or null */
    public static JSONObject object(JSONObject o, String key) throws BadMessage {
        Object v = raw(o, key);
        if (v == null) return new JSONObject();
        if (!(v instanceof JSONObject)) throw new BadMessage(key);
        return (JSONObject) v;
    }

    public static List<JSONObject> objects(JSONObject o, String key, int max) throws BadMessage {
        List<JSONObject> out = new ArrayList<>();
        JSONArray a = array(o, key, max);
        for (int i = 0; i < a.length(); i++) {
            if (!(a.opt(i) instanceof JSONObject)) throw new BadMessage(key);
            out.add((JSONObject) a.opt(i));
        }
        return out;
    }

    /** @param odd gets the entries that aren't {@code allowed}, cut short; they are left out of the result */
    public static List<String> texts(JSONObject o, String key, int max, Pattern allowed, List<String> odd)
            throws BadMessage {
        List<String> out = new ArrayList<>();
        JSONArray a = array(o, key, max);
        for (int i = 0; i < a.length(); i++) {
            Object v = a.opt(i);
            if (v instanceof String && allowed.matcher((String) v).matches()) out.add((String) v);
            else odd.add(shorten(String.valueOf(v)));
        }
        return out;
    }

    static String shorten(String s) {
        return s.length() > 80 ? s.substring(0, 80) : s;
    }

    private static JSONArray array(JSONObject o, String key, int max) throws BadMessage {
        Object v = raw(o, key);
        if (v == null) return new JSONArray();
        if (!(v instanceof JSONArray) || ((JSONArray) v).length() > max) throw new BadMessage(key);
        return (JSONArray) v;
    }
}
