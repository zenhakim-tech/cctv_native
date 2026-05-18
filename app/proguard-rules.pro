# Add project-specific ProGuard rules here.
# Keep ExoPlayer RTSP and CameraX classes if needed.
-keepclassmembers class * {
    public void onEvent*(...);
}
