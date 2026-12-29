package app.wyt.mihomo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Log
import io.github.oviron.libmihomo.Clash
import io.github.oviron.libmihomo.TunInterface
import org.json.JSONObject
import java.io.File
import java.util.Locale

class MihomoVpnService : VpnService(), TunInterface {
    private var tun: ParcelFileDescriptor? = null
    private val channelId = "wyt_mihomo_vpn"
    private val notificationId = 1
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var connected = false

    private val trafficUpdater = object : Runnable {
        override fun run() {
            if (!connected) return
            try {
                val traffic = JSONObject(Clash.getTraffic())
                val upload = traffic.optLong("up", traffic.optLong("upload", 0L))
                val download = traffic.optLong("down", traffic.optLong("download", 0L))
                updateNotification(
                    "Подключено",
                    "↓ ${formatSpeed(download)}   ↑ ${formatSpeed(upload)}"
                )
            } catch (e: Exception) {
                Log.w("WyTMihomo", "Traffic update failed", e)
                updateNotification("Подключено", "Скорость пока недоступна")
            }
            mainHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(notificationId, notification("Запуск", "Инициализация Mihomo…"))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Thread { startCore() }.start()
        return START_NOT_STICKY
    }

    private fun startCore() {
        try {
            val config = File(filesDir, "config.yaml")
            if (!config.exists()) throw IllegalStateException("Сначала импортируй YAML")
            var yaml = config.readText()
            if (!Regex("(?m)^tun\\s*:").containsMatchIn(yaml)) {
                yaml = yaml.trimEnd() + """

tun:
  enable: true
  stack: system
  auto-route: false
  auto-detect-interface: true
  dns-hijack:
    - any:53
  strict-route: true
"""
                config.writeText(yaml)
            }

            if (!Clash.isLoaded()) Clash.load(applicationInfo.nativeLibraryDir)
            check(Clash.bridgeABI() == Clash.EXPECTED_BRIDGE_ABI) {
                "Несовместимый ABI библиотеки Mihomo"
            }

            val init = JSONObject()
                .put("home-dir", filesDir.absolutePath)
                .put("version", Build.VERSION.SDK_INT)
                .put("memory-limit-mb", 256)
                .toString()

            Clash.quickSetup(initParams = init, setupParams = """{"selected-map":{}}""") { error ->
                if (!error.isNullOrEmpty()) {
                    Log.e("WyTMihomo", "quickSetup: $error")
                    updateNotification("Ошибка запуска", error)
                    stopSelf()
                    return@quickSetup
                }
                startTunnel()
            }
        } catch (e: Exception) {
            Log.e("WyTMihomo", "Core start failed", e)
            updateNotification("Ошибка запуска", e.message ?: "Не удалось запустить Mihomo")
            stopSelf()
        }
    }

    private fun startTunnel() {
        try {
            val builder = Builder()
                .setSession("WyT Mihomo")
                .setMtu(1400)
                .addAddress("172.19.0.1", 30)
                .addDnsServer("198.18.0.1")
                .addRoute("0.0.0.0", 0)

            val descriptor = builder.establish()
                ?: throw IllegalStateException("Android не выдал VPN-интерфейс")
            tun = descriptor
            val error = Clash.startTUN(
                fd = descriptor.detachFd(),
                cb = this,
                device = "WyTMihomo",
                stack = "system",
                address = "172.19.0.1/30",
                dns = "198.18.0.1",
                mtu = 1400
            )
            if (error != null) throw IllegalStateException(error)

            connected = true
            updateNotification("Подключено", "↓ 0 Б/с   ↑ 0 Б/с")
            mainHandler.removeCallbacks(trafficUpdater)
            mainHandler.post(trafficUpdater)
        } catch (e: Exception) {
            Log.e("WyTMihomo", "TUN start failed", e)
            updateNotification("Ошибка подключения", e.message ?: "Не удалось запустить VPN")
            stopSelf()
        }
    }

    override fun protect(fd: Int) {
        super.protect(fd)
    }

    override fun resolverProcess(protocol: Int, source: String, target: String, uid: Int): String = ""

    override fun onDestroy() {
        connected = false
        mainHandler.removeCallbacks(trafficUpdater)
        try {
            Clash.stopTun()
        } catch (_: Exception) {
        }
        tun?.close()
        tun = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId, "WyT Mihomo VPN", NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Состояние VPN и скорость передачи данных"
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun notification(status: String, details: String): Notification {
        val text = "$status\n$details"
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("WyT Mihomo")
            .setContentText(text.replace('\n', ' · '))
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setOngoing(connected)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun updateNotification(status: String, details: String) {
        getSystemService(NotificationManager::class.java)
            .notify(notificationId, notification(status, details))
    }

    private fun formatSpeed(bytesPerSecond: Long): String {
        val value = bytesPerSecond.coerceAtLeast(0L).toDouble()
        return when {
            value >= 1024.0 * 1024.0 ->
                String.format(Locale.getDefault(), "%.2f МБ/с", value / (1024.0 * 1024.0))
            value >= 1024.0 ->
                String.format(Locale.getDefault(), "%.0f КБ/с", value / 1024.0)
            else -> String.format(Locale.getDefault(), "%.0f Б/с", value)
        }
    }
}
