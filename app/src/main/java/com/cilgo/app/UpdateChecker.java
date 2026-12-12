package com.cilgo.app;

import android.Manifest;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pemeriksaan update GoCil yang ringan, tanpa dependensi tambahan.
 *
 * Perbaikan v1.9 (notifikasi status bar tidak muncul di v1.7/v1.8):
 * - Versi lama mencatat "sudah dinotifikasi" SEBELUM notifikasi benar-benar
 *   ditampilkan. Bila izin notifikasi belum diberikan (dialog izin masih
 *   tampil) Android membuang notifikasi itu diam-diam, lalu throttle 24 jam
 *   menahan notifikasi berikutnya. Sekarang catatan hanya ditulis setelah
 *   notifikasi benar-benar terpasang, dan hanya bila izin memang ada.
 * - Pemeriksaan kini jalan setiap aplikasi dibuka/dikembalikan ke depan
 *   (onResume), bukan hanya onCreate, jadi membuka GoCil dari recent apps
 *   tetap memicu cek update + notifikasi status bar.
 * - Channel baru "cilgo_update_v2" dengan IMPORTANCE_HIGH + badge, karena
 *   importance channel lama tidak bisa dinaikkan dari kode.
 * - Alarm pertama 30 menit (bukan 6 jam), berkala tiap 3 jam.
 * - BroadcastReceiver memakai goAsync() supaya thread cek tidak dibunuh
 *   sistem sebelum selesai saat aplikasi di latar belakang.
 */
public final class UpdateChecker {

    public interface Callback {
        /** Dipanggil di main thread bila ada versi lebih baru di server. */
        void onUpdateAvailable(String version, int versionCode,
                               String downloadUrl, boolean notificationShown);
    }

    private static final String VERSION_URL =
            "https://raw.githubusercontent.com/triinwan69-cmyk/CilGo/main/version.json";
    private static final String FALLBACK_DOWNLOAD_URL =
            "https://github.com/triinwan69-cmyk/CilGo/releases/download/apk-latest/CilGo.apk";
    // Channel BARU: importance channel lama (cilgo_update, DEFAULT) tidak
    // bisa dinaikkan programatis setelah dibuat, jadi pakai id baru HIGH.
    private static final String CHANNEL_ID = "cilgo_update_v2";
    private static final int NOTIFICATION_ID = 1701;
    private static final int ALARM_REQUEST_CODE = 1702;
    private static final long FIRST_CHECK_DELAY_MS = 30L * 60L * 1000L;
    private static final long CHECK_INTERVAL_MS = 3L * 60L * 60L * 1000L;
    // Notifikasi latar belakang untuk versi yang sama diulang paling cepat
    // 6 jam sekali; pemeriksaan saat aplikasi dibuka selalu menampilkan
    // (mengganti) notifikasi supaya pelanggan pasti melihatnya.
    private static final long RENOTIFY_AFTER_MS = 6L * 60L * 60L * 1000L;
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
            long firstTrigger = SystemClock.elapsedRealtime() + FIRST_CHECK_DELAY_MS;
            alarmManager.setInexactRepeating(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    firstTrigger,
                    CHECK_INTERVAL_MS,
                    pendingIntent);
        } catch (Exception ignored) {
            // Penjadwalan gagal tidak boleh mengganggu aplikasi.
        }
    }

    /** Cek update di latar belakang (alarm/boot). */
    public static void checkAsync(Context context) {
        checkAsync(context, false, null, null);
    }

    /** Cek update saat aplikasi di depan; notifikasi selalu ditampilkan. */
    public static void checkFromForeground(Context context, Callback callback) {
        checkAsync(context, true, callback, null);
    }

    /**
     * @param foreground true bila aplikasi sedang dibuka pengguna: notifikasi
     *                   status bar selalu dipasang ulang (tidak ditahan
     *                   throttle) dan callback dipanggil.
     * @param onDone     dijalankan setelah cek selesai (untuk goAsync()).
     */
    public static void checkAsync(final Context context, final boolean foreground,
                                  final Callback callback, final Runnable onDone) {
        final Context appContext = context.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    checkNow(appContext, foreground, callback);
                } finally {
                    if (onDone != null) {
                        onDone.run();
                    }
                }
            }
        }, "cilgo-update-check").start();
    }

    /** Cek sinkron untuk WorkManager (sudah di thread latar). */
    public static void checkNowBlocking(Context context) {
        checkNow(context, false, null);
    }

    private static void checkNow(Context context, boolean foreground,
                                 final Callback callback) {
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

            final int serverCode = parseIntField(json, "versionCode", -1);
            if (serverCode <= currentVersionCode(context)) {
                return;
            }
            String parsedVersion = parseStringField(json, "version");
            if (parsedVersion == null || parsedVersion.trim().isEmpty()) {
                parsedVersion = String.valueOf(serverCode);
            }
            final String serverVersion = parsedVersion.trim();
            String parsedUrl = parseStringField(json, "downloadUrl");
            if (parsedUrl == null
                    || !parsedUrl.startsWith("https://github.com/triinwan69-cmyk/CilGo/")) {
                parsedUrl = FALLBACK_DOWNLOAD_URL;
            }
            final String downloadUrl = parsedUrl;

            boolean shown = false;
            if (notificationsAllowed(context)) {
                SharedPreferences prefs =
                        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                int lastCode = prefs.getInt(PREF_LAST_CODE, -1);
                long lastTime = prefs.getLong(PREF_LAST_TIME, 0L);
                long now = System.currentTimeMillis();
                boolean throttled = !foreground
                        && serverCode == lastCode
                        && now - lastTime < RENOTIFY_AFTER_MS;
                if (!throttled) {
                    shown = showUpdateNotification(context, serverVersion, downloadUrl);
                    if (shown) {
                        // Catat HANYA setelah notifikasi benar-benar terpasang.
                        prefs.edit()
                                .putInt(PREF_LAST_CODE, serverCode)
                                .putLong(PREF_LAST_TIME, now)
                                .apply();
                    }
                } else {
                    shown = true; // notifikasi versi ini masih aktif
                }
            }
            final boolean notificationShown = shown;
            if (callback != null) {
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override
                    public void run() {
                        callback.onUpdateAvailable(serverVersion, serverCode,
                                downloadUrl, notificationShown);
                    }
                });
            }
        } catch (Exception ignored) {
            // Tanpa internet / server tidak terjangkau: diam saja,
            // aplikasi tetap bisa dipakai seperti biasa.
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /** True bila notifikasi GoCil benar-benar boleh tampil di status bar. */
    public static boolean notificationsAllowed(Context context) {
        try {
            NotificationManager manager = (NotificationManager)
                    context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null || !manager.areNotificationsEnabled()) {
                return false;
            }
            if (Build.VERSION.SDK_INT >= 33
                    && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                            != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
            return true;
        } catch (Exception e) {
            return false;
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

    private static boolean showUpdateNotification(
            Context context, String version, String downloadUrl) {
        try {
            NotificationManager manager =
                    (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null) {
                return false;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationChannel channel = new NotificationChannel(
                        CHANNEL_ID,
                        Lang.tr(context, "Update GoCil", "GoCil Update", "Update GoCil"),
                        NotificationManager.IMPORTANCE_HIGH);
                channel.setDescription(Lang.tr(context,
                        "Notifikasi bila ada update aplikasi GoCil",
                        "Notifications when a GoCil app update is available",
                        "Notifikasi upami aya update aplikasi GoCil"));
                channel.setShowBadge(true);
                channel.enableLights(true);
                manager.createNotificationChannel(channel);
            }

            Intent openDownload = new Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl));
            openDownload.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent contentIntent = PendingIntent.getActivity(
                    context,
                    NOTIFICATION_ID,
                    openDownload,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

            String title = Lang.tr(context,
                    "Update GoCil v" + version + " tersedia",
                    "GoCil v" + version + " update available",
                    "Update GoCil v" + version + " sayogi");
            String text = Lang.tr(context,
                    "Ketuk untuk download dan install update GoCil terbaru.",
                    "Tap to download and install the latest GoCil update.",
                    "Toel pikeun ngunduh sareng masang update GoCil panganyarna.");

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
                    .setCategory(Notification.CATEGORY_RECOMMENDATION)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setNumber(1)
                    .setAutoCancel(true)
                    .build();
            // Prioritas tinggi untuk Android lama (sebelum channel).
            notification.priority = Notification.PRIORITY_HIGH;
            notification.defaults |= Notification.DEFAULT_SOUND
                    | Notification.DEFAULT_VIBRATE;
            manager.notify(NOTIFICATION_ID, notification);
            return true;
        } catch (Exception e) {
            return false;
        }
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
