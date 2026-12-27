/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

import android.app.admin.DevicePolicyManager;
import android.content.pm.PackageManager;
import android.location.Location;
import android.os.Build;
import android.os.Environment;
import android.os.PowerManager;
import android.telephony.TelephonyManager;

import com.simfone.mdm.BuildConfig;
import com.simfone.mdm.Mdm;
import com.simfone.mdm.R;
import com.simfone.mdm.policy.AppInstaller;
import com.simfone.mdm.policy.PolicyEnforcer;
import com.simfone.mdm.policy.ReleaseManager;
import com.simfone.mdm.service.Notices;
import com.simfone.mdm.service.WorkService;
import com.simfone.mdm.util.Hex;
import com.simfone.mdm.util.MdmLog;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Runs commands from Odoo, each at most once, and reports what came of them. */
final class Commands {
    private static final long MAX_FILE = 100L * 1024 * 1024;
    private static final long KEEP_FREE = 50L * 1024 * 1024;
    /** Android erases the phone within seconds; still running after this, it didn't. */
    private static final long WIPE_TAKES_MS = 60_000;
    private static final long WIPE_REPORT_MS = 20_000;

    private static final class Command {
        String id;
        String type;
        long expires;
        JSONObject params;
    }

    /** How a command ended. */
    private static final class Outcome {
        final String status;
        final String error;

        Outcome(String status, String error) {
            this.status = status;
            this.error = error;
        }
    }

    private static final Outcome DONE = new Outcome(CommandStore.DONE, "");
    /** Waiting or running in this process. */
    private static final Set<String> active = Collections.synchronizedSet(new HashSet<>());

    private final Mdm mdm;

    Commands(Mdm mdm) {
        this.mdm = mdm;
    }

    private static Outcome failed(String error) {
        return new Outcome(CommandStore.FAILED, error);
    }

    private static Outcome refused(String error) {
        return new Outcome(CommandStore.REFUSED, error);
    }

    boolean isIdle() {
        return active.isEmpty();
    }

    // ------------------------------------------------------------------ taking in

    void receive(List<JSONObject> list) {
        List<JSONObject> sorted = new ArrayList<>(list);
        sorted.sort((a, b) -> order(a) - order(b));
        for (JSONObject o : sorted) {
            Command c = new Command();
            try {
                c.id = StrictJson.text(o, "id", Formats.COMMAND_ID);
            } catch (BadMessage e) {
                MdmLog.write("command without a valid id");
                continue;
            }
            if (active.contains(c.id)) continue;
            c.type = o.optString("type");
            try {
                if (answerAgain(c.id)) continue;
            } catch (IllegalStateException e) {
                // Nothing may run twice, except erasing
                MdmLog.write("commands", e);
                if (!CommandStore.WIPE.equals(c.type)) continue;
            }
            try {
                c.type = StrictJson.text(o, "type", Formats.CODE);
                c.expires = StrictJson.whole(o, "expires_at", 1, 1L << 40);
                c.params = StrictJson.object(o, "params");
            } catch (BadMessage e) {
                end(c, mdm.clock.serverTime(), refused("bad_command"));
                continue;
            }
            if (isExpired(c)) {
                end(c, c.expires, new Outcome(CommandStore.EXPIRED, ""));
            } else if (CommandStore.isTooFar(c.type, c.expires, mdm.clock.serverTime())) {
                end(c, mdm.clock.serverTime(), refused("bad_command"));
            } else if (CommandStore.WIPE.equals(c.type)) {
                startWipe(c);
            } else {
                hand(c);
            }
        }
    }

    /** Erasing first; a restart waits for everything else. */
    private static int order(JSONObject command) {
        String type = command.optString("type");
        return "wipe".equals(type) ? 0 : "reboot".equals(type) ? 2 : 1;
    }

    private boolean isExpired(Command c) {
        return mdm.clock.serverTime() >= c.expires;
    }

    /** Seen before: never run again; its result is sent again. */
    private boolean answerAgain(String id) {
        CommandStore.Entry e = mdm.commands.get(id);
        if (e == null) return false;
        if (e.isUnfinishedWipe()) {
            wipeAgain(e);
            return true;
        }
        if (CommandStore.STARTED.equals(e.status)) {
            // It was running when the app stopped, so nobody knows how far it got
            mdm.commands.finish(id, CommandStore.FAILED, "interrupted");
            e = mdm.commands.get(id);
        }
        send(id, e.status, e.error, null);
        return true;
    }

    /** For a command that doesn't run. */
    private void end(Command c, long expires, Outcome o) {
        boolean known = mdm.commands.start(c.id, c.type, expires, mdm.clock.serverTime()) || mdm.commands.get(c.id) != null;
        if (known) report(c.id, o);
    }

    private void report(String id, Outcome o) {
        mdm.commands.finish(id, o.status, o.error);
        send(id, o.status, o.error, null);
    }

    private void hand(Command c) {
        boolean location = "location".equals(c.type);
        int notice = location ? R.string.location_running : R.string.work_running;
        active.add(c.id);
        boolean started = WorkService.run(mdm.context, notice, location, () -> {
            try {
                run(c);
            } finally {
                active.remove(c.id);
            }
        });
        // Odoo sends it again at the next check-in
        if (!started) active.remove(c.id);
    }

    // ------------------------------------------------------------------ running

    private void run(Command c) {
        if (!mdm.isManaging() || ("reboot".equals(c.type) && isInCall())) return;  // sent again later
        if (isExpired(c)) {
            end(c, c.expires, new Outcome(CommandStore.EXPIRED, ""));
            return;
        }
        // Stored before anything happens. If that fails, the command does not run.
        if (!mdm.commands.start(c.id, c.type, c.expires, mdm.clock.serverTime())) {
            MdmLog.write("command not stored, not run");
            return;
        }
        MdmLog.write("command " + c.type);
        Outcome o;
        try {
            o = execute(c);
        } catch (BadMessage e) {
            o = refused("bad_command");
        } catch (ApiException e) {
            o = failed(e.code);
        } catch (IOException e) {
            MdmLog.write(c.type, e);
            o = failed("network");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            o = failed("interrupted");
        } catch (RuntimeException e) {
            MdmLog.write(c.type, e);
            o = failed("error");
        }
        if (o == null) return;  // reported already
        MdmLog.write("command " + c.type + ": " + o.status + " " + o.error);
        report(c.id, o);
    }

    private Outcome execute(Command c) throws BadMessage, ApiException, IOException, InterruptedException {
        switch (c.type) {
            case "location": return location(c);
            case "reboot": return reboot(c);
            case "push_file": return pushFile(c);
            case "fetch_file": return fetchFile(c);
            case "fetch_logs": return fetchLogs(c);
            case "signed": return signed(c);
            default: return refused("unknown_type");
        }
    }

    /** For actions that end the connection: the result goes out first, but isn't waited for beyond one try. */
    private void accept(Command c) {
        mdm.commands.finish(c.id, CommandStore.ACCEPTED, "");
        send(c.id, CommandStore.ACCEPTED, "", null);
    }

    private Outcome location(Command c) throws BadMessage, InterruptedException {
        int timeout = (int) StrictJson.whole(c.params, "timeout_s", 30, 300);
        Location l = LocationRequest.get(mdm, timeout);
        Notices.located(mdm.context, l != null);
        if (l == null) return failed("no_location");
        long age = (android.os.SystemClock.elapsedRealtimeNanos() - l.getElapsedRealtimeNanos()) / 1_000_000_000L;
        JSONObject body = Http.json("lat", l.getLatitude(), "lng", l.getLongitude(),
                "accuracy_m", (int) Math.ceil(l.getAccuracy()), "taken_at", mdm.clock.serverTime() - age);
        // Coordinates are not stored, so if none of these tries arrives, they are gone
        mdm.commands.finish(c.id, CommandStore.FAILED, "not_delivered");
        for (int wait = 0; wait <= 60; wait += 20) {
            Thread.sleep(wait * 1000L);
            if (send(c.id, CommandStore.DONE, "", body)) {
                mdm.commands.finish(c.id, CommandStore.DONE, "");
                mdm.commands.delivered(c.id);
                return null;
            }
        }
        return failed("not_delivered");
    }

    @SuppressWarnings("deprecation")
    private boolean isInCall() {
        TelephonyManager phone = mdm.context.getSystemService(TelephonyManager.class);
        try {
            return phone != null && phone.getCallState() != TelephonyManager.CALL_STATE_IDLE;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private Outcome reboot(Command c) {
        accept(c);
        mdm.clock.save();
        try {
            mdm.dpm.reboot(mdm.admin);
        } catch (RuntimeException e) {
            MdmLog.write("reboot", e);
            return failed("not_possible");
        }
        return null;
    }

    // ------------------------------------------------------------------ wipe

    /** On a thread of its own: it waits for no download, and runs even if it can't be stored or reported. */
    private void startWipe(Command c) {
        if (!active.add(c.id)) return;
        PowerManager.WakeLock awake = mdm.context.getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "simfone:mdm-wipe");
        awake.setReferenceCounted(false);
        awake.acquire(3 * WIPE_TAKES_MS);
        new Thread(() -> {
            try {
                wipe(c);
            } catch (RuntimeException e) {
                MdmLog.write("wipe", e);
            } finally {
                active.remove(c.id);
                awake.release();
            }
        }, "wipe").start();
    }

    private void wipeAgain(CommandStore.Entry e) {
        Command c = new Command();
        c.id = e.id;
        c.type = e.type;
        c.expires = e.expires;
        if (!isExpired(c)) startWipe(c);
        else if (!active.contains(c.id)) report(c.id, new Outcome(CommandStore.EXPIRED, ""));
    }

    /** The app or the phone stopped during a wipe, and the phone is still here. */
    void finishWipe() {
        try {
            for (CommandStore.Entry e : mdm.commands.unfinishedWipes()) wipeAgain(e);
        } catch (IllegalStateException e) {
            MdmLog.write("wipe", e);
        }
    }

    private void wipe(Command c) {
        if (!mdm.isManaging()) return;
        // A debug build must never erase somebody's real phone by mistake
        if (BuildConfig.DEBUG && !isEmulator()) {
            end(c, c.expires, refused("debug_build"));
            return;
        }
        MdmLog.write("command wipe");
        try {
            mdm.commands.start(c.id, c.type, c.expires, mdm.clock.serverTime());
            mdm.commands.finish(c.id, CommandStore.ACCEPTED, "");
        } catch (RuntimeException e) {
            MdmLog.write("wipe not stored", e);
        }
        Thread report = new Thread(() -> {
            try {
                send(c.id, CommandStore.ACCEPTED, "", null);
            } catch (RuntimeException e) {
                MdmLog.write("wipe not reported", e);
            }
        }, "wipe report");
        report.start();
        try {
            report.join(WIPE_REPORT_MS);
            PolicyEnforcer.setWiping(mdm, true);
            if (Build.VERSION.SDK_INT >= 34) mdm.dpm.wipeDevice(DevicePolicyManager.WIPE_EXTERNAL_STORAGE);
            else mdm.dpm.wipeData(DevicePolicyManager.WIPE_EXTERNAL_STORAGE);
            // When Android 7 doesn't do it, it says nothing
            Thread.sleep(WIPE_TAKES_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            MdmLog.write("wipe", e);
        } finally {
            PolicyEnforcer.setWiping(mdm, false);
        }
        MdmLog.write("not erased");
        report(c.id, failed("not_possible"));
    }

    private static boolean isEmulator() {
        return "goldfish".equals(Build.HARDWARE) || "ranchu".equals(Build.HARDWARE);
    }

    // ------------------------------------------------------------------ files

    /** Shared storage while apps may still write there, else the app's own folder on it. */
    @SuppressWarnings("deprecation")
    private File folder() {
        if (Build.VERSION.SDK_INT >= 30) return mdm.context.getExternalFilesDir("SimFone");
        PolicyEnforcer.grantOwnPermissions(mdm);
        boolean mounted = Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState());
        return mounted ? new File(Environment.getExternalStorageDirectory(), "SimFone") : null;
    }

    private Outcome pushFile(Command c) throws BadMessage, ApiException, IOException {
        String name = StrictJson.text(c.params, "name", Formats.FILE_NAME);
        String url = StrictJson.text(c.params, "url", Formats.PATH);
        String sha256 = StrictJson.text(c.params, "sha256", Formats.HEX64);
        long size = StrictJson.whole(c.params, "size", 0, MAX_FILE);
        File folder = folder();
        if (folder == null || (!folder.isDirectory() && !folder.mkdirs())) return failed("no_storage");
        File target = SimFoneFolder.file(folder, name);
        if (target == null || target.isDirectory()) return refused("bad_name");
        if (folder.getUsableSpace() < size + KEEP_FREE) return failed("no_space");
        File part = File.createTempFile("push", ".part", folder);
        try {
            mdm.api.download(url, size, sha256, part);
            return part.renameTo(target) ? DONE : failed("no_storage");
        } finally {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
        }
    }

    private Outcome fetchFile(Command c) throws BadMessage, ApiException, IOException, InterruptedException {
        String name = StrictJson.text(c.params, "name", Formats.FILE_NAME);
        File folder = folder();
        if (folder == null) return failed("no_storage");
        File source = SimFoneFolder.file(folder, name);
        if (source == null) return refused("bad_name");
        if (!source.isFile()) return failed("no_file");
        if (source.length() > Http.MAX_UPLOAD) return failed("too_large");
        // A private copy: another app could change the file between hashing and sending
        File copy = File.createTempFile("fetch", null, mdm.context.getCacheDir());
        try {
            try (InputStream in = new FileInputStream(source); OutputStream out = new FileOutputStream(copy)) {
                byte[] buffer = new byte[16 * 1024];
                long total = 0;
                for (int n; (n = in.read(buffer)) > 0; ) {
                    total += n;
                    if (total > Http.MAX_UPLOAD) return failed("too_large");
                    out.write(buffer, 0, n);
                }
            }
            return upload(c, copy);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            copy.delete();
        }
    }

    private Outcome fetchLogs(Command c) throws ApiException, IOException, InterruptedException {
        File copy = File.createTempFile("log", null, mdm.context.getCacheDir());
        try {
            MdmLog.copyTo(copy);
            return upload(c, copy);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            copy.delete();
        }
    }

    private Outcome upload(Command c, File file) throws ApiException, IOException, InterruptedException {
        MessageDigest hash = Hex.sha256();
        try (InputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[16 * 1024];
            for (int n; (n = in.read(buffer)) > 0; ) hash.update(buffer, 0, n);
        }
        String sha256 = Hex.encode(hash.digest());
        for (int tries = 1; ; tries++) {
            try {
                mdm.api.upload(c.id, sha256, file);
                return DONE;
            } catch (IOException e) {
                if (tries == 3) throw e;
                Thread.sleep(tries * 10_000L);
            }
        }
    }

    // ------------------------------------------------------------------ signed commands

    private Outcome signed(Command c) throws BadMessage {
        JSONObject envelope = StrictJson.object(c.params, "envelope");
        SignedCommand s;
        try {
            s = SignedCommand.check(envelope, BuildConfig.COMMAND_PUBLIC_KEY, mdm.state.deviceId(),
                    mdm.clock.serverTime(), mdm.nonces);
        } catch (SignedCommand.Refused e) {
            return refused(e.code);
        }
        if (SignedCommand.UPDATE.equals(s.action)) return update(c, s);
        if (!mdm.nonces.use(s.nonce, s.expires, mdm.clock.serverTime())) return failed("storage");
        if (SignedCommand.RELEASE.equals(s.action)) {
            accept(c);
            ReleaseManager.release(mdm, "signed command");
            return mdm.isOwner() ? failed("not_possible") : null;
        }
        // The old server gets the result; from the next request on, the phone talks to the new one
        accept(c);
        if (!mdm.state.setServer(s.url)) return failed("storage");
        mdm.api.forgetToken();
        CheckIn.soon(mdm.context);
        return null;
    }

    private Outcome update(Command c, SignedCommand s) {
        PackageManager pm = mdm.context.getPackageManager();
        String self = mdm.context.getPackageName();
        if (!self.equals(s.packageName)) return refused("other_package");
        if (s.versionCode <= BuildConfig.VERSION_CODE) return refused("not_newer");
        // The number is used up only once the checked APK is ready: a failed download can be tried again.
        // Android stops this app while replacing it; finishUpdate then reports the result.
        String error = AppsPass.install(mdm, self, s.versionCode, AppInstaller.installedCert(pm, self), s.url, s.size,
                s.sha256, () -> mdm.nonces.use(s.nonce, s.expires, mdm.clock.serverTime())
                        && mdm.state.setUpdating(c.id, s.versionCode));
        mdm.state.setUpdating(null, 0);
        return error == null ? DONE : failed(error);
    }

    /** After this app was replaced: the update command that did it is done. */
    void finishUpdate() {
        String id = mdm.state.updating();
        if (id == null || active.contains(id)) return;
        if (BuildConfig.VERSION_CODE >= mdm.state.updatingTo()) {
            mdm.commands.finish(id, CommandStore.DONE, "");
            MdmLog.write("updated");
        }
        mdm.state.setUpdating(null, 0);
    }

    // ------------------------------------------------------------------ results

    /** Results that Odoo hasn't confirmed yet. */
    void sendWaiting() {
        try {
            for (CommandStore.Entry e : mdm.commands.undelivered()) {
                if (!active.contains(e.id) && !send(e.id, e.status, e.error, null)) return;
            }
        } catch (IllegalStateException e) {
            MdmLog.write("results", e);  // the check-in must go on
        }
    }

    /** @return true when the server has it, or will never take it */
    private boolean send(String id, String status, String error, JSONObject location) {
        JSONObject body = Http.json("id", id, "status", status, "error", error);
        try {
            if (location != null) body.put("location", location);
            mdm.api.result(body);
        } catch (ApiException e) {
            MdmLog.write("result: " + e.code);
            if (e.status != 400 && e.status != 404) return false;
        } catch (IOException | org.json.JSONException e) {
            MdmLog.write("result", e);
            return false;
        }
        mdm.commands.delivered(id);
        return true;
    }
}
