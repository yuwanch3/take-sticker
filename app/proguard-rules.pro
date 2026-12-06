# Keep JavaScript bridge methods even if minify is enabled later.
-keepclassmembers class com.takesticker.web.StickerBridge {
    public *;
}
