/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.receiver;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.simfone.mdm.Mdm;
import com.simfone.mdm.odoo.CheckIn;
import com.simfone.mdm.policy.PolicyEnforcer;
import com.simfone.mdm.policy.ReleaseManager;
import com.simfone.mdm.util.MdmLog;

/** After a start or an update of the app: rules back in force without the network, then a check-in. */
public final class BootReceiver extends BroadcastReceiver {
    /** Gives the phone time to find its network. */
    private static final int FIRST_CHECK_IN_S = 60;

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        boolean boot = Intent.ACTION_BOOT_COMPLETED.equals(action);
        if (!boot && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) return;
        Mdm mdm = Mdm.get(context);
        Background.run(this, "boot", () -> {
            MdmLog.write(boot ? "phone started" : "app updated");
            if (mdm.state.isReleased()) {
                ReleaseManager.finishIfInterrupted(mdm);
                return;
            }
            if (!mdm.isManaging()) return;
            TickReceiver.checkInAfter(context, boot ? FIRST_CHECK_IN_S : 5);
            mdm.clock.save();
            if (boot) PolicyEnforcer.endUnlock(mdm);
            else PolicyEnforcer.applyCached(mdm);
            CheckIn.afterStart(mdm);
        });
    }
}
