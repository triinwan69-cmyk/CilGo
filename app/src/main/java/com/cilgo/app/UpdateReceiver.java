package com.cilgo.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Menerima alarm pemeriksaan update berkala dan peristiwa boot selesai,
 * supaya notifikasi update CilGo tetap muncul di status bar HP walaupun
 * aplikasi sedang tidak dibuka.
 *
 * goAsync() wajib: tanpa itu sistem boleh membunuh proses begitu onReceive
 * selesai, sehingga thread fetch version.json mati sebelum notifikasi
 * sempat dipasang (salah satu penyebab notifikasi tidak muncul di v1.7).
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
            UpdateWorker.schedule(context);
        }
        final PendingResult pendingResult = goAsync();
        UpdateChecker.checkAsync(context, false, null, new Runnable() {
            @Override
            public void run() {
                pendingResult.finish();
            }
        });
    }
}
