package com.example.screenextend

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {
    private val discoveryManager by lazy { DiscoveryManager(this) }
    private var selectedIp = ""
    private var selectedWidth = 2880 // Domyślnie Xiaomi Pad 6
    private var selectedHeight = 1800
    private var extendMode = false
    private var packageToOpen = "com.android.chrome"

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val serviceIntent = Intent(this, HostStreamerService::class.java).apply {
                putExtra("RESULT_CODE", result.resultCode)
                putExtra("DATA", result.data)
                putExtra("TARGET_IP", selectedIp)
                putExtra("WIDTH", selectedWidth)
                putExtra("HEIGHT", selectedHeight)
                putExtra("EXTEND_MODE", extendMode)
                putExtra("LAUNCH_PKG", packageToOpen)
            }
            startForegroundService(serviceIntent)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 64, 48, 48)
        }

        val statusText = TextView(this).apply { text = "Wybierz rolę urządzenia:" }
        val ipInput = EditText(this).apply { hint = "IP odbiornika (lub wykryj automatycznie)" }
        val pkgInput = EditText(this).apply {
            hint = "Pakiet aplikacji dla trybu rozszerzenia"
            setText("com.android.chrome")
        }

        val modeSwitch = Switch(this).apply {
            text = "Tryb rozszerzenia ekranu (2880x1800)"
            setOnCheckedChangeListener { _, isChecked -> extendMode = isChecked }
        }

        val btnReceiver = Button(this).apply {
            text = "1. Uruchom jako ODBIORNIK (Tablet / TV)"
            setOnClickListener {
                startActivity(Intent(this@MainActivity, ClientReceiverActivity::class.java))
            }
        }

        val btnDiscover = Button(this).apply {
            text = "2. Szukaj odbiorników (LAN / Hotspot / USB)"
            setOnClickListener {
                discoveryManager.getUsbTetheringIp()?.let { usbIp ->
                    ipInput.setText(usbIp)
                    statusText.text = "Wykryto USB Tethering: $usbIp"
                }
                discoveryManager.discoverReceivers { host ->
                    runOnUiThread {
                        ipInput.setText(host.ip)
                        statusText.text = "Znaleziono: ${host.name} (${host.ip})"
                    }
                }
            }
        }

        val btnStartHost = Button(this).apply {
            text = "3. Rozpocznij przesyłanie (NADAJNIK)"
            setOnClickListener {
                selectedIp = ipInput.text.toString().trim()
                packageToOpen = pkgInput.text.toString().trim()
                if (selectedIp.isNotEmpty()) {
                    val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    projectionLauncher.launch(mgr.createScreenCaptureIntent())
                }
            }
        }

        layout.addView(statusText)
        layout.addView(btnReceiver)
        layout.addView(btnDiscover)
        layout.addView(ipInput)
        layout.addView(modeSwitch)
        layout.addView(pkgInput)
        layout.addView(btnStartHost)
        setContentView(layout)
    }
}
