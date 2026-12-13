package com.pingrem.sim

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.net.VpnService
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlin.math.abs

class FloatingOverlayService : Service() {

    companion object {
        private const val CHANNEL_ID = "pingrem_overlay_channel"
        private const val NOTIFICATION_ID = 2001

        fun startOverlay(context: Context) {
            val intent = Intent(context, FloatingOverlayService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stopOverlay(context: Context) {
            context.stopService(Intent(context, FloatingOverlayService::class.java))
        }
    }

    private lateinit var windowManager: WindowManager
    private var overlayView: View? = null
    private var params: WindowManager.LayoutParams? = null
    private var isAddedToWindow = false

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                PingRemPrefs.ACTION_STATE_CHANGED -> updateVisualState(PingRemPrefs.isRemActive(this@FloatingOverlayService))
                PingRemPrefs.ACTION_OPACITY_CHANGED -> applyOpacity(PingRemPrefs.getOpacityPercent(this@FloatingOverlayService))
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        if (!Settings.canDrawOverlays(this)) {
            PingRemPrefs.setOverlayVisible(this, false)
            stopSelf()
            return
        }

        ensureForeground()
        registerReceivers()
        createAndAttachOverlay()
        PingRemPrefs.setOverlayVisible(this, true)
    }

    private fun registerReceivers() {
        val filter = IntentFilter().apply {
            addAction(PingRemPrefs.ACTION_STATE_CHANGED)
            addAction(PingRemPrefs.ACTION_OPACITY_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(stateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(stateReceiver, filter)
        }
    }

    private fun createAndAttachOverlay() {
        if (isAddedToWindow) return

        val inflater = LayoutInflater.from(this)
        val view = inflater.inflate(R.layout.layout_floating_button, null)

        val sizePx = dpToPx(80)
        val typeFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val layoutParams = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            typeFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dpToPx(12)
            y = getScreenHeightPx() / 2 - (sizePx / 2)
        }

        setupTouchBehavior(view, layoutParams)

        windowManager.addView(view, layoutParams)
        overlayView = view
        params = layoutParams
        isAddedToWindow = true

        updateVisualState(PingRemPrefs.isRemActive(this))
        applyOpacity(PingRemPrefs.getOpacityPercent(this))
    }

    private fun setupTouchBehavior(view: View, layoutParams: WindowManager.LayoutParams) {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isDragging = false
        val touchSlop = dpToPx(8)

        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = layoutParams.x
                    initialY = layoutParams.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isDragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (!isDragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        isDragging = true
                    }
                    if (isDragging) {
                        val maxY = (getScreenHeightPx() - v.height - dpToPx(24)).coerceAtLeast(dpToPx(24))
                        layoutParams.x = (initialX + dx).coerceIn(0, getScreenWidthPx() - v.width)
                        layoutParams.y = (initialY + dy).coerceIn(dpToPx(24), maxY)
                        if (isAddedToWindow) {
                            windowManager.updateViewLayout(v, layoutParams)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!isDragging) {
                        v.performClick()
                        toggleRemMode()
                    } else {
                        snapToEdge(v, layoutParams)
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (isDragging) {
                        snapToEdge(v, layoutParams)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun snapToEdge(view: View, layoutParams: WindowManager.LayoutParams) {
        val screenW = getScreenWidthPx()
        val margin = dpToPx(8)
        val centerX = layoutParams.x + (view.width / 2)
        val targetX = if (centerX < screenW / 2) {
            margin
        } else {
            (screenW - view.width - margin).coerceAtLeast(margin)
        }

        val startX = layoutParams.x
        ValueAnimator.ofInt(startX, targetX).apply {
            duration = 180
            interpolator = DecelerateInterpolator()
            addUpdateListener { animator ->
                if (!isAddedToWindow) return@addUpdateListener
                layoutParams.x = animator.animatedValue as Int
                try {
                    windowManager.updateViewLayout(view, layoutParams)
                } catch (_: Exception) {
                }
            }
            start()
        }
    }

    private fun toggleRemMode() {
        val currentlyActive = PingRemPrefs.isRemActive(this)
        if (!currentlyActive) {
            val prepareIntent = VpnService.prepare(this)
            if (prepareIntent != null) {
                val launchMain = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(launchMain)
                return
            }
            val targetPkg = PingRemPrefs.getTargetPackage(this)
            PingRemVpnService.startPacketHold(this, targetPkg)
            updateVisualState(true)
        } else {
            PingRemVpnService.stopPacketHold(this)
            updateVisualState(false)
        }
    }

    private fun updateVisualState(isRemActive: Boolean) {
        val root = overlayView?.findViewById<View>(R.id.floatingRoot) ?: return
        val iconText = overlayView?.findViewById<TextView>(R.id.tvStateIcon) ?: return
        val labelText = overlayView?.findViewById<TextView>(R.id.tvStateLabel) ?: return

        if (isRemActive) {
            root.setBackgroundResource(R.drawable.bg_overlay_pause)
            val red = ContextCompat.getColor(this, R.color.neon_red)
            iconText.text = getString(R.string.symbol_pause)
            iconText.setTextColor(red)
            labelText.text = getString(R.string.status_pause)
            labelText.setTextColor(red)
        } else {
            root.setBackgroundResource(R.drawable.bg_overlay_normal)
            val green = ContextCompat.getColor(this, R.color.neon_green)
            iconText.text = getString(R.string.symbol_play)
            iconText.setTextColor(green)
            labelText.text = getString(R.string.status_normal)
            labelText.setTextColor(green)
        }
    }

    private fun applyOpacity(opacityPercent: Int) {
        overlayView?.alpha = (opacityPercent.coerceIn(25, 100)) / 100f
    }

    private fun ensureForeground() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "PingRem Floating Button",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Menjaga tombol melayang PingRem tetap aktif"
            }
            manager.createNotificationChannel(channel)
        }

        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("PingRem Overlay Aktif")
            .setContentText("Ketuk tombol melayang untuk toggle NORMAL / PAUSE")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    private fun getScreenWidthPx(): Int {
        return resources.displayMetrics.widthPixels
    }

    private fun getScreenHeightPx(): Int {
        return resources.displayMetrics.heightPixels
    }

    override fun onDestroy() {
        PingRemPrefs.setOverlayVisible(this, false)
        try {
            unregisterReceiver(stateReceiver)
        } catch (_: Exception) {
        }
        if (isAddedToWindow && overlayView != null) {
            try {
                windowManager.removeView(overlayView)
            } catch (_: Exception) {
            }
            isAddedToWindow = false
        }
        overlayView = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}