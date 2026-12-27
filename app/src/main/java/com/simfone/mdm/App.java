/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm;

import android.app.Application;

import com.simfone.mdm.util.MdmLog;

public final class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        MdmLog.init(this);
        // A crash loosens nothing: Android itself keeps the rules. Note it for "fetch_logs".
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, e) -> {
            StackTraceElement[] stack = e.getStackTrace();
            MdmLog.write("crash at " + (stack.length == 0 ? "?" : stack[0].getMethodName() + ":"
                    + stack[0].getLineNumber()), e);
            if (previous != null) previous.uncaughtException(thread, e);
        });
    }
}
