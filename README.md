# CCTV Native Android

A native Android CCTV application prototype with:
- RTSP / remote camera stream playback using ExoPlayer
- Local device camera preview using CameraX
- Local video recording to device storage

## Fitur
- Real-time local camera preview
- Rekam video kamera langsung ke folder `Movies/CCTVNative`
- Putar stream RTSP dengan URL

## Build dan install

1. Buka project di Android Studio.
2. Sinkronkan Gradle dan pastikan Android SDK sudah terpasang.
3. Jalankan `Build > Build Bundle(s) / APK(s) > Build APK(s)`.
4. Instal APK dari `app/build/outputs/apk/debug/app-debug.apk`.

Jika ingin lewat terminal (Android SDK dan Gradle tersedia):

```bash
cd cctv_native
gradle assembleDebug
```

atau

```bash
./gradlew assembleDebug
```

## Izin yang dibutuhkan
- `CAMERA`
- `RECORD_AUDIO`
- `READ_EXTERNAL_STORAGE` / `WRITE_EXTERNAL_STORAGE`

## Catatan
- Pastikan perangkat mendukung CameraX dan memiliki izin kamera serta audio.
- Untuk streaming RTSP, masukkan URL RTSP CCTV Anda di kolom atas lalu tekan `Start Stream`.
