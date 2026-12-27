/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.util;

import android.content.Context;
import android.util.Log;

import com.simfone.mdm.BuildConfig;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The app's own log, in private storage, at most two files of 128 KB. Odoo can ask for it ("fetch_logs").
 *
 * Rule for callers: codes, package names and rule names only. Never numbers, coordinates, app settings, tokens
 * or codes. {@link #redact} is a second line of defence for messages that come from Android.
 */
public final class MdmLog {
    private static final String TAG = "SimFoneMDM";
    private static final int MAX_FILE = 128 * 1024;
    private static final int MAX_LINE = 400;
    // Coordinates, phone numbers, IMEIs, long random values
    private static final Pattern PRIVATE = Pattern.compile(
            "-?\\d{1,3}\\.\\d{3,}|\\+?\\d[\\d ()-]{5,}\\d|[A-Za-z0-9+/=_-]{32,}");

    private static File folder;

    private MdmLog() {
    }

    public static synchronized void init(Context context) {
        folder = context.getFilesDir();
    }

    static String redact(String message) {
        String line = PRIVATE.matcher(message.replace('\n', ' ').replace('\r', ' ')).replaceAll("#");
        return line.length() > MAX_LINE ? line.substring(0, MAX_LINE) : line;
    }

    public static synchronized void write(String message) {
        String line = redact(message);
        if (BuildConfig.DEBUG) Log.i(TAG, line);
        if (folder == null) return;
        File file = new File(folder, "mdm.log");
        if (file.length() > MAX_FILE && !file.renameTo(new File(folder, "mdm.log.1"))) return;
        String time = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
        try (OutputStream out = new FileOutputStream(file, true)) {
            out.write((time + " " + line + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            if (BuildConfig.DEBUG) Log.w(TAG, "log", e);
        }
    }

    /** Only the kind of error: Android's texts can hold addresses and names. */
    public static void write(String what, Throwable e) {
        write(what + ": " + e.getClass().getSimpleName());
        if (BuildConfig.DEBUG) Log.w(TAG, what, e);
    }

    public static synchronized void copyTo(File target) throws IOException {
        try (OutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[8192];
            for (String name : new String[]{"mdm.log.1", "mdm.log"}) {
                File file = new File(folder, name);
                if (!file.exists()) continue;
                try (InputStream in = new FileInputStream(file)) {
                    for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
                }
            }
        }
    }
}
