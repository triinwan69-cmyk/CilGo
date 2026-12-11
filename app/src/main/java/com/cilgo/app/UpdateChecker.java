package com.cilgo.app;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pemeriksaan update CilGo yang ringan, tanpa dependensi tambahan.
 *
 * - Dipanggil saat aplikasi dibuka dan berkala lewat AlarmManager
 *   (inexact, tiap 6 jam, hemat baterai).
 * - Membaca version.json di repo CilGo; bila versionCode di server lebih
 *   tinggi dari versionCode aplikasi ini, menampilkan notifikasi sistem
 *   di status bar. Ketuk notifikasi membuka link download APK di browser.
 * - Notifikasi untuk versi yang sama tidak diulang lebih dari sekali
 *   dalam 24 jam supaya tidak mengganggu pelanggan.
 */
public final class UpdateChecker {

    private static final String VERSION_URL =
            "https://raw.githubusercontent.com/triinwan69-cmyk/CilGo/main/version.json";
    private static final String FALLBACK_DOWNLOAD_URL =
            "https://github.com/triinwan69-cmyk/CilGo/releases/download/apk-latest/CilGo.apk";
    private static final String CHANNEL_ID = "cilgo_update";
    private static final int NOTIFICATION_ID = 1701;
    private static final int ALARM_REQUEST_CODE = 1702;
    private static final long CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L;
    private static final long RENOTIFY_AFTER_MS = 24L * 60L * 60L * 1000L;
    private static final String PREFS = "cilgo_update";
    private static final String PREF_LAST_CODE = "last_notified_code";
    private static final String PREF_LAST_TIME = "last_notified_time";

    private UpdateChecker() {
    }

    /** Jadwalkan pemeriksaan berkala yang hemat baterai (inexact alarm). */
    public static void schedulePeriodicCheck(Context context) {
        try {
            AlarmManager alarmManager =
                    (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            if (alarmManager == null) {
                return;
            }
            Intent intent = new Intent(context, UpdateReceiver.class);
            intent.setAction(UpdateReceiver.ACTION_CHECK_UPDATE);
            PendingIntent pendingIntent = PendingIntent.getBroadcast(
                    context,
                    ALARM_REQUEST_CODE,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            long firstTrigger = SystemClock.elapsedRealtime() + CHECK_INTERVAL_MS;
            alarmManager.setInexactRepeating(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    firstTrigger,
                    CHECK_INTERVAL_MS,
                    pendingIntent);
        } catch (Exception ignored) {
            // Penjadwalan gagal tidak boleh mengganggu aplikasi.
        }
    }

    /** Periksa update di thread latar; aman dipanggil dari mana saja. */
    public static void checkAsync(final Context context) {
        final Context appContext = context.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                checkNow(appContext);
            }
        }, "cilgo-update-check").start();
    }

    private static void checkNow(Context context) {
        HttpURLConnection connection = null;
        try {
            URL url = new URL(VERSION_URL + "?t=" + System.currentTimeMillis());
            connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(10000);
            connection.setRequestProperty("Cache-Control", "no-cache");
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                return;
            }
            StringBuilder body = new StringBuilder();
            BufferedReader reader = new BufferedReader(new InputStreamReader(
                    connection.getInputStream(), StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                body.append(line);
            }
            reader.close();
            String json = body.toString();

            int serverCode = parseIntField(json, "versionCode", -1);
            if (serverCode <= currentVersionCode(context)) {
                return;
            }
            String serverVersion = parseStringField(json, "version");
            if (serverVersion == null || serverVersion.trim().isEmpty()) {
                serverVersion = String.valueOf(serverCode);
            }
            String downloadUrl = parseStringField(json, "downloadUrl");
            if (downloadUrl == null
                    || !downloadUrl.startsWith("https://github.com/triinwan69-cmyk/CilGo/")) {
                downloadUrl = FALLBACK_DOWNLOAD_URL;
            }

            SharedPreferences prefs =
                    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            int lastCode = prefs.getInt(PREF_LAST_CODE, -1);
            long lastTime = prefs.getLong(PREF_LAST_TIME, 0L);
            long now = System.currentTimeMillis();
            if (serverCode == lastCode && now - lastTime < RENOTIFY_AFTER_MS) {
                return;
            }
            prefs.edit()
                    .putInt(PREF_LAST_CODE, serverCode)
                    .putLong(PREF_LAST_TIME, now)
                    .apply();

            showUpdateNotification(context, serverVersion.trim(), downloadUrl);
        } catch (Exception ignored) {
            // Tanpa internet / server tidak terjangkau: diam saja,
            // aplikasi tetap bisa dipakai seperti biasa.
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static int currentVersionCode(Context context) {
        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return (int) info.getLongVersionCode();
            }
            return info.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    private static void showUpdateNotification(
            Context context, String version, String downloadUrl) {
        NotificationManager manager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "CilGo Update",
                    NotificationManager.IMPORTANCE_DEFAULT);
            channel.setDescription("Notifikasi bila ada update aplikasi CilGo");
            manager.createNotificationChannel(channel);
        }

        Intent openDownload = new Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl));
        openDownload.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent contentIntent = PendingIntent.getActivity(
                context,
                NOTIFICATION_ID,
                openDownload,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        String title = "Update CilGo v" + version + " tersedia";
        String text = "Ketuk untuk download dan install update CilGo terbaru.";

        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder = new Notification.Builder(context, CHANNEL_ID);
        } else {
            builder = new Notification.Builder(context);
        }
        Notification notification = builder
                .setSmallIcon(R.drawable.ic_stat_cilgo)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .build();
        manager.notify(NOTIFICATION_ID, notification);
    }

    private static int parseIntField(String json, String field, int fallback) {
        Matcher matcher = Pattern.compile(
                "\"" + Pattern.quote(field) + "\"\\s*:\\s*(\\d+)").matcher(json);
        if (matcher.find()) {
            try {
                return Integer.parseInt(matcher.group(1));
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    private static String parseStringField(String json, String field) {
        Matcher matcher = Pattern.compile(
                "\"" + Pattern.quote(field) + "\"\\s*:\\s*\"([^\"]*)\"").matcher(json);
        return matcher.find() ? matcher.group(1) : null;
    }
}
