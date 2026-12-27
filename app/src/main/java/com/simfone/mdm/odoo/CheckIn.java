/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

import android.content.Context;
import android.net.ConnectivityManager;

import com.simfone.mdm.Mdm;
import com.simfone.mdm.R;
import com.simfone.mdm.policy.ConfigSanity;
import com.simfone.mdm.policy.LocationSwitch;
import com.simfone.mdm.policy.PolicyEnforcer;
import com.simfone.mdm.policy.WifiOff;
import com.simfone.mdm.receiver.TickReceiver;
import com.simfone.mdm.service.WorkService;
import com.simfone.mdm.util.MdmLog;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** One check-in: tell Odoo how the phone is, take over new rules, start commands, plan the next one. */
public final class CheckIn {
    private static final int MAX_COMMANDS = 100;
    private static final AtomicBoolean running = new AtomicBoolean();
    private static final AtomicBoolean appsRunning = new AtomicBoolean();
    private static final int SOON_S = 5;
    /** A check-in was asked for while one was running. */
    private static boolean again;

    private final Mdm mdm;
    private final PhoneState state;

    private CheckIn(Mdm mdm) {
        this.mdm = mdm;
        this.state = mdm.state;
    }

    /** Checks in now, unless a check-in is already under way. Not for the main thread. */
    public static void run(Mdm mdm) {
        if (!mdm.isManaging()) return;
        if (!running.compareAndSet(false, true)) {
            // Whoever asked wants to know what is new since that one began. Its own alarm may have been the one
            // that led here, so there is another in case it never ends.
            synchronized (CheckIn.class) {
                again = true;
                TickReceiver.checkInAfter(mdm.context, Backoff.DEFAULT_S);
            }
            return;
        }
        try {
            new CheckIn(mdm).run();
        } finally {
            running.set(false);
        }
    }

    public static boolean isRunning() {
        return running.get() || appsRunning.get();
    }

    /** At a start of the phone or the app. */
    public static void afterStart(Mdm mdm) {
        new Commands(mdm).finishWipe();
    }

    static synchronized void soon(Context context) {
        again = true;
        TickReceiver.checkInAfter(context, SOON_S);
    }

    /** There is one alarm: a check-in that ends must not put off one asked for meanwhile. */
    private static synchronized void plan(Context context, int seconds) {
        TickReceiver.checkInAfter(context, again ? Math.min(SOON_S, seconds) : seconds);
        again = false;
    }

    private void run() {
        // Planned before anything can go wrong, so the chain never breaks
        synchronized (CheckIn.class) {
            again = false;
            TickReceiver.checkInAfter(mdm.context, Backoff.DEFAULT_S);
        }
        mdm.clock.save();
        PolicyEnforcer.endUnlockIfOver(mdm);
        LocationSwitch.restoreIfForgotten(mdm);
        if (!state.isJoined()) {
            PolicyEnforcer.refresh(mdm);
            return;
        }
        Commands commands = new Commands(mdm);
        commands.finishWipe();
        commands.finishUpdate();
        JSONArray apps = DeviceStatus.apps(mdm);
        String appsHash = DeviceStatus.hash(apps);
        if (appsHash.equals(state.appsHash())) {
            PolicyEnforcer.refresh(mdm);
        } else {
            // Rules can be about an app that has just appeared
            PolicyEnforcer.applyCached(mdm);
            apps = DeviceStatus.apps(mdm);
            appsHash = DeviceStatus.hash(apps);
        }
        if (mdm.context.getSystemService(ConnectivityManager.class).getActiveNetworkInfo() == null) {
            state.failed("no_network");
            TickReceiver.onNetwork(mdm.context);
            return;
        }
        int next;
        try {
            commands.sendWaiting();
            next = talk(commands, apps, appsHash);
            // New rules that are in force already are reported straight away
            if (reportAgain) next = talk(commands, apps, appsHash);
            // Not under a download; there is another check-in after it
            if (!appsRunning.get() && commands.isIdle()) WifiOff.afterCheckIn(mdm);
        } catch (ApiException e) {
            int failures = state.failed(e.code);
            MdmLog.write("check-in: " + e.code);
            next = e.status >= 500 ? Backoff.afterFailure(failures)
                    : e.status == 429 ? Math.max(60, e.retryAfter) : Backoff.DEFAULT_S;
        } catch (IOException e) {
            next = Backoff.afterFailure(state.failed("network"));
            MdmLog.write("check-in", e);
        } catch (BadMessage e) {
            state.failed("bad_answer");
            MdmLog.write("check-in: bad answer, " + e.getMessage());
            next = Backoff.DEFAULT_S;
        }
        plan(mdm.context, next);
    }

    private boolean reportAgain;

    /** @return seconds until the next check-in */
    private int talk(Commands commands, JSONArray apps, String appsHash) throws ApiException, IOException, BadMessage {
        JSONObject status = DeviceStatus.forCheckIn(mdm);
        try {
            if (!appsHash.equals(state.appsHash())) status.put("apps", apps);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        // Without readable rules, ask for them again
        String version = state.rules() == null ? "" : state.rulesApplied();
        JSONObject answer = mdm.api.checkIn(Http.json("rules_version", version, "status", status));
        mdm.clock.heard(StrictJson.whole(answer, "server_time", 1, 1L << 40));
        int next = Backoff.interval(StrictJson.whole(answer, "next_checkin_s", 0, Long.MAX_VALUE));
        state.checkedIn(System.currentTimeMillis(), appsHash);
        boolean wasReport = reportAgain;
        reportAgain = false;
        if (answer.isNull("rules")) {
            state.setRefusedRules(null);
            retryApps();
        } else {
            reportAgain = take(StrictJson.object(answer, "rules")) && !wasReport;
        }
        commands.receive(StrictJson.objects(answer, "commands", MAX_COMMANDS));
        return next;
    }

    /** @return true when new rules are fully applied */
    private boolean take(JSONObject raw) {
        Rules next;
        try {
            next = Rules.parse(raw, mdm.context.getPackageName());
        } catch (BadMessage e) {
            MdmLog.write("rules refused: " + e.getMessage());
            state.setRefusedRules("bad_rules");
            return false;
        }
        Rules current = state.rules();
        String refusal = ConfigSanity.check(current == null ? PolicyEnforcer.fromLedger(mdm) : current, next);
        if (refusal != null) {
            MdmLog.write("rules refused: " + refusal);
            state.setRefusedRules(refusal);
            return false;
        }
        boolean same = current != null && current.version.equals(next.version);
        if (same && appsRunning.get()) return false;  // still being applied
        if (!PolicyEnforcer.takeOver(mdm, next, () -> state.keepRules(raw, next))) {
            if (mdm.isManaging()) state.setRefusedRules("storage");
            return false;
        }
        state.setRefusedRules(null);
        if (!same) AppsPass.retryAll();
        MdmLog.write("rules taken over");
        if (AppsPass.todo(mdm, next).isEmpty()) {
            state.setRulesApplied(next.version);
            return true;
        }
        startApps();
        return false;
    }

    private void retryApps() {
        Rules rules = state.rules();
        if (rules != null && !AppsPass.todo(mdm, rules).isEmpty()) startApps();
    }

    /** Downloads and installs take long: in the service, then reported with another check-in. */
    private void startApps() {
        if (!appsRunning.compareAndSet(false, true)) return;
        boolean started = WorkService.run(mdm.context, R.string.work_running, false, () -> {
            try {
                Rules rules = state.rules();
                if (rules == null || !mdm.isManaging()) return;
                AppsPass.run(mdm, rules);
                PolicyEnforcer.applyCached(mdm);  // rules and settings for apps that are new
                Rules now = state.rules();
                if (now != null && now.version.equals(rules.version)) state.setRulesApplied(rules.version);
            } finally {
                appsRunning.set(false);
            }
            soon(mdm.context);
        });
        if (!started) appsRunning.set(false);
    }
}
