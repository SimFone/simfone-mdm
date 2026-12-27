/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.ui;

import android.app.Activity;
import android.os.Bundle;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.simfone.mdm.BuildConfig;
import com.simfone.mdm.Mdm;
import com.simfone.mdm.R;
import com.simfone.mdm.odoo.CheckIn;
import com.simfone.mdm.odoo.Rules;
import com.simfone.mdm.policy.PolicyEnforcer;
import com.simfone.mdm.policy.ReleaseManager;
import com.simfone.mdm.security.OfflineCode;
import com.simfone.mdm.util.MdmLog;

import java.util.List;

/**
 * The app's only screen: status, "Sync now", and offline codes. Made for keys: every action is an item in the
 * list, the soft keys repeat the most used ones.
 */
public final class StatusActivity extends Activity {
    private static final long REFRESH_MS = 1000;
    private static final int MAX_PROBLEMS = 20;

    private Mdm mdm;
    private TextView title;
    private TextView text;
    private EditText code;
    private LinearLayout items;
    private TextView softLeft;
    private TextView softRight;

    private Runnable onLeft;
    private Runnable onRight;
    /** Refreshed every second; null on the other pages. */
    private Runnable refresh;
    /** The key whose fresh press this screen has seen; only its release counts. */
    private int pressed;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        // Codes and the phone's number don't belong in screenshots or the recent apps list
        if (!BuildConfig.DEBUG) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        setContentView(R.layout.status);
        mdm = Mdm.get(this);
        title = findViewById(R.id.title);
        text = findViewById(R.id.text);
        code = findViewById(R.id.code);
        items = findViewById(R.id.items);
        softLeft = findViewById(R.id.soft_left);
        softRight = findViewById(R.id.soft_right);
        softLeft.setOnClickListener(v -> press(onLeft));
        softRight.setOnClickListener(v -> press(onRight));
    }

    @Override
    protected void onResume() {
        super.onResume();
        showStatus();
        text.postDelayed(ticker, REFRESH_MS);
    }

    /** A call or a closed lid ends a half-entered code or an open question. */
    @Override
    protected void onPause() {
        super.onPause();
        text.removeCallbacks(ticker);
        code.setText("");
    }

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (refresh != null) refresh.run();
            text.postDelayed(this, REFRESH_MS);
        }
    };

    // ------------------------------------------------------------------ keys

    /** Buttons act on release already; this makes sure that press began here, and wasn't a held key. */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            if (e.getRepeatCount() == 0) pressed = e.getKeyCode();
        } else if (e.getAction() == KeyEvent.ACTION_UP) {
            boolean fresh = pressed == e.getKeyCode() && !e.isCanceled();
            pressed = 0;
            Runnable soft = e.getKeyCode() == KeyEvent.KEYCODE_SOFT_LEFT ? onLeft
                    : e.getKeyCode() == KeyEvent.KEYCODE_SOFT_RIGHT ? onRight : null;
            if (soft != null) {
                if (fresh) soft.run();
                return true;
            }
            if (!fresh) return true;
        }
        return super.dispatchKeyEvent(e);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        pressed = 0;
    }

    @Override
    public void onBackPressed() {
        press(onRight);
    }

    private static void press(Runnable action) {
        if (action != null) action.run();
    }

    // ------------------------------------------------------------------ pages

    private void page(int heading, int left, Runnable leftAction, int right, Runnable rightAction) {
        title.setText(heading);
        items.removeAllViews();
        refresh = null;
        softLeft.setText(left);
        softRight.setText(right);
        onLeft = leftAction;
        onRight = rightAction;
        if (code.getVisibility() == View.VISIBLE) {
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(code.getWindowToken(), 0);
        }
        code.setText("");
        code.setVisibility(View.GONE);
    }

    private View item(int label, Runnable action) {
        TextView v = new TextView(this, null, 0, R.style.Item);
        v.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        v.setText(label);
        v.setFocusable(true);
        v.setOnClickListener(x -> action.run());
        items.addView(v);
        return v;
    }

    private void showStatus() {
        boolean managing = mdm.isManaging();
        page(R.string.app_name, R.string.soft_sync, this::sync, R.string.soft_back, this::finish);
        if (managing) {
            item(R.string.action_sync, this::sync).requestFocus();
            if (mdm.state.isJoined()) {
                if (PolicyEnforcer.unlockedMs(mdm) > 0) item(R.string.action_relock, this::relock);
                else item(R.string.action_unlock, () -> showCode(OfflineCode.UNLOCK, 0));
                item(R.string.action_release, () -> showCode(OfflineCode.RELEASE, 0));
            }
        } else {
            softLeft.setText("");
            onLeft = null;
            // Owner of a phone that never got a rule: nothing to protect, so no code needed
            if (mdm.isOwner()) item(R.string.action_release, this::askRelease).requestFocus();
        }
        refresh = () -> {
            String now = describe();
            if (!now.contentEquals(text.getText())) text.setText(now);
        };
        refresh.run();
    }

    private void sync() {
        new Thread(() -> {
            try {
                CheckIn.run(mdm);
            } catch (RuntimeException e) {
                MdmLog.write("sync", e);
            }
        }, "sync").start();
        text.setText(R.string.status_syncing);
    }

    private void relock() {
        work(() -> PolicyEnforcer.endUnlock(mdm));
    }

    private String describe() {
        if (CheckIn.isRunning()) return getString(R.string.status_syncing);
        StringBuilder s = new StringBuilder();
        if (!mdm.isOwner()) line(s, getString(R.string.status_not_owner));
        else if (!mdm.state.isJoined()) line(s, getString(R.string.status_not_joined));
        else line(s, getString(R.string.status_number, mdm.state.number()));
        if (mdm.state.joinError() != null) line(s, getString(R.string.status_join_error, mdm.state.joinError()));
        if (mdm.state.isJoined()) {
            long last = mdm.state.lastOk();
            line(s, last == 0 ? getString(R.string.status_never) : getString(R.string.status_last,
                    DateUtils.formatDateTime(this, last, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME
                            | DateUtils.FORMAT_ABBREV_ALL)));
            String problem = mdm.state.serverProblem();
            if ("no_network".equals(problem) || "network".equals(problem)) {
                line(s, getString(R.string.status_no_network));
            } else if ("unknown_phone".equals(problem)) {
                line(s, getString(R.string.status_unknown_phone));
            } else if (problem != null) {
                line(s, getString(R.string.status_error, problem));
            }
            Rules rules = mdm.state.rules();
            if (rules != null && rules.suspended) line(s, getString(R.string.status_suspended));
            long unlocked = PolicyEnforcer.unlockedMs(mdm);
            if (unlocked > 0) line(s, getString(R.string.status_unlocked, unlocked / 60_000 + 1));
            List<Rules.Problem> problems = mdm.state.problems();
            if (problems.isEmpty()) {
                if (problem == null) line(s, getString(R.string.status_no_problems));
            } else {
                line(s, getResources().getQuantityString(R.plurals.status_problems, problems.size(), problems.size()));
                for (Rules.Problem p : problems.subList(0, Math.min(MAX_PROBLEMS, problems.size()))) {
                    line(s, getString(R.string.status_problem, p.rule, p.error));
                }
            }
        }
        line(s, getString(R.string.status_version, BuildConfig.VERSION_NAME));
        return s.toString();
    }

    private static void line(StringBuilder s, String line) {
        if (s.length() > 0) s.append('\n');
        s.append(line);
    }

    /** @param message shown above the explanation, 0 for none */
    private void showCode(String action, int message) {
        boolean release = OfflineCode.RELEASE.equals(action);
        int heading = release ? R.string.action_release : R.string.action_unlock;
        long wait = mdm.codes.waitMs();
        if (wait > 0) {
            page(heading, R.string.soft_back, this::showStatus, R.string.soft_back, this::showStatus);
            softLeft.setText("");
            text.setText(getString(R.string.code_wait, wait / 60_000 + 1));
            item(R.string.action_ok, this::showStatus).requestFocus();
            return;
        }
        String challenge = mdm.codes.challenge();
        Runnable check = () -> {
            String answer = code.getText().toString();
            if (!mdm.codes.check(challenge, action, answer)) showCode(action, R.string.code_wrong);
            else if (release) askRelease();
            else work(() -> PolicyEnforcer.unlock(mdm));
        };
        page(heading, R.string.soft_ok, check, R.string.soft_cancel, this::showStatus);
        String explain = getString(release ? R.string.code_release : R.string.code_unlock, challenge);
        text.setText(message == 0 ? explain : getString(message) + "\n\n" + explain);
        code.setVisibility(View.VISIBLE);
        code.requestFocus();
        item(R.string.action_ok, check);
        item(R.string.action_cancel, this::showStatus);
    }

    /** The code is already used up here; cancelling means asking for another one. */
    private void askRelease() {
        Runnable release = () -> work(() -> ReleaseManager.release(mdm, "on the phone"));
        page(R.string.action_release, R.string.soft_ok, release, R.string.soft_cancel, this::showStatus);
        String question = getString(R.string.confirm_release);
        List<String> off = ReleaseManager.turnedOffApps(this);
        if (!off.isEmpty()) {
            boolean more = off.size() > MAX_PROBLEMS;
            question += "\n\n" + getString(R.string.release_turned_off,
                    TextUtils.join(", ", more ? off.subList(0, MAX_PROBLEMS) : off) + (more ? "…" : ""));
        }
        text.setText(question);
        item(R.string.action_cancel, this::showStatus).requestFocus();
        item(R.string.action_release, release);
    }

    private void work(Runnable job) {
        page(R.string.app_name, R.string.soft_back, null, R.string.soft_back, this::finish);
        softLeft.setText("");
        text.setText(R.string.working);
        new Thread(() -> {
            try {
                job.run();
            } catch (RuntimeException e) {
                MdmLog.write("screen", e);
            }
            runOnUiThread(() -> {
                if (!isDestroyed()) showStatus();
            });
        }, "screen").start();
    }
}
