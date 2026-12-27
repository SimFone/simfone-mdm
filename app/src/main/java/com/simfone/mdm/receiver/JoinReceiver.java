/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.receiver;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.simfone.mdm.BuildConfig;
import com.simfone.mdm.Mdm;
import com.simfone.mdm.odoo.Formats;
import com.simfone.mdm.odoo.Joiner;

/**
 * The App Toolbox's commands over USB (docs/mdm-api.md, "Joining"). Only the USB shell may send them: the
 * manifest requires android.permission.DUMP. Answers at once, in the broadcast's result.
 */
public final class JoinReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Mdm mdm = Mdm.get(context);
        String code = intent.getStringExtra("code");
        String answer = code == null || "status".equals(intent.getStringExtra("do"))
                ? Joiner.status(mdm) : Joiner.start(mdm, code, server(intent));
        if (isOrderedBroadcast()) setResultData(answer);
    }

    /** Test builds may join another server; release builds only the one built in. */
    private static String server(Intent intent) {
        String url = BuildConfig.DEBUG ? intent.getStringExtra("server") : null;
        return Formats.isServer(url, BuildConfig.DEBUG) ? url : BuildConfig.SERVER_URL;
    }
}
