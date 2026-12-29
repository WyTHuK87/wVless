package app.wyt.mihomo

import android.app.Activity
import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File

class MainActivity : Activity() {
    private lateinit var editor: EditText
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("mihomo", MODE_PRIVATE)
        val saved = prefs.getString("config", DEFAULT_CONFIG) ?: DEFAULT_CONFIG

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 24, 20, 20)
            setBackgroundColor(0xFF101820.toInt())
        }
        val title = TextView(this).apply {
            text = "WyT Mihomo"
            textSize = 26f
            setTextColor(0xFFFFFFFF.toInt())
        }
        status = TextView(this).apply {
            text = "Отключено · конфиг хранится только на устройстве"
            textSize = 14f
            setTextColor(0xFF9FB3C8.toInt())
            setPadding(0, 8, 0, 14)
        }
        editor = EditText(this).apply {
            setText(saved)
            textSize = 12f
            gravity = Gravity.TOP or Gravity.START
            setTextColor(0xFFE7EEF5.toInt())
            setHintTextColor(0xFF8A9AAA.toInt())
            setHint("Вставь YAML-конфигурацию Mihomo")
            setBackgroundColor(0xFF1B2935.toInt())
            setPadding(14, 14, 14, 14)
            minLines = 16
        }
        val scroll = ScrollView(this).apply {
            addView(editor, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }

        root.addView(title)
        root.addView(status)
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        root.addView(button("Импорт YAML") { openConfig() })
        root.addView(button("Сохранить конфиг") {
            saveConfig()
            Toast.makeText(this, "Конфиг сохранён локально", Toast.LENGTH_SHORT).show()
        })
        root.addView(button("Подключить VPN") {
            saveConfig()
            val permission = VpnService.prepare(this)
            if (permission != null) {
                startActivityForResult(permission, REQUEST_VPN)
            } else {
                startVpn()
            }
        })
        root.addView(button("Отключить") {
            stopService(Intent(this, MihomoVpnService::class.java))
            status.text = "Отключено"
        })
        setContentView(root)
    }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { action() }
    }

    private fun openConfig() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(intent, REQUEST_FILE)
    }

    @Deprecated("Handled for compatibility with the minimal platform UI")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        when (requestCode) {
            REQUEST_FILE -> {
                val uri = data?.data ?: return
                contentResolver.openInputStream(uri)?.bufferedReader()?.use {
                    editor.setText(it.readText())
                }
                saveConfig()
            }
            REQUEST_VPN -> startVpn()
        }
    }

    private fun saveConfig() {
        val text = editor.text.toString()
        getSharedPreferences("mihomo", MODE_PRIVATE).edit().putString("config", text).apply()
        File(filesDir, "config.yaml").writeText(text)
    }

    private fun startVpn() {
        status.text = "Запуск ядра Mihomo…"
        val intent = Intent(this, MihomoVpnService::class.java)
        startForegroundService(intent)
    }

    companion object {
        private const val REQUEST_VPN = 7101
        private const val REQUEST_FILE = 7102
        private val DEFAULT_CONFIG = """
mixed-port: 7890
allow-lan: false
bind-address: "127.0.0.1"
mode: rule
log-level: warning
ipv6: false
unified-delay: true
tcp-concurrent: false
external-controller: "127.0.0.1:9090"
dns:
  enable: true
  ipv6: false
  enhanced-mode: fake-ip
  fake-ip-range: 198.18.0.1/16
  nameserver:
    - https://1.1.1.1/dns-query
""".trimIndent()
    }
}
