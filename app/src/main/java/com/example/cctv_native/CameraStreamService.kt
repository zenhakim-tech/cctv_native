package com.example.cctv_native

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

class CameraStreamService : Service(), LifecycleOwner {

    // ── Lifecycle (for CameraX) ────────────────────────
    private val lifecycleRegistry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry

    // ── Binder ─────────────────────────────────────────
    inner class StreamBinder : Binder() {
        fun getService(): CameraStreamService = this@CameraStreamService
    }
    private val binder = StreamBinder()

    // ── Camera ─────────────────────────────────────────
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private var cameraProvider: ProcessCameraProvider? = null
    private var previewUseCase: Preview? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null

    // ── Stream state ───────────────────────────────────
    @Volatile var latestFrame: ByteArray? = null
    var ipAddress: String? = null
        private set
    var token: String = ""
        private set

    // ── Network mode ───────────────────────────────────
    var networkMode: String = NETWORK_WIFI
        private set
    var relayServerUrl: String = ""
        private set

    // ── Local WiFi servers ─────────────────────────────
    private var serverSocket: ServerSocket? = null
    private var serverThread: Thread? = null
    private var discoverySocket: DatagramSocket? = null
    private var discoveryThread: Thread? = null

    // ── Online frame uploader ──────────────────────────
    private var uploaderThread: Thread? = null
    @Volatile private var uploaderActive = false

    // ── Activity callbacks ─────────────────────────────
    var onStatusChanged: ((String) -> Unit)? = null
    var onRecordingChanged: ((Boolean) -> Unit)? = null

    // ──────────────────────────────────────────────────
    override fun onCreate() {
        super.onCreate()
        lifecycleRegistry.currentState = Lifecycle.State.CREATED

        ipAddress = getLocalIpAddress()
        token = UUID.randomUUID().toString().substring(0, 8).uppercase(Locale.US)

        createNotificationChannel()
        startForegroundCompat("Memulai server streaming…")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        networkMode    = intent?.getStringExtra(EXTRA_NETWORK)    ?: NETWORK_WIFI
        relayServerUrl = intent?.getStringExtra(EXTRA_SERVER_URL) ?: ""

        lifecycleRegistry.currentState = Lifecycle.State.STARTED
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED

        if (networkMode == NETWORK_WIFI) {
            startHttpServer()
            startDiscoveryServer()
        }
        // Online mode: frame uploader starts after camera is ready

        startCamera()
        return START_STICKY
    }

    override fun onBind(intent: Intent): IBinder = binder

    override fun onDestroy() {
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        stopHttpServer()
        stopDiscoveryServer()
        stopFrameUploader()
        cameraProvider?.unbindAll()
        cameraExecutor.shutdown()
        recording?.stop()
        super.onDestroy()
    }

    // ── Camera ─────────────────────────────────────────
    fun startCamera() {
        if (cameraProvider != null) return
        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED) {
            postStatus("Menunggu izin kamera…")
            return
        }
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            cameraProvider = future.get()
            bindCameraUseCases()
        }, ContextCompat.getMainExecutor(this))
    }

    private fun bindCameraUseCases() {
        val provider = cameraProvider ?: return
        provider.unbindAll()

        previewUseCase = Preview.Builder()
            .setTargetResolution(Size(640, 480))
            .build()

        val analysis = ImageAnalysis.Builder()
            .setTargetResolution(Size(640, 480))
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build().also { a ->
                a.setAnalyzer(cameraExecutor) { proxy ->
                    try {
                        val bmp = proxy.toBitmap()
                        val deg = proxy.imageInfo.rotationDegrees
                        val finalBmp = if (deg != 0) {
                            Bitmap.createBitmap(
                                bmp, 0, 0, bmp.width, bmp.height,
                                Matrix().apply { postRotate(deg.toFloat()) }, true
                            ).also { bmp.recycle() }
                        } else bmp
                        val out = ByteArrayOutputStream()
                        finalBmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
                        finalBmp.recycle()
                        latestFrame = out.toByteArray()
                    } catch (e: Exception) {
                        Log.e(TAG, "Frame error: ${e.message}")
                    } finally {
                        proxy.close()
                    }
                }
            }

        val recorder = Recorder.Builder()
            .setQualitySelector(QualitySelector.from(Quality.HD))
            .build()
        videoCapture = VideoCapture.withOutput(recorder)

        try {
            provider.bindToLifecycle(
                this, CameraSelector.DEFAULT_BACK_CAMERA,
                previewUseCase!!, analysis, videoCapture!!
            )
            if (networkMode == NETWORK_ONLINE) {
                startFrameUploader()
                postStatus("Streaming online ke: $relayServerUrl")
            } else {
                postStatus("Streaming aktif — $ipAddress:$HOST_PORT")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Camera bind failed: ${e.message}")
            postStatus("Gagal kamera: ${e.message}")
        }
    }

    fun stopCamera() {
        recording?.stop(); recording = null
        stopFrameUploader()
        cameraProvider?.unbindAll()
        cameraProvider = null
        previewUseCase = null
        videoCapture = null
        postStatus("Kamera dimatikan.")
    }

    /** Attach/detach live preview surface from Activity */
    fun setPreviewView(pv: PreviewView?) {
        previewUseCase?.setSurfaceProvider(pv?.surfaceProvider)
    }

    // ── Recording ──────────────────────────────────────
    fun startRecording() {
        val vc = videoCapture ?: return
        val name = SimpleDateFormat("yyyy-MM-dd-HH-mm-ss", Locale.US).format(Date())
        val cv = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "CCTV_$name.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/CCTVNative")
        }
        recording = vc.output.prepareRecording(this,
            MediaStoreOutputOptions.Builder(
                contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            ).setContentValues(cv).build()
        ).apply {
            if (ContextCompat.checkSelfPermission(
                    this@CameraStreamService, android.Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED) withAudioEnabled()
        }.start(ContextCompat.getMainExecutor(this)) { event ->
            when (event) {
                is VideoRecordEvent.Start    -> onRecordingChanged?.invoke(true)
                is VideoRecordEvent.Finalize -> { recording = null; onRecordingChanged?.invoke(false) }
                else -> {}
            }
        }
    }

    fun stopRecording() { recording?.stop() }
    fun isRecording()   = recording != null

    // ── Online: Frame uploader ─────────────────────────
    private fun startFrameUploader() {
        stopFrameUploader()
        uploaderActive = true
        val uploadUrl = "$relayServerUrl/push?token=$token"

        uploaderThread = Thread {
            Log.i(TAG, "Frame uploader started → $uploadUrl")
            var consecutiveErrors = 0

            while (uploaderActive && !Thread.currentThread().isInterrupted) {
                val frame = latestFrame
                if (frame == null) { Thread.sleep(40); continue }

                try {
                    val conn = URL(uploadUrl).openConnection() as HttpURLConnection
                    conn.requestMethod  = "POST"
                    conn.doOutput       = true
                    conn.connectTimeout = 4000
                    conn.readTimeout    = 4000
                    conn.setRequestProperty("Content-Type", "image/jpeg")
                    conn.setRequestProperty("Content-Length", frame.size.toString())
                    conn.outputStream.use { it.write(frame) }
                    val code = conn.responseCode
                    conn.disconnect()
                    if (code == 200) consecutiveErrors = 0
                    else Log.w(TAG, "Upload HTTP $code")
                } catch (e: Exception) {
                    consecutiveErrors++
                    if (consecutiveErrors == 3) {
                        postStatus("Upload gagal — cek koneksi internet")
                    }
                    Log.w(TAG, "Upload error: ${e.message}")
                    Thread.sleep(500)
                    continue
                }
                Thread.sleep(40) // ~25 fps
            }
            Log.i(TAG, "Frame uploader stopped")
        }.also { it.isDaemon = true; it.start() }
    }

    private fun stopFrameUploader() {
        uploaderActive = false
        uploaderThread?.interrupt()
        uploaderThread = null
    }

    // ── Local WiFi: HTTP Server ─────────────────────────
    private fun startHttpServer() {
        serverThread = Thread {
            try {
                ServerSocket(HOST_PORT).use { srv ->
                    serverSocket = srv
                    while (!Thread.currentThread().isInterrupted) {
                        try { handleConnection(srv.accept()) }
                        catch (e: SocketException) { break }
                    }
                }
            } catch (e: Exception) { Log.e(TAG, "HTTP server: ${e.message}") }
        }.also { it.isDaemon = true; it.start() }
    }

    private fun handleConnection(client: Socket) {
        Thread {
            client.use { sock ->
                try {
                    sock.soTimeout = 3000
                    val line = BufferedReader(InputStreamReader(sock.getInputStream()))
                        .readLine() ?: return@use
                    val parts = line.split(" ")
                    if (parts.size < 2) return@use
                    val path = parts[1]
                    val tkn  = if (path.contains("token="))
                        path.substringAfter("token=").substringBefore("&") else ""
                    when {
                        path.startsWith("/stream") -> {
                            if (tkn != token) writeText(sock, 401, "Unauthorized")
                            else streamMjpeg(sock)
                        }
                        path.startsWith("/frame") -> {
                            if (tkn != token) writeText(sock, 401, "Unauthorized")
                            else latestFrame?.let { writeJpeg(sock, it) }
                                ?: writeText(sock, 503, "Frame not ready")
                        }
                        else -> writeText(sock, 200, "CCTV Native OK")
                    }
                } catch (ignored: Exception) {}
            }
        }.also { it.isDaemon = true; it.start() }
    }

    private fun streamMjpeg(socket: Socket) {
        val boundary = "CCTVframe"
        val out = socket.getOutputStream()
        try {
            out.write(("HTTP/1.1 200 OK\r\nContent-Type: multipart/x-mixed-replace; boundary=$boundary\r\n" +
                "Cache-Control: no-cache, no-store\r\nPragma: no-cache\r\nConnection: keep-alive\r\n\r\n")
                .toByteArray())
            out.flush()
            while (!socket.isClosed && !Thread.currentThread().isInterrupted) {
                val frame = latestFrame ?: run { Thread.sleep(16); null } ?: continue
                out.write("--$boundary\r\nContent-Type: image/jpeg\r\nContent-Length: ${frame.size}\r\n\r\n".toByteArray())
                out.write(frame)
                out.write("\r\n".toByteArray())
                out.flush()
                Thread.sleep(33)
            }
        } catch (e: Exception) { /* client disconnected */ }
    }

    private fun writeText(socket: Socket, code: Int, body: String) {
        val b = body.toByteArray()
        socket.getOutputStream().apply {
            write("HTTP/1.1 $code\r\nContent-Type: text/plain\r\nContent-Length: ${b.size}\r\nConnection: close\r\n\r\n".toByteArray())
            write(b); flush()
        }
    }

    private fun writeJpeg(socket: Socket, img: ByteArray) {
        socket.getOutputStream().apply {
            write("HTTP/1.1 200 OK\r\nContent-Type: image/jpeg\r\nContent-Length: ${img.size}\r\nConnection: close\r\n\r\n".toByteArray())
            write(img); flush()
        }
    }

    private fun stopHttpServer() {
        serverThread?.interrupt(); serverSocket?.close()
        serverThread = null; serverSocket = null
    }

    // ── Local WiFi: UDP Discovery ──────────────────────
    private fun startDiscoveryServer() {
        discoveryThread = Thread {
            try {
                DatagramSocket(DISCOVERY_PORT).use { sock ->
                    discoverySocket = sock
                    val buf = ByteArray(256)
                    while (!Thread.currentThread().isInterrupted) {
                        val pkt = DatagramPacket(buf, buf.size)
                        try {
                            sock.receive(pkt)
                            if (String(pkt.data, 0, pkt.length).trim() == DISCOVERY_REQUEST) {
                                val ip = ipAddress ?: continue
                                val rep = "$DISCOVERY_RESPONSE_PREFIX$ip".toByteArray()
                                sock.send(DatagramPacket(rep, rep.size, pkt.address, pkt.port))
                            }
                        } catch (e: SocketException) { break }
                    }
                }
            } catch (e: Exception) { Log.e(TAG, "Discovery: ${e.message}") }
        }.also { it.isDaemon = true; it.start() }
    }

    private fun stopDiscoveryServer() {
        discoveryThread?.interrupt(); discoverySocket?.close()
        discoveryThread = null; discoverySocket = null
    }

    // ── Helpers ─────────────────────────────────────────
    private fun getLocalIpAddress(): String? = try {
        Collections.list(NetworkInterface.getNetworkInterfaces()).asSequence()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { Collections.list(it.inetAddresses).asSequence() }
            .filterIsInstance<Inet4Address>()
            .filterNot { it.isLoopbackAddress }
            .map { it.hostAddress }
            .firstOrNull()
    } catch (e: Exception) { null }

    private fun postStatus(msg: String) {
        updateNotification(msg)
        onStatusChanged?.invoke(msg)
    }

    // ── Notification ────────────────────────────────────
    private fun startForegroundCompat(detail: String) {
        val notif = buildNotification(detail)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID, "CCTV Stream", NotificationManager.IMPORTANCE_LOW
            ).apply { description = "CCTV Native sedang streaming"; setShowBadge(false) }
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
        }
    }

    private fun buildNotification(detail: String): Notification {
        val openPi = PendingIntent.getActivity(this, 0,
            Intent(this, ModeSelectionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stopPi = PendingIntent.getService(this, 1,
            Intent(this, CameraStreamService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val icon = if (networkMode == NETWORK_ONLINE)
            android.R.drawable.ic_dialog_map else android.R.drawable.ic_menu_camera
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("CCTV Native — ${if (networkMode == NETWORK_ONLINE) "Online" else "Host WiFi"}")
            .setContentText(detail)
            .setSmallIcon(icon)
            .setOngoing(true).setSilent(true)
            .setContentIntent(openPi)
            .addAction(android.R.drawable.ic_lock_power_off, "Stop Stream", stopPi)
            .build()
    }

    private fun updateNotification(detail: String) {
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
            .notify(NOTIF_ID, buildNotification(detail))
    }

    companion object {
        private const val TAG     = "CCTVService"
        const val HOST_PORT       = 8080
        const val DISCOVERY_PORT  = 9876
        const val DISCOVERY_REQUEST = "CCTV_DISCOVERY_REQUEST"
        const val DISCOVERY_RESPONSE_PREFIX = "CCTV_DISCOVERY_RESPONSE:"
        private const val CHANNEL_ID = "cctv_stream_ch"
        private const val NOTIF_ID   = 1001
        const val ACTION_STOP        = "com.example.cctv_native.STOP_STREAM"
        const val EXTRA_NETWORK      = "network_mode"
        const val EXTRA_SERVER_URL   = "server_url"
        const val NETWORK_WIFI       = "wifi"
        const val NETWORK_ONLINE     = "online"
    }
}
