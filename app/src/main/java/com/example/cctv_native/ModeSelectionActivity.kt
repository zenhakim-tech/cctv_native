package com.example.cctv_native

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

class ModeSelectionActivity : AppCompatActivity() {

    private lateinit var networkToggle: MaterialButtonToggleGroup
    private lateinit var serverUrlLayout: TextInputLayout
    private lateinit var serverUrlInput: TextInputEditText
    private lateinit var networkNote: android.widget.TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_mode_selection)

        val hostCard: View   = findViewById(R.id.hostCard)
        val viewerCard: View = findViewById(R.id.viewerCard)
        networkToggle   = findViewById(R.id.networkToggle)
        serverUrlLayout = findViewById(R.id.serverUrlLayout)
        serverUrlInput  = findViewById(R.id.serverUrlInput)
        networkNote     = findViewById(R.id.networkNote)

        // Default: WiFi selected
        networkToggle.check(R.id.btnWifi)
        setupNetworkToggle()

        hostCard.setOnClickListener { view ->
            animateCardClick(view) { launch(MainActivity.MODE_HOST) }
        }
        viewerCard.setOnClickListener { view ->
            animateCardClick(view) { launch(MainActivity.MODE_VIEWER) }
        }
    }

    private fun setupNetworkToggle() {
        networkToggle.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            when (checkedId) {
                R.id.btnWifi -> {
                    serverUrlLayout.visibility = View.GONE
                    networkNote.text = getString(R.string.same_wifi_note)
                }
                R.id.btnOnline -> {
                    serverUrlLayout.visibility = View.VISIBLE
                    networkNote.text = getString(R.string.network_note_online)
                }
            }
        }
    }

    private fun launch(mode: String) {
        val isOnline = networkToggle.checkedButtonId == R.id.btnOnline
        val serverUrl = serverUrlInput.text?.toString()?.trim() ?: ""

        if (isOnline && serverUrl.isEmpty()) {
            Toast.makeText(this, getString(R.string.relay_url_empty), Toast.LENGTH_LONG).show()
            serverUrlLayout.error = getString(R.string.relay_url_empty)
            return
        }
        serverUrlLayout.error = null

        val intent = Intent(this, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_MODE, mode)
            .putExtra(MainActivity.EXTRA_NETWORK, if (isOnline) NETWORK_ONLINE else NETWORK_WIFI)
            .putExtra(MainActivity.EXTRA_SERVER_URL, serverUrl)

        startActivity(intent)
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        finish()
    }

    private fun animateCardClick(view: View, onEnd: () -> Unit) {
        view.animate().scaleX(0.96f).scaleY(0.96f).setDuration(90).withEndAction {
            view.animate().scaleX(1f).scaleY(1f).setDuration(90).withEndAction { onEnd() }.start()
        }.start()
    }

    companion object {
        const val NETWORK_WIFI   = "wifi"
        const val NETWORK_ONLINE = "online"
    }
}
