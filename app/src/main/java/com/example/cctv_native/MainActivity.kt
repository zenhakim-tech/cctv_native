package com.example.cctv_native

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.io.BufferedInputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private val TAG = "CCTVNative"

    // ── Views ──────────────────────────────────────────
    private lateinit var backButton: ImageButton
    private lateinit var modeTitle: TextView
    private lateinit var liveBadge: TextView
    private lateinit var previewView: PreviewView
    private lateinit var viewerImageView: ImageView
    private lateinit var noStreamPlaceholder: View
    private lateinit var hostCard: View
    private lateinit var viewerCard: View
    private lateinit var hostIpText: TextView
    private lateinit var hostTokenText: TextView
    private lateinit var hostStatusText: TextView
    private lateinit var viewerHostIpInput: EditText
    private lateinit var viewerHostPortInput: EditText
    private lateinit var viewerTokenInput: EditText
    private lateinit var scanHostsButton: Button
    private lateinit var connectHostButton: Button
    private lateinit var scanResultText: TextView
    private lateinit var viewerStatusText: TextView
    private lateinit var hostListView: ListView
    private lateinit var startCameraButton: Button
    private lateinit var stopCameraButton: Button
    private lateinit var recordButton: Button

    // ── Mode / network ─────────────────────────────────
    private var currentMode: String = MODE_VIEWER
    private var currentNetwork: String = CameraStreamService.NETWORK_WIFI
    private var relayServerUrl: String = ""

    // ── HOST: Service binding ──────────────────────────
    private var streamService: CameraStreamService? = null
    private var serviceBound = false

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            streamService = (service as CameraStreamService.StreamBinder).getService()
            serviceBound = true
            onServiceReady()
        }
        override fun onServiceDisconnected(name: ComponentName) {
            streamService = null
            serviceBound = false
        }
    }

    // ── VIEWER: State ──────────────────────────────────
    private var isViewerConnected = false
    private val discoveredHosts = mutableListOf<String>()
    private lateinit var hostAdapter: ArrayAdapter<String>
    private var framePollThread: Thread? = null
    @Volatile private var pollingActive = false

    // ── Permission launcher ────────────────────────────
    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val cameraOk = permissions[Manifest.permission.CAMERA] == true
        if (!cameraOk) {
            Toast.makeText(this, "Izin kamera diperlukan untuk mode host.", Toast.LENGTH_LONG).show()
        } else if (currentMode == MODE_HOST) {
            streamService?.startCamera()
        }
    }

    // ── Lifecycle ──────────────────────────────────────
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            setContentView(R.layout.activity_main)
        } catch (e: Exception) {
            Log.e(TAG, "setContentView failed", e)
            Toast.makeText(this, "Layout error: ${e.message}", Toast.LENGTH_LONG).show()
            finish(); return
        }

        currentMode    = intent.getStringExtra(EXTRA_MODE) ?: MODE_VIEWER
        currentNetwork = intent.getStringExtra(CameraStreamService.EXTRA_NETWORK)    ?: CameraStreamService.NETWORK_WIFI
        relayServerUrl = intent.getStringExtra(CameraStreamService.EXTRA_SERVER_URL) ?: ""

        try {
            bindViews()
        } catch (e: Exception) {
            Log.e(TAG, "bindViews failed", e)
            Toast.makeText(this, "View error: ${e.message}", Toast.LENGTH_LONG).show()
            finish(); return
        }

        viewerHostPortInput.setText("8080")
        hostAdapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, discoveredHosts)
        hostListView.adapter = hostAdapter

        backButton.setOnClickListener {
            if (currentMode == MODE_HOST) stopHostService()
            stopFramePolling()
            finish()
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        }

        requestPermissionsIfNeeded()
        configureUIForMode()
    }

    override fun onStart() {
        super.onStart()
        // Re-bind to running service when returning to foreground
        if (currentMode == MODE_HOST && !serviceBound) {
            bindService(
                Intent(this, CameraStreamService::class.java),
                serviceConnection,
                Context.BIND_AUTO_CREATE
            )
        }
    }

    override fun onStop() {
        super.onStop()
        if (currentMode == MODE_HOST && serviceBound) {
            // Disconnect preview surface — camera keeps running in service
            streamService?.apply {
                setPreviewView(null)
                onStatusChanged   = null
                onRecordingChanged = null
            }
            unbindService(serviceConnection)
            serviceBound = false
            streamService = null
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        stopFramePolling()
    }

    // ── View binding ───────────────────────────────────
    private fun bindViews() {
        backButton          = findViewById(R.id.backButton)
        modeTitle           = findViewById(R.id.modeTitle)
        liveBadge           = findViewById(R.id.liveBadge)
        previewView         = findViewById(R.id.previewView)
        viewerImageView     = findViewById(R.id.viewerImageView)
        noStreamPlaceholder = findViewById(R.id.noStreamPlaceholder)
        hostCard            = findViewById(R.id.hostCard)
        viewerCard          = findViewById(R.id.viewerCard)
        hostIpText          = findViewById(R.id.hostIpText)
        hostTokenText       = findViewById(R.id.hostTokenText)
        hostStatusText      = findViewById(R.id.hostStatusText)
        viewerHostIpInput   = findViewById(R.id.viewerHostIpInput)
        viewerHostPortInput = findViewById(R.id.viewerHostPortInput)
        viewerTokenInput    = findViewById(R.id.viewerTokenInput)
        scanHostsButton     = findViewById(R.id.scanHostsButton)
        connectHostButton   = findViewById(R.id.connectHostButton)
        scanResultText      = findViewById(R.id.scanResultText)
        viewerStatusText    = findViewById(R.id.viewerStatusText)
        hostListView        = findViewById(R.id.hostListView)
        startCameraButton   = findViewById(R.id.startCameraButton)
        stopCameraButton    = findViewById(R.id.stopCameraButton)
        recordButton        = findViewById(R.id.recordButton)
    }

    // ── Mode configuration ─────────────────────────────
    private fun configureUIForMode() {
        if (currentMode == MODE_HOST) {
            hostCard.visibility            = View.VISIBLE
            viewerCard.visibility          = View.GONE
            previewView.visibility         = View.VISIBLE
            viewerImageView.visibility     = View.GONE
            noStreamPlaceholder.visibility = View.GONE
            modeTitle.text = getString(R.string.mode_host)
            hostStatusText.text = "Memulai layanan streaming…"
            hostIpText.text    = "…"
            hostTokenText.text = "…"

            // Start the foreground service with network mode — stays alive in background
            val svcIntent = Intent(this, CameraStreamService::class.java)
                .putExtra(CameraStreamService.EXTRA_NETWORK,    currentNetwork)
                .putExtra(CameraStreamService.EXTRA_SERVER_URL, relayServerUrl)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                startForegroundService(svcIntent)
            else
                startService(svcIntent)
            // Binding is handled in onStart()

            startCameraButton.setOnClickListener { streamService?.startCamera() }
            stopCameraButton.setOnClickListener {
                streamService?.stopCamera()
                liveBadge.visibility = View.GONE
            }
            recordButton.setOnClickListener {
                if (streamService?.isRecording() == true) streamService?.stopRecording()
                else streamService?.startRecording()
            }

        } else {
            // ── VIEWER mode ────────────────────────────
            hostCard.visibility            = View.GONE
            viewerCard.visibility          = View.VISIBLE
            previewView.visibility         = View.GONE
            viewerImageView.visibility     = View.GONE
            noStreamPlaceholder.visibility = View.VISIBLE
            liveBadge.visibility           = View.GONE
            modeTitle.text = getString(R.string.mode_viewer)

            connectHostButton.setOnClickListener {
                if (isViewerConnected) disconnectFromHost() else connectToSelectedHost()
            }

            if (currentNetwork == CameraStreamService.NETWORK_ONLINE) {
                // Online mode: hide WiFi-specific UI, pre-fill relay URL
                scanHostsButton.visibility = View.GONE
                hostListView.visibility    = View.GONE
                // Hide the port TextInputLayout (parent of parent of EditText)
                (viewerHostPortInput.parent?.parent as? View)?.visibility = View.GONE
                viewerHostIpInput.setText(relayServerUrl)
                viewerHostIpInput.hint = "URL Server Relay"
                scanResultText.text = "Mode Online — relay server aktif"
            } else {
                // WiFi mode: show scan, host list, port input
                scanHostsButton.setOnClickListener { scanForHosts() }
                hostListView.setOnItemClickListener { _, _, pos, _ ->
                    viewerHostIpInput.setText(discoveredHosts[pos])
                    scanResultText.text = "Host terpilih: ${discoveredHosts[pos]}"
                }
                scanForHosts()
            }
        }
    }

    // ── Called once service is bound ───────────────────
    private fun onServiceReady() {
        val svc = streamService ?: return

        if (currentNetwork == CameraStreamService.NETWORK_ONLINE) {
            // Show relay server URL (host pushes frames there)
            hostIpText.text    = relayServerUrl.ifEmpty { "-" }
            hostTokenText.text = svc.token
            hostStatusText.text = "Server online — mengirim ke relay"
            hostIpText.setOnClickListener    { copyToClipboard("Relay URL", relayServerUrl) }
            hostTokenText.setOnClickListener { copyToClipboard("Token", svc.token) }
        } else {
            // Show local IP
            hostIpText.text    = svc.ipAddress ?: "-"
            hostTokenText.text = svc.token
            hostStatusText.text = "Server aktif"
            hostIpText.setOnClickListener    { copyToClipboard("IP", svc.ipAddress ?: "") }
            hostTokenText.setOnClickListener { copyToClipboard("Token", svc.token) }
        }

        svc.setPreviewView(previewView)

        svc.onStatusChanged = { msg ->
            runOnUiThread {
                hostStatusText.text = msg
                liveBadge.visibility =
                    if (msg.contains("aktif", ignoreCase = true) ||
                        msg.contains("streaming", ignoreCase = true)) View.VISIBLE else View.GONE
            }
        }
        svc.onRecordingChanged = { isRec ->
            runOnUiThread {
                recordButton.text = getString(
                    if (isRec) R.string.stop_record else R.string.start_record
                )
            }
        }
    }

    // ── Stop service explicitly (back button) ──────────
    private fun stopHostService() {
        if (serviceBound) {
            unbindService(serviceConnection)
            serviceBound = false
            streamService = null
        }
        stopService(Intent(this, CameraStreamService::class.java))
    }

    // ── Permissions ────────────────────────────────────
    private fun requestPermissionsIfNeeded() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.CAMERA)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.RECORD_AUDIO)
        if (needed.isNotEmpty()) permissionLauncher.launch(needed.toTypedArray())
    }

    // ── VIEWER: Scan (WiFi mode only) ──────────────────
    private fun scanForHosts() {
        scanResultText.text = getString(R.string.viewer_scanning)
        discoveredHosts.clear()
        hostAdapter.notifyDataSetChanged()

        Thread {
            try {
                DatagramSocket().use { socket ->
                    socket.broadcast = true
                    socket.soTimeout = 2500
                    val req = CameraStreamService.DISCOVERY_REQUEST.toByteArray()
                    socket.send(DatagramPacket(req, req.size,
                        InetAddress.getByName("255.255.255.255"),
                        CameraStreamService.DISCOVERY_PORT))
                    val buf = ByteArray(256)
                    val deadline = System.currentTimeMillis() + 2500L
                    while (System.currentTimeMillis() < deadline) {
                        try {
                            val resp = DatagramPacket(buf, buf.size)
                            socket.receive(resp)
                            val msg = String(resp.data, 0, resp.length).trim()
                            if (msg.startsWith(CameraStreamService.DISCOVERY_RESPONSE_PREFIX))
                                addDiscoveredHost(msg.removePrefix(CameraStreamService.DISCOVERY_RESPONSE_PREFIX))
                        } catch (e: IOException) {}
                    }
                }
            } catch (e: Exception) { Log.e(TAG, "Scan error", e) }
            runOnUiThread {
                scanResultText.text = if (discoveredHosts.isEmpty())
                    getString(R.string.viewer_no_host)
                else "${getString(R.string.viewer_host_found)}: ${discoveredHosts.size}"
            }
        }.also { it.isDaemon = true; it.start() }
    }

    @Synchronized
    private fun addDiscoveredHost(ip: String) {
        if (!discoveredHosts.contains(ip)) {
            discoveredHosts.add(ip)
            runOnUiThread { hostAdapter.notifyDataSetChanged() }
        }
    }

    // ── VIEWER: Connect / Disconnect ───────────────────
    private fun connectToSelectedHost() {
        val token = viewerTokenInput.text.toString().trim()
        if (token.isEmpty()) {
            Toast.makeText(this, "Masukkan token host.", Toast.LENGTH_SHORT).show(); return
        }

        val streamUrl: String
        if (currentNetwork == CameraStreamService.NETWORK_ONLINE) {
            // Online mode: build URL from relay server URL
            val baseUrl = viewerHostIpInput.text.toString().trim()
                .ifEmpty { relayServerUrl }.trimEnd('/')
            if (baseUrl.isEmpty()) {
                Toast.makeText(this, "URL relay server tidak ditemukan.", Toast.LENGTH_SHORT).show()
                return
            }
            streamUrl = "$baseUrl/stream?token=$token"
            viewerStatusText.text = "Menghubungkan ke relay server…"
        } else {
            // WiFi mode: build URL from local IP + port
            val ip   = viewerHostIpInput.text.toString().trim()
            val port = viewerHostPortInput.text.toString().trim().ifEmpty { "8080" }
            if (ip.isEmpty()) {
                Toast.makeText(this, "Masukkan IP host.", Toast.LENGTH_SHORT).show(); return
            }
            streamUrl = "http://$ip:$port/stream?token=$token"
            viewerStatusText.text = "Menghubungkan ke $ip:$port…"
        }

        startFramePolling(streamUrl)
    }

    private fun disconnectFromHost() {
        stopFramePolling()
        isViewerConnected = false
        connectHostButton.text         = getString(R.string.btn_connect)
        viewerStatusText.text          = getString(R.string.status_waiting)
        viewerImageView.visibility     = View.GONE
        noStreamPlaceholder.visibility = View.VISIBLE
    }

    // ── VIEWER: MJPEG streaming ────────────────────────
    private fun startFramePolling(streamUrl: String) {
        stopFramePolling()
        pollingActive = true
        val displayHost = streamUrl.substringAfter("://").substringBefore("/")
        framePollThread = Thread {
            while (pollingActive) {
                var conn: HttpURLConnection? = null
                try {
                    conn = URL(streamUrl).openConnection() as HttpURLConnection
                    conn.connectTimeout = 5000
                    conn.readTimeout    = 30_000
                    if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                        runOnUiThread {
                            isViewerConnected = true
                            connectHostButton.text         = getString(R.string.btn_disconnect)
                            viewerImageView.visibility     = View.VISIBLE
                            noStreamPlaceholder.visibility = View.GONE
                            viewerStatusText.text          = "● Terhubung ke $displayHost"
                        }
                        parseMjpegStream(conn.inputStream)
                    } else {
                        runOnUiThread { viewerStatusText.text = "HTTP ${conn.responseCode}" }
                    }
                } catch (e: Exception) {
                    if (pollingActive)
                        runOnUiThread { viewerStatusText.text = "Menghubungkan ulang…" }
                } finally {
                    conn?.disconnect()
                }
                if (pollingActive) Thread.sleep(1500)
            }
        }.also { it.isDaemon = true; it.start() }
    }

    private fun parseMjpegStream(inputStream: java.io.InputStream) {
        val bis = BufferedInputStream(inputStream, 65_536)
        try {
            while (pollingActive) {
                var contentLength = -1
                var line = readHttpLine(bis) ?: break
                while (line.isNotEmpty()) {
                    if (line.lowercase(Locale.US).startsWith("content-length:"))
                        contentLength = line.substringAfter(":").trim().toIntOrNull() ?: -1
                    line = readHttpLine(bis) ?: break
                }
                if (contentLength > 0) {
                    val frame = ByteArray(contentLength)
                    var read = 0
                    while (read < contentLength) {
                        val n = bis.read(frame, read, contentLength - read)
                        if (n == -1) return
                        read += n
                    }
                    val bmp = BitmapFactory.decodeByteArray(frame, 0, frame.size)
                    if (bmp != null) runOnUiThread { viewerImageView.setImageBitmap(bmp) }
                }
            }
        } catch (e: Exception) { Log.e(TAG, "MJPEG parse: ${e.message}") }
    }

    private fun readHttpLine(stream: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = stream.read()
            if (b == -1) return null
            if (b == '\r'.code) {
                val next = stream.read()
                if (next == '\n'.code || next == -1) return sb.toString()
                sb.append(b.toChar()); sb.append(next.toChar())
            } else if (b == '\n'.code) {
                return sb.toString()
            } else sb.append(b.toChar())
        }
    }

    private fun stopFramePolling() {
        pollingActive = false
        framePollThread?.interrupt(); framePollThread = null
    }

    // ── Utilities ──────────────────────────────────────
    private fun copyToClipboard(label: String, text: String) {
        if (text.isEmpty() || text == "-" || text == "…") return
        val cb = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cb.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(this, "$label ${getString(R.string.copied)}", Toast.LENGTH_SHORT).show()
    }

    companion object {
        const val MODE_HOST        = "host"
        const val MODE_VIEWER      = "viewer"
        const val EXTRA_MODE       = "app_mode"
        // Same string keys as CameraStreamService — usable from any activity
        const val EXTRA_NETWORK    = CameraStreamService.EXTRA_NETWORK
        const val EXTRA_SERVER_URL = CameraStreamService.EXTRA_SERVER_URL
    }
}
