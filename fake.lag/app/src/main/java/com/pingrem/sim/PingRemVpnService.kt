package com.pingrem.sim

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.app.NotificationCompat
import java.io.FileInputStream
import java.nio.channels.DatagramChannel
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

class PingRemVpnService : VpnService() {

    companion object {
        private const val TAG = "PingRemVpnService"
        private const val CHANNEL_ID = "pingrem_vpn_channel"
        private const val NOTIFICATION_ID = 1001

        const val ACTION_START_HOLD = "com.pingrem.sim.ACTION_START_HOLD"
        const val ACTION_STOP_HOLD = "com.pingrem.sim.ACTION_STOP_HOLD"
        const val EXTRA_TARGET_PACKAGE = "extra_target_package"

        @Volatile
        var isHoldingPackets: Boolean = false
            private set

        fun startPacketHold(context: Context, targetPackage: String) {
            val intent = Intent(context, PingRemVpnService::class.java).apply {
                action = ACTION_START_HOLD
                putExtra(EXTRA_TARGET_PACKAGE, targetPackage.trim())
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stopPacketHold(context: Context) {
            val intent = Intent(context, PingRemVpnService::class.java).apply {
                action = ACTION_STOP_HOLD
            }
            context.startService(intent)
        }
    }

    private var vpnInterface: ParcelFileDescriptor? = null
    private val workerRunning = AtomicBoolean(false)
    private var holdThread: Thread? = null
    private val heldPackets = ConcurrentLinkedQueue<ByteArray>()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_HOLD -> {
                val targetPkg = intent.getStringExtra(EXTRA_TARGET_PACKAGE)
                    ?.trim()
                    .orEmpty()
                    .ifEmpty { PingRemPrefs.getTargetPackage(this) }
                ensureForeground()
                activateTunnelAndHold(targetPkg)
            }
            ACTION_STOP_HOLD -> {
                deactivateTunnelImmediate()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun activateTunnelAndHold(targetPackage: String) {
        deactivateTunnelImmediate()

        try {
            val builder = Builder()
                .setSession("PingRem Packet Hold")
                .addAddress("10.215.0.2", 32)
                .addRoute("0.0.0.0", 0)
                .setMtu(1400)

            if (targetPackage.isNotEmpty() && isPackageInstalled(targetPackage)) {
                try {
                    builder.addAllowedApplication(targetPackage)
                    Log.d(TAG, "Menahan trafik khusus aplikasi target: $targetPackage")
                } catch (e: PackageManager.NameNotFoundException) {
                    Log.w(TAG, "Package tidak ditemukan ($targetPackage)", e)
                }
            }

            val pfd = builder.establish()
            if (pfd == null) {
                Log.e(TAG, "Gagal membuka antarmuka TUN (izin VPN belum diberikan)")
                PingRemPrefs.setRemActive(this, false)
                isHoldingPackets = false
                return
            }

            vpnInterface = pfd
            isHoldingPackets = true
            PingRemPrefs.setRemActive(this, true)
            workerRunning.set(true)

            holdThread = Thread({
                runPacketHoldLoop(pfd)
            }, "PingRem-PacketHold-Thread").apply {
                isDaemon = true
                start()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error saat mengaktifkan TUN VPN", e)
            deactivateTunnelImmediate()
        }
    }

    private fun runPacketHoldLoop(pfd: ParcelFileDescriptor) {
        val inputStream = FileInputStream(pfd.fileDescriptor)
        val buffer = ByteArray(32767)
        var upstreamChannel: DatagramChannel? = null

        try {
            upstreamChannel = DatagramChannel.open()
            protect(upstreamChannel.socket())
            upstreamChannel.configureBlocking(false)

            while (workerRunning.get() && !Thread.currentThread().isInterrupted) {
                val bytesRead = try {
                    inputStream.read(buffer)
                } catch (e: Exception) {
                    break
                }

                if (bytesRead > 0) {
                    val packetCopy = buffer.copyOf(bytesRead)
                    if (heldPackets.size > 4096) {
                        heldPackets.poll()
                    }
                    heldPackets.offer(packetCopy)
                } else {
                    Thread.sleep(5)
                }
            }
        } catch (_: InterruptedException) {
        } catch (e: Exception) {
            Log.d(TAG, "Loop penahan paket berhenti: ${e.message}")
        } finally {
            try {
                upstreamChannel?.close()
            } catch (_: Exception) {
            }
            try {
                inputStream.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun deactivateTunnelImmediate() {
        workerRunning.set(false)
        isHoldingPackets = false
        PingRemPrefs.setRemActive(this, false)

        holdThread?.interrupt()
        holdThread = null

        heldPackets.clear()

        try {
            vpnInterface?.close()
        } catch (_: Exception) {
        } finally {
            vpnInterface = null
        }
    }

    private fun isPackageInstalled(packageName: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                packageManager.getPackageInfo(packageName, 0)
            }
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    private fun ensureForeground() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "PingRem VPN Hold Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Menahan paket jaringan saat mode PAUSE aktif"
            }
            manager.createNotificationChannel(channel)
        }

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("PingRem â€¢ Mode Rem (PAUSE)")
            .setContentText("Menahan paket jaringan aplikasi target...")
            .setSmallIcon(android.R.drawable.stat_sys_warning)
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

    override fun onRevoke() {
        deactivateTunnelImmediate()
        super.onRevoke()
    }

    override fun onDestroy() {
        deactivateTunnelImmediate()
        super.onDestroy()
    }
}