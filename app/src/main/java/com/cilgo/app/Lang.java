package com.cilgo.app;

import android.content.Context;

/* Bahasa aplikasi (Indonesia / English / Basa Sunda) dipilih di menu
   Lainnya pada halaman web, disimpan lewat bridge setLanguage, lalu
   dipakai teks native: dialog, channel, dan notifikasi update. */
final class Lang {
    private Lang() {}

    static String get(Context context) {
        try {
            String lang = context.getSharedPreferences("gocil", Context.MODE_PRIVATE)
                    .getString("lang", "id");
            if ("en".equals(lang) || "su".equals(lang)) return lang;
        } catch (Exception ignored) {
        }
        return "id";
    }

    static void set(Context context, String lang) {
        try {
            if (!"en".equals(lang) && !"su".equals(lang)) lang = "id";
            context.getSharedPreferences("gocil", Context.MODE_PRIVATE)
                    .edit().putString("lang", lang).apply();
        } catch (Exception ignored) {
        }
    }

    static String tr(Context context, String id, String en, String su) {
        String lang = get(context);
        if ("en".equals(lang)) return en;
        if ("su".equals(lang)) return su;
        return id;
    }
}
