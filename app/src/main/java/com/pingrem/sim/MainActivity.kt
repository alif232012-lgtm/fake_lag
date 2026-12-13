package com.pingrem.sim

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.slider.Slider

class MainActivity : AppCompatActivity() {

    private lateinit var tvModeStatus: TextView
    private lateinit var tvPermissionStatus: TextView
    private lateinit var btnGrantOverlay: Button
    private lateinit var btnGrantVpn: Button
    private lateinit var etTargetPackage: EditText
    private lateinit var tvOpacityValue: TextView
    private lateinit var sliderOpacity: Slider
    private lateinit var btnToggleOverlay: Button

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            Toast.makeText(this, "Izin VPN diberikan", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Izin VPN ditolak", Toast.LENGTH_SHORT).show()
        }
        refreshStatusUi()
    }

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        refreshStatusUi()
    }

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == PingRemPrefs.ACTION_STATE_CHANGED) {
                refreshStatusUi()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvModeStatus = findViewById(R.id.tvModeStatus)
        tvPermissionStatus = findViewById(R.id.tvPermissionStatus)
        btnGrantOverlay = findViewById(R.id.btnGrantOverlay)
        btnGrantVpn = findViewById(R.id.btnGrantVpn)
        etTargetPackage = findViewById(R.id.etTargetPackage)
        tvOpacityValue = findViewById(R.id.tvOpacityValue)
        sliderOpacity = findViewById(R.id.sliderOpacity)
        btnToggleOverlay = findViewById(R.id.btnToggleOverlay)

        setupInputs()
        setupButtons()
        registerStateReceiver()
        refreshStatusUi()
    }

    override fun onResume() {
        super.onResume()
        refreshStatusUi()
    }

    private fun registerStateReceiver() {
        val filter = IntentFilter(PingRemPrefs.ACTION_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(stateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(stateReceiver, filter)
        }
    }

    private fun setupInputs() {
        val savedPkg = PingRemPrefs.getTargetPackage(this)
        etTargetPackage.setText(savedPkg)
        etTargetPackage.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                PingRemPrefs.setTargetPackage(this@MainActivity, s?.toString().orEmpty())
            }
        })

        val savedOpacity = PingRemPrefs.getOpacityPercent(this)
        sliderOpacity.value = savedOpacity.toFloat()
        tvOpacityValue.text = "$savedOpacity%"
        sliderOpacity.addOnChangeListener { _, value, _ ->
            val pct = value.toInt()
            tvOpacityValue.text = "$pct%"
            PingRemPrefs.setOpacityPercent(this, pct)
        }
    }

    private fun setupButtons() {
        btnGrantOverlay.setOnClickListener {
            if (Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Izin overlay sudah aktif", Toast.LENGTH_SHORT).show()
            } else {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                overlayPermissionLauncher.launch(intent)
            }
        }

        btnGrantVpn.setOnClickListener {
            val prepareIntent = VpnService.prepare(this)
            if (prepareIntent != null) {
                vpnPermissionLauncher.launch(prepareIntent)
            } else {
                Toast.makeText(this, "Izin VPN sudah disetujui", Toast.LENGTH_SHORT).show()
                refreshStatusUi()
            }
        }

        btnToggleOverlay.setOnClickListener {
            val currentPkg = etTargetPackage.text?.toString()?.trim().orEmpty()
            PingRemPrefs.setTargetPackage(this, currentPkg)

            if (PingRemPrefs.isOverlayVisible(this)) {
                if (PingRemPrefs.isRemActive(this)) {
                    PingRemVpnService.stopPacketHold(this)
                }
                FloatingOverlayService.stopOverlay(this)
                PingRemPrefs.setOverlayVisible(this, false)
            } else {
                if (!Settings.canDrawOverlays(this)) {
                    Toast.makeText(this, "Aktifkan izin Tampil di Atas Aplikasi Lain dulu", Toast.LENGTH_SHORT).show()
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                    overlayPermissionLauncher.launch(intent)
                    return@setOnClickListener
                }
                FloatingOverlayService.startOverlay(this)
                PingRemPrefs.setOverlayVisible(this, true)
            }
            refreshStatusUi()
        }
    }

    private fun refreshStatusUi() {
        val hasOverlay = Settings.canDrawOverlays(this)
        val hasVpn = VpnService.prepare(this) == null
        val isRemActive = PingRemPrefs.isRemActive(this)
        val isOverlayVisible = PingRemPrefs.isOverlayVisible(this)

        val overlayText = if (hasOverlay) "Overlay: Aktif" else "Overlay: Belum"
        val vpnText = if (hasVpn) "VPN: Siap" else "VPN: Belum"
        tvPermissionStatus.text = "$overlayText | $vpnText"

        if (isRemActive) {
            tvModeStatus.text = "MODE: PAUSE (PAKET DITAHAN)"
            tvModeStatus.setTextColor(ContextCompat.getColor(this, R.color.neon_red))
        } else {
            tvModeStatus.text = "MODE: NORMAL (INTERNET LANCAR)"
            tvModeStatus.setTextColor(ContextCompat.getColor(this, R.color.neon_green))
        }

        if (isOverlayVisible) {
            btnToggleOverlay.text = "SEMBUNYIKAN TOMBOL PINGREM"
            btnToggleOverlay.backgroundTintList =
                ContextCompat.getColorStateList(this, R.color.neon_red)
            btnToggleOverlay.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
        } else {
            btnToggleOverlay.text = "MUNCULKAN TOMBOL PINGREM"
            btnToggleOverlay.backgroundTintList =
                ContextCompat.getColorStateList(this, R.color.neon_green)
            btnToggleOverlay.setTextColor(ContextCompat.getColor(this, android.R.color.black))
        }
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(stateReceiver)
        } catch (_: Exception) {
        }
        super.onDestroy()
    }
}