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

public class MainActivity extends Activity {

    private WebView webView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Simple & smooth: open straight to CilGo, no splash, no login,
        // and no permission popup until the user actually taps GPS.
        webView = new WebView(this);
        webView.setOverScrollMode(WebView.OVER_SCROLL_NEVER);
        webView.setVerticalScrollBarEnabled(false);
        webView.setHorizontalScrollBarEnabled(false);
        setContentView(webView);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setGeolocationEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setBuiltInZoomControls(false);
        settings.setSupportZoom(false);
        settings.setMediaPlaybackRequiresUserGesture(false);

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

        webView.loadUrl("file:///android_asset/index.html");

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
        // jadi membuka CilGo dari recent apps tetap memicu pemeriksaan.
    }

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
                        .setTitle("Update CilGo v" + version + " tersedia")
                        .setMessage("Ada update CilGo terbaru. Izinkan notifikasi "
                                + "CilGo supaya pemberitahuan update muncul di "
                                + "status bar HP, atau download update-nya "
                                + "sekarang.")
                        .setPositiveButton("Download Update",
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
                        .setNeutralButton("Izinkan Notifikasi",
                                new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface dialog, int which) {
                                        openNotificationSettings();
                                    }
                                })
                        .setNegativeButton("Nanti Saja", null)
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
