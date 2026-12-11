package com.cilgo.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Menerima alarm pemeriksaan update berkala dan peristiwa boot selesai,
 * supaya notifikasi update CilGo tetap muncul di status bar HP walaupun
 * aplikasi sedang tidak dibuka.
 */
public class UpdateReceiver extends BroadcastReceiver {

    public static final String ACTION_CHECK_UPDATE = "com.cilgo.app.CHECK_UPDATE";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) {
            return;
        }
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
            UpdateChecker.schedulePeriodicCheck(context);
        }
        UpdateChecker.checkAsync(context);
    }
}
