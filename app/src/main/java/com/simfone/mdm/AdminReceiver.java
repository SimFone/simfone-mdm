/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm;

import android.app.admin.DeviceAdminReceiver;
import android.content.Context;
import android.content.Intent;

import com.simfone.mdm.policy.ReleaseManager;
import com.simfone.mdm.util.MdmLog;

/** Android's link to the device owner. The App Toolbox sets it with "dpm set-device-owner". */
public final class AdminReceiver extends DeviceAdminReceiver {
    @Override
    public void onEnabled(Context context, Intent intent) {
        Mdm mdm = Mdm.get(context);
        MdmLog.write("admin enabled, owner: " + mdm.isOwner());
        // Set up again after an earlier release
        if (mdm.isOwner()) ReleaseManager.startAfresh(mdm);
    }
}
