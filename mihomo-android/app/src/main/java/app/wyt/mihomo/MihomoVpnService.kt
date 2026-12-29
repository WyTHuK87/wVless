package app.wyt.mihomo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import io.github.oviron.libmihomo.Clash
import io.github.oviron.libmihomo.TunInterface
import org.json.JSONObject
import java.io.File

class MihomoVpnService : VpnService(), TunInterface {
    private var tun: ParcelFileDescriptor? = null
    private val channelId = "wyt_mihomo_vpn"

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(1, notification("Инициализация Mihomo"))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Thread { startCore() }.start()
        return START_NOT_STICKY
    }

    private fun startCore() {
        try {
            val config = File(filesDir, "config.yaml")
            if (!config.exists()) throw IllegalStateException("Сначала импортируй или сохрани YAML")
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
                    stopSelf()
                    return@quickSetup
                }
                startTunnel()
            }
        } catch (e: Exception) {
            Log.e("WyTMihomo", "Core start failed", e)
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
            updateNotification("Mihomo подключён")
        } catch (e: Exception) {
            Log.e("WyTMihomo", "TUN start failed", e)
            stopSelf()
        }
    }

    override fun protect(fd: Int) {
        super.protect(fd)
    }

    override fun resolverProcess(protocol: Int, source: String, target: String, uid: Int): String = ""

    override fun onDestroy() {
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
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun notification(message: String): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            Notification.Builder(this)
        }
        return builder.setContentTitle("WyT Mihomo")
            .setContentText(message)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(message: String) {
        getSystemService(NotificationManager::class.java).notify(1, notification(message))
    }
}
