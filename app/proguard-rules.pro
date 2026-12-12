# GoCil: keep WebView/activity entry points, obfuscate the rest.
-keep class com.cilgo.app.MainActivity { *; }
-keep class com.cilgo.app.UpdateReceiver { *; }
-keep class com.cilgo.app.UpdateWorker { *; }
-dontwarn androidx.work.**
