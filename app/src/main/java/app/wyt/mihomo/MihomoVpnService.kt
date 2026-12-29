package app.wyt.mihomo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import app.wyt.core.Core
import java.io.File
import kotlin.concurrent.thread

/** Runs in the ":core" process, so stopping the VPN also resets all native state. */
class MihomoVpnService : VpnService() {
    private var started = false
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "WyT Mihomo", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, notification("Подключение…"))
        if (!started) {
            started = true
            thread { connect() }
        }
        return START_NOT_STICKY
    }

    private fun connect() {
        try {
            val prefs = getSharedPreferences("wyt_mihomo", MODE_PRIVATE)
            val name = prefs.getString("selected_profile", null) ?: error("Сначала импортируй профиль")
            val profile = File(File(filesDir, "profiles"), name).readBytes()

            val builder = Builder()
                .setSession("WyT Mihomo")
                .setMtu(1500)
                .addAddress("198.18.0.1", 30)
                .addRoute("0.0.0.0", 0)
                .addDnsServer("198.18.0.2")

            var allowed = 0
            prefs.getStringSet("selected_app_packages", emptySet()).orEmpty()
                .filter { it != packageName }
                .forEach { runCatching { builder.addAllowedApplication(it); allowed++ } }
            // The core's own sockets must bypass the tunnel, otherwise they loop back into it.
            if (allowed == 0) builder.addDisallowedApplication(packageName)

            val tun = builder.establish() ?: error("Нет разрешения VPN")
            val home = File(filesDir, "mihomo").apply { mkdirs() }
            Core.start(profile, home.absolutePath, tun.detachFd().toLong())
            getSystemService(NotificationManager::class.java)
                .notify(NOTIFICATION_ID, notification("Подключено"))
        } catch (e: Exception) {
            main.post {
                Toast.makeText(this, "Не удалось запустить: ${e.message}", Toast.LENGTH_LONG).show()
                stopSelf()
            }
        }
    }

    override fun onRevoke() = stopSelf()

    override fun onDestroy() {
        super.onDestroy()
        stopForeground(STOP_FOREGROUND_REMOVE)
        // Killing the process closes the TUN descriptor and every core socket.
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    private fun notification(state: String): Notification {
        val pending = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
        return builder.setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle("WyT Mihomo")
            .setContentText(state)
            .setContentIntent(pending)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val ACTION_START = "app.wyt.mihomo.action.START_VPN_SERVICE"
        const val ACTION_STOP = "app.wyt.mihomo.action.STOP_VPN_SERVICE"
        private const val CHANNEL_ID = "wyt_mihomo_vpn"
        private const val NOTIFICATION_ID = 7301
    }
}
