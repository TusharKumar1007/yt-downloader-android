# Keep Chaquopy Python runtime classes
-keep class com.chaquo.python.** { *; }

# Keep Kotlin callback invoked from Python via Chaquopy reflection
-keep class com.dragon.downloader.bridge.ProgressBridgeCallback {
    public void onProgress(java.lang.String, long, long, java.lang.String);
}

# Keep FFmpegKit native JNI classes
-keep class com.arthenica.ffmpegkit.** { *; }
-dontwarn com.arthenica.ffmpegkit.**
