package app.wyt.mihomo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.widget.Toast
import com.github.kr328.clash.core.Clash
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlin.concurrent.thread

/** Android VPN lifecycle backed by the upstream ClashMetaForAndroid JNI/TUN bridge. */
class MihomoVpnService : VpnService() {
    @Volatile
    private var started = false

    @Volatile
    private var stopping = false

    private val lifecycleLock = Any()
    private var coreInitialized = false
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
        try {
            check(!stopping) { "Запуск отменён" }

            val prefs = getSharedPreferences("wyt_mihomo", MODE_PRIVATE)
            val name = prefs.getString("selected_profile", null) ?: error("Сначала импортируй профиль")
            val profileFile = File(File(filesDir, "profiles"), name).canonicalFile
            val profilesDir = File(filesDir, "profiles").canonicalFile
            require(profileFile.parentFile == profilesDir && profileFile.isFile) {
                "Выбранный профиль не найден"
            }
            require(profileFile.length() > 0L) { "Профиль пустой" }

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
            if (allowed == 0) builder.addDisallowedApplication(packageName)

            check(!stopping) { "Запуск отменён" }
            val tun = builder.establish() ?: error("Android не разрешил создать VPN-интерфейс")
            detachedFd = tun.detachFd()

            // The upstream Bridge initializes the native Mihomo runtime and loads
            // the selected profile through its native configuration pipeline.
            runBlocking { Clash.load(profileFile).await() }
            synchronized(lifecycleLock) {
                coreInitialized = true
                check(!stopping) { "Запуск отменён" }
                Clash.startTun(
                    fd = detachedFd,
                    stack = "gvisor",
                    gateway = "$TUN_GATEWAY/30",
                    portal = TUN_DNS,
                    dns = "0.0.0.0",
                    markSocket = { fd -> protect(fd) },
                    querySocketUid = { protocol, source, target ->
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                            -1
                        } else {
                            runCatching {
                                getSystemService(ConnectivityManager::class.java)
                                    .getConnectionOwnerUid(protocol, source, target)
                            }.getOrDefault(-1)
                        }
                    }
                )
                // The native TUN bridge now owns the detached descriptor.
                detachedFd = -1
            }

            getSystemService(NotificationManager::class.java)
                .notify(NOTIFICATION_ID, notification("Запрос TUN передан Mihomo; сеть не проверена"))
        } catch (e: Exception) {
            synchronized(lifecycleLock) {
                if (coreInitialized) {
                    runCatching { Clash.stopTun() }
                    coreInitialized = false
                }
            }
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
        synchronized(lifecycleLock) {
            stopping = true
            if (coreInitialized) {
                runCatching { Clash.stopTun() }
                coreInitialized = false
            }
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
        private const val TUN_MTU = 9000
    }
}
