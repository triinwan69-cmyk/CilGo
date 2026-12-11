package com.cilgo.app;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import java.util.concurrent.TimeUnit;

/**
 * Pemeriksaan update latar belakang yang andal lewat WorkManager:
 * tetap terjadwal walau aplikasi tidak dibuka, bertahan setelah HP
 * restart, dan hanya jalan saat ada internet. Interval 3 jam dengan
 * jeda awal 15 menit, hemat baterai. Android/Doze/OEM tetap bisa
 * menunda pekerjaan berkala; tanpa push server FCM tidak ada
 * notifikasi real-time seketika.
 */
public class UpdateWorker extends Worker {

    private static final String UNIQUE_WORK_NAME = "cilgo_update_check";

    public UpdateWorker(@NonNull Context context,
                        @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        UpdateChecker.checkNowBlocking(getApplicationContext());
        return Result.success();
    }

    public static void schedule(Context context) {
        try {
            Constraints constraints = new Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build();
            PeriodicWorkRequest request =
                    new PeriodicWorkRequest.Builder(UpdateWorker.class, 3, TimeUnit.HOURS)
                            .setInitialDelay(15, TimeUnit.MINUTES)
                            .setConstraints(constraints)
                            .build();
            WorkManager.getInstance(context.getApplicationContext())
                    .enqueueUniquePeriodicWork(
                            UNIQUE_WORK_NAME,
                            ExistingPeriodicWorkPolicy.KEEP,
                            request);
        } catch (Exception ignored) {
            // AlarmManager tetap menjadi cadangan penjadwalan.
        }
    }
}
