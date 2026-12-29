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
import android.os.ParcelFileDescriptor
import android.widget.Toast
import app.wyt.core.Core
import java.io.File
import kotlin.concurrent.thread

/** Owns the Android TUN and the Mihomo runtime in the isolated :core process. */
class MihomoVpnService : VpnService() {
    @Volatile
    private var started = false
    @Volatile
    private var stopping = false
    private val lifecycleLock = Any()
    private var coreStarted = false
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
            synchronized(lifecycleLock) { stopping = true }
            stopSelf()
            return START_NOT_STICKY
        }

        startForeground(NOTIFICATION_ID, notification("Подключение…"))
        if (!started && !stopping) {
            started = true
            thread(name = "mihomo-start") { connect() }
        }
        return START_NOT_STICKY
    }

    private fun connect() {
        var detachedFd = -1
        var coreStartAttempted = false
        try {
            check(!stopping) { "Запуск отменён" }

            val prefs = getSharedPreferences("wyt_mihomo", MODE_PRIVATE)
            val name = prefs.getString("selected_profile", null) ?: error("Сначала импортируй профиль")
            val profileFile = File(File(filesDir, "profiles"), name).canonicalFile
            val profilesDir = File(filesDir, "profiles").canonicalFile
            require(profileFile.parentFile == profilesDir && profileFile.isFile) {
                "Выбранный профиль не найден"
            }
            val profile = profileFile.readBytes()
            require(profile.isNotEmpty()) { "Профиль пустой" }

            val builder = Builder()
                .setSession("WyT Mihomo")
                .setMtu(TUN_MTU)
                .setBlocking(false)
                .addAddress(TUN_GATEWAY, 30)
                .addRoute("0.0.0.0", 0)
                .addDnsServer(TUN_DNS)

            var allowed = 0
            prefs.getStringSet("selected_app_packages", emptySet()).orEmpty()
                .filter { it != packageName }
                .forEach { app ->
                    runCatching {
                        builder.addAllowedApplication(app)
                        allowed++
                    }
                }
            // Keep the VPN app's own core sockets outside its TUN.
            if (allowed == 0) builder.addDisallowedApplication(packageName)

            check(!stopping) { "Запуск отменён" }
            val tun = builder.establish() ?: error("Android не разрешил создать VPN-интерфейс")
            detachedFd = tun.detachFd()

            val home = File(filesDir, "mihomo").apply { mkdirs() }
            coreStartAttempted = true
            Core.start(profile, home.absolutePath, detachedFd.toLong())
            // Ownership of the detached descriptor has transferred to Mihomo.
            detachedFd = -1

            val stopImmediately = synchronized(lifecycleLock) {
                if (stopping) {
                    true
                } else {
                    coreStarted = true
                    false
                }
            }
            if (stopImmediately) {
                Core.stop()
                return
            }

            getSystemService(NotificationManager::class.java)
                .notify(NOTIFICATION_ID, notification("TUN поднят; доступность сети не проверена"))
        } catch (e: Exception) {
            if (coreStartAttempted) runCatching { Core.stop() }
            main.post {
                Toast.makeText(this, "Не удалось запустить: ${e.message}", Toast.LENGTH_LONG).show()
                stopSelf()
            }
        } finally {
            if (detachedFd >= 0) {
                runCatching { ParcelFileDescriptor.adoptFd(detachedFd).close() }
            }
        }
    }

    override fun onRevoke() {
        synchronized(lifecycleLock) { stopping = true }
        stopSelf()
    }

    override fun onDestroy() {
        val shouldStopCore = synchronized(lifecycleLock) {
            stopping = true
            coreStarted.also { coreStarted = false }
        }
        if (shouldStopCore) {
            runCatching { Core.stop() }
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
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
        private const val TUN_GATEWAY = "172.19.0.1"
        private const val TUN_DNS = "172.19.0.2"
        private const val TUN_MTU = 1500
    }
}
