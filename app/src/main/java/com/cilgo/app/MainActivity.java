package com.cilgo.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.provider.Settings;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.webkit.GeolocationPermissions;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.JavascriptInterface;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;

public class MainActivity extends Activity {

    private WebView webView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!isOfficialSignature()) {
            new AlertDialog.Builder(this)
                    .setTitle(Lang.tr(this, "GoCil tidak resmi", "Unofficial GoCil", "GoCil teu resmi"))
                    .setMessage(Lang.tr(this,
                            "APK ini bukan GoCil resmi atau sudah dimodifikasi. Demi keamanan, aplikasi ditutup. Install hanya GoCil resmi dari pemilik.",
                            "This APK is not the official GoCil or has been modified. For security, the app will close. Install only the official GoCil from the owner.",
                            "APK ieu sanés GoCil resmi atanapi parantos dimodifikasi. Demi kaamanan, aplikasi ditutup. Pasang ngan GoCil resmi ti pamilik."))
                    .setCancelable(false)
                    .setPositiveButton(Lang.tr(this, "Tutup", "Close", "Tutup"), (d, w) -> finish())
                    .show();
            return;
        }

        // Simple & smooth: open straight to CilGo, no splash, no login,
        // and no permission popup until the user actually taps GPS.
        webView = new WebView(this);
        webView.setOverScrollMode(WebView.OVER_SCROLL_NEVER);
        webView.setVerticalScrollBarEnabled(false);
        webView.setHorizontalScrollBarEnabled(false);
        setContentView(webView);
        webView.addJavascriptInterface(new OrderStatusBridge(), "GoCilAndroid");

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setGeolocationEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setAllowContentAccess(false);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setBuiltInZoomControls(false);
        settings.setSupportZoom(false);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setSupportMultipleWindows(true);

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                        && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(new String[]{
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                    }, 1001);
                }
                callback.invoke(origin, true, false);
            }

            // Link target="_blank" (mis. badge Tamcil ke Google Maps rute
            // motor) dibuka di aplikasi luar, bukan jendela kosong WebView.
            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog,
                    boolean isUserGesture, android.os.Message resultMsg) {
                WebView temp = new WebView(MainActivity.this);
                temp.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView v,
                            WebResourceRequest request) {
                        handleUrl(request.getUrl());
                        return true;
                    }
                    @SuppressWarnings("deprecation")
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView v, String url) {
                        handleUrl(Uri.parse(url));
                        return true;
                    }
                });
                WebView.WebViewTransport transport =
                        (WebView.WebViewTransport) resultMsg.obj;
                transport.setWebView(temp);
                resultMsg.sendToTarget();
                return true;
            }
        });

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return handleUrl(request.getUrl());
            }

            @SuppressWarnings("deprecation")
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handleUrl(Uri.parse(url));
            }
        });

        // Bila dibuka dari link email Supabase (cilgo://auth-callback),
        // teruskan tokennya ke halaman web sebagai hash URL supaya form
        // password baru / sesi login bisa memprosesnya.
        webView.loadUrl(authCallbackUrl(getIntent()));

        // Notifikasi update di status bar HP: minta izin notifikasi
        // (Android 13+), jadwalkan cek berkala, dan cek sekali sekarang.
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(
                    new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1002);
        }
        UpdateChecker.schedulePeriodicCheck(this);
        UpdateWorker.schedule(this);
        // Cek update + notifikasi status bar juga dijalankan di onResume,
        // jadi membuka GoCil dari recent apps tetap memicu pemeriksaan.
    }


    private class OrderStatusBridge {
        @JavascriptInterface
        public void setLanguage(String lang) {
            Lang.set(MainActivity.this, lang);
        }

        @JavascriptInterface
        public void notifyOrderStatus(String title, String body) {
            runOnUiThread(() -> showOrderStatusNotification(title, body));
        }
    }

    private void showOrderStatusNotification(String title, String body) {
        try {
            if (Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                            != PackageManager.PERMISSION_GRANTED) return;
            NotificationManager manager = (NotificationManager)
                    getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null || !manager.areNotificationsEnabled()) return;
            String channelId = "gocil_order_status";
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel channel = new NotificationChannel(
                        channelId,
                        Lang.tr(this, "Status Order GoCil", "GoCil Order Status", "Status Order GoCil"),
                        NotificationManager.IMPORTANCE_HIGH);
                channel.setDescription(Lang.tr(this,
                        "Order diterima, driver berangkat, tiba, selesai, atau dibatalkan",
                        "Order accepted, driver on the way, arrived, completed, or cancelled",
                        "Order katampi, driver indit, nepi, réngsé, atanapi dibatalkeun"));
                manager.createNotificationChannel(channel);
            }
            Intent intent = new Intent(this, MainActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
            PendingIntent pending = PendingIntent.getActivity(this, 4202, intent, flags);
            Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(this, channelId)
                    : new Notification.Builder(this);
            Notification notification = builder
                    .setSmallIcon(R.drawable.ic_stat_cilgo)
                    .setContentTitle(title == null ? "GoCil" : title)
                    .setContentText(body == null ? "" : body)
                    .setStyle(new Notification.BigTextStyle().bigText(body == null ? "" : body))
                    .setContentIntent(pending)
                    .setAutoCancel(true)
                    .build();
            notification.defaults |= Notification.DEFAULT_SOUND | Notification.DEFAULT_VIBRATE;
            manager.notify(4202, notification);
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String url = authCallbackUrl(intent);
        if (webView != null && url.contains("#")) {
            webView.loadUrl(url);
        }
    }

    /**
     * Ubah deep link cilgo://auth-callback#access_token=...&type=recovery
     * menjadi file:///android_asset/index.html#access_token=...&type=recovery
     * Hanya parameter auth yang dikenal yang diteruskan, dan nilainya
     * di-encode ulang. Token tidak pernah ditulis ke log.
     */
    private String authCallbackUrl(Intent intent) {
        String base = "file:///android_asset/index.html";
        if (intent == null || intent.getData() == null) {
            return base;
        }
        Uri data = intent.getData();
        if (!"cilgo".equalsIgnoreCase(data.getScheme())
                || !"auth-callback".equalsIgnoreCase(data.getHost())) {
            return base;
        }
        String[] allowed = {
                "access_token", "refresh_token", "expires_at", "expires_in",
                "token_type", "type", "error", "error_code", "error_description",
                "code", "token_hash"
        };
        java.util.Map<String, String> params = new java.util.LinkedHashMap<>();
        // Parameter bisa datang di query (?...) atau fragment (#...).
        for (String key : allowed) {
            String value = data.getQueryParameter(key);
            if (value != null) {
                params.put(key, value);
            }
        }
        String fragment = data.getFragment();
        if (fragment != null) {
            for (String pair : fragment.split("&")) {
                int eq = pair.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String key = Uri.decode(pair.substring(0, eq));
                for (String allowedKey : allowed) {
                    if (allowedKey.equals(key)) {
                        params.put(key, Uri.decode(pair.substring(eq + 1)));
                    }
                }
            }
        }
        if (params.isEmpty()) {
            return base;
        }
        // Query penanda waktu memaksa WebView me-reload halaman. Tanpa ini,
        // bila CilGo sudah berjalan, loadUrl dengan URL sama yang hanya
        // hash-nya berubah tidak menjalankan ulang JavaScript, sehingga
        // token reset password tidak pernah diproses dan pengguna hanya
        // kembali ke form Masuk lama.
        StringBuilder url = new StringBuilder(base)
                .append("?authcb=").append(System.currentTimeMillis())
                .append('#');
        boolean first = true;
        for (java.util.Map.Entry<String, String> entry : params.entrySet()) {
            if (!first) {
                url.append('&');
            }
            first = false;
            url.append(Uri.encode(entry.getKey()))
                    .append('=')
                    .append(Uri.encode(entry.getValue()));
        }
        return url.toString();
    }

    // Cek tanda tangan resmi GoCil. APK modifikasi harus ditandatangani
    // ulang dengan kunci lain, jadi fingerprint-nya berbeda dan ditolak.
    private boolean isOfficialSignature() {
        try {
            android.content.pm.PackageInfo info;
            if (Build.VERSION.SDK_INT >= 28) {
                info = getPackageManager().getPackageInfo(getPackageName(),
                        PackageManager.GET_SIGNING_CERTIFICATES);
                android.content.pm.Signature[] sigs =
                        info.signingInfo.getApkContentsSigners();
                for (android.content.pm.Signature sig : sigs) {
                    if (sha256(sig.toByteArray()).equals(OFFICIAL_SHA256)) return true;
                }
                return false;
            } else {
                info = getPackageManager().getPackageInfo(getPackageName(),
                        PackageManager.GET_SIGNATURES);
                for (android.content.pm.Signature sig : info.signatures) {
                    if (sha256(sig.toByteArray()).equals(OFFICIAL_SHA256)) return true;
                }
                return false;
            }
        } catch (Exception e) {
            return false;
        }
    }
    private static String sha256(byte[] data) throws Exception {
        byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(data);
        StringBuilder sb = new StringBuilder();
        for (byte b : digest) sb.append(String.format("%02x", b));
        return sb.toString();
    }
    private static final String OFFICIAL_SHA256 =
            "5b241960d9fdcf345fb4620120077d570c3cdbdf5af4468cf57971c9d2885454";

    private long lastForegroundCheckMs = 0L;
    private int updateDialogShownForCode = -1;

    @Override
    protected void onResume() {
        super.onResume();
        long now = System.currentTimeMillis();
        if (now - lastForegroundCheckMs < 60_000L) {
            return;
        }
        lastForegroundCheckMs = now;
        checkUpdateFromForeground();
    }

    private void checkUpdateFromForeground() {
        UpdateChecker.checkFromForeground(this, new UpdateChecker.Callback() {
            @Override
            public void onUpdateAvailable(final String version, final int versionCode,
                                          final String downloadUrl,
                                          boolean notificationShown) {
                // Notifikasi status bar sudah tampil: cukup, jangan ganggu.
                // Bila izin notifikasi mati, beri tanda yang terlihat di
                // aplikasi plus jalan ke Pengaturan / download langsung.
                if (notificationShown || isFinishing()) {
                    return;
                }
                if (updateDialogShownForCode == versionCode) {
                    return;
                }
                updateDialogShownForCode = versionCode;
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle(Lang.tr(MainActivity.this,
                                "Update GoCil v" + version + " tersedia",
                                "GoCil v" + version + " update available",
                                "Update GoCil v" + version + " sayogi"))
                        .setMessage(Lang.tr(MainActivity.this,
                                "Ada update GoCil terbaru. Izinkan notifikasi GoCil supaya pemberitahuan update muncul di status bar HP, atau download update-nya sekarang.",
                                "A new GoCil update is available. Allow GoCil notifications so update alerts appear in your phone status bar, or download the update now.",
                                "Aya update GoCil panganyarna. Izinkeun notifikasi GoCil supados bewara update muncul di status bar HP, atanapi unduh update-na ayeuna."))
                        .setPositiveButton(Lang.tr(MainActivity.this,
                                "Download Update", "Download Update", "Unduh Update"),
                                new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface dialog, int which) {
                                        try {
                                            startActivity(new Intent(
                                                    Intent.ACTION_VIEW,
                                                    Uri.parse(downloadUrl)));
                                        } catch (Exception ignored) {
                                        }
                                    }
                                })
                        .setNeutralButton(Lang.tr(MainActivity.this, "Izinkan Notifikasi", "Allow Notifications", "Izinkeun Notifikasi"),
                                new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface dialog, int which) {
                                        openNotificationSettings();
                                    }
                                })
                        .setNegativeButton(Lang.tr(MainActivity.this, "Nanti Saja", "Later", "Engké Waé"), null)
                        .show();
            }
        });
    }

    private void openNotificationSettings() {
        try {
            Intent intent;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                intent.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
            } else {
                intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                intent.setData(Uri.parse("package:" + getPackageName()));
            }
            startActivity(intent);
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 1002) {
            // Izin baru saja dijawab: cek ulang segera. Bila diizinkan,
            // notifikasi update langsung dipasang ke status bar; bila
            // ditolak, dialog update di atas yang memberi tanda terlihat.
            lastForegroundCheckMs = 0L;
            checkUpdateFromForeground();
        }
    }

    private boolean handleUrl(Uri uri) {
        if (uri == null) {
            return false;
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase();

        if (scheme.equals("cilgo") && host.equals("auth-callback")) {
            Intent intent = new Intent(Intent.ACTION_VIEW, uri);
            webView.loadUrl(authCallbackUrl(intent));
            return true;
        }

        boolean external = scheme.equals("tel")
                || scheme.equals("sms")
                || scheme.equals("mailto")
                || scheme.equals("geo")
                || scheme.equals("intent")
                || scheme.equals("whatsapp")
                || host.equals("wa.me")
                || host.endsWith(".whatsapp.com")
                || host.equals("api.whatsapp.com")
                || host.equals("maps.google.com")
                || host.equals("www.google.com") && uri.getPath() != null && uri.getPath().startsWith("/maps")
                || host.equals("maps.app.goo.gl")
                || host.equals("share.google")
                || host.equals("goo.gl")
                || host.equals("github.com") && uri.getPath() != null && uri.getPath().contains("/releases/");

        if (!external) {
            return false;
        }
        try {
            Intent intent;
            if (scheme.equals("intent")) {
                intent = Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME);
            } else {
                intent = new Intent(Intent.ACTION_VIEW, uri);
            }
            startActivity(intent);
        } catch (Exception ignored) {
            // If no external app can handle it, stay in CilGo.
        }
        return true;
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }
}
