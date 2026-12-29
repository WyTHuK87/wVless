package app.wyt.mihomo

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.ClipboardManager
import android.content.ClipData
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Bundle
import android.provider.Settings
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.github.kr328.clash.common.constants.Intents
import com.github.kr328.clash.service.ProfileManager
import com.github.kr328.clash.service.TunService
import com.github.kr328.clash.service.model.AccessControlMode
import com.github.kr328.clash.service.model.Profile
import com.github.kr328.clash.service.store.ServiceStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.util.UUID
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import org.yaml.snakeyaml.error.MarkedYAMLException
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var content: LinearLayout
    private lateinit var profileList: LinearLayout
    private lateinit var detailPanel: LinearLayout
    private var selectedProfile: File? = null
    private var appPickerButton: Button? = null
    private lateinit var connectionProgress: ProgressBar
    private lateinit var connectionStatus: TextView
    private lateinit var vpnToggleButton: Button
    private var isVpnConnected = false
    private var isVpnBusy = false
    private lateinit var logOutput: TextView
    private var serviceReceiverRegistered = false
    @Volatile private var launchableAppsCache: List<LaunchableApp>? = null

    private val serviceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intents.ACTION_CLASH_STARTED -> {
                    isVpnConnected = true
                    prefs.edit().putBoolean("vpn_connected", true).apply()
                    setConnectionState("VPN подключён", false)
                }
                Intents.ACTION_CLASH_STOPPED -> {
                    isVpnConnected = false
                    prefs.edit().putBoolean("vpn_connected", false).apply()
                    setConnectionState("VPN остановлен", false)
                }
            }
        }
    }

    private val profileDir: File by lazy { File(filesDir, "profiles").apply { mkdirs() } }
    private val prefs by lazy { getSharedPreferences("wyt_mihomo", MODE_PRIVATE) }
    private val upstreamProfiles by lazy { ProfileManager(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(13, 17, 25)
        window.navigationBarColor = Color.rgb(13, 17, 25)
        window.decorView.systemUiVisibility = 0

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            setPadding(dp(18), dp(18), dp(18), dp(12))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(16))
        }
        header.addView(label("WyT Mihomo", 27f, TEXT, true))
        header.addView(label("Менеджер конфигураций Clash / Mihomo", 13f, MUTED).apply {
            setPadding(0, dp(4), 0, 0)
        })
        page.addView(header)

        isVpnConnected = prefs.getBoolean("vpn_connected", false)
        val vpnControl = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(12))
        }
        vpnToggleButton = Button(this).apply {
            text = ""
            isAllCaps = false
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            includeFontPadding = false
            minWidth = 0
            minHeight = 0
            setPadding(0, 0, 0, 0)
            setCompoundDrawablesWithIntrinsicBounds(null, powerIconDrawable(), null, null)
            background = oval(if (isVpnConnected) DANGER_BG else ACCENT)
            elevation = dp(5).toFloat()
            contentDescription = if (isVpnConnected) "Отключить VPN" else "Подключить VPN"
            setOnClickListener {
                if (isVpnBusy) return@setOnClickListener
                if (isVpnConnected) stopVpnService() else requestVpnService()
            }
        }
        vpnControl.addView(vpnToggleButton, LinearLayout.LayoutParams(dp(104), dp(104)))
        vpnControl.addView(label(
            if (isVpnConnected) "ПОДКЛЮЧЕНО" else "ОТКЛЮЧЕНО",
            11f, if (isVpnConnected) SUCCESS else MUTED, true
        ).apply {
            tag = "vpn-toggle-caption"
            letterSpacing = 0.12f
            setPadding(0, dp(8), 0, 0)
        })
        page.addView(vpnControl, matchWrap())

        val import = actionButton("＋  Импорт YAML", ACCENT) { openPicker() }
        page.addView(import, LinearLayout.LayoutParams(-1, dp(48)).apply {
            topMargin = dp(4)
            bottomMargin = dp(4)
        })
        connectionStatus = label("VPN не запущен", 12f, MUTED).apply {
            setPadding(0, dp(10), 0, dp(4))
        }
        page.addView(connectionStatus)
        connectionProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.GONE
        }
        page.addView(connectionProgress, LinearLayout.LayoutParams(-1, dp(4)))
        appPickerButton = actionButton("Приложения  •  ${selectedPackages().size}", CARD_LIGHT) { showAppPicker() }
        page.addView(appPickerButton, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(8) })
        page.addView(label("МОИ ПРОФИЛИ", 11f, MUTED, true).apply {
            letterSpacing = 0.12f
            setPadding(0, dp(22), 0, dp(10))
        })

        val scroll = ScrollView(this).apply { isFillViewport = true }
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        profileList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        detailPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(profileList)
        scroll.addView(content)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        page.addView(label(
            "Профили передаются в оригинальный менеджер ClashMetaForAndroid. VPN работает через штатную TunService и Mihomo Core.",
            11f, MUTED
        ).apply { setPadding(0, dp(12), 0, 0) })
        setContentView(page)
        refreshProfiles()
        val filter = IntentFilter().apply {
            addAction(Intents.ACTION_CLASH_STARTED)
            addAction(Intents.ACTION_CLASH_STOPPED)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(serviceReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(serviceReceiver, filter)
        }
        serviceReceiverRegistered = true
    }

    override fun onDestroy() {
        if (serviceReceiverRegistered) unregisterReceiver(serviceReceiver)
        super.onDestroy()
    }

    private fun setConnectionState(message: String, loading: Boolean) {
        runOnUiThread {
            connectionStatus.text = message
            connectionStatus.setTextColor(if (loading) ACCENT else MUTED)
            connectionProgress.visibility = if (loading) View.VISIBLE else View.GONE
            isVpnBusy = loading
            updateVpnToggle()
        }
    }

    private fun updateVpnToggle() {
        if (!::vpnToggleButton.isInitialized) return
        vpnToggleButton.isEnabled = !isVpnBusy
        vpnToggleButton.alpha = if (isVpnBusy) 0.65f else 1f
        vpnToggleButton.background = oval(
            when {
                isVpnBusy -> CARD_LIGHT
                isVpnConnected -> DANGER_BG
                else -> ACCENT
            }
        )
        vpnToggleButton.contentDescription = when {
            isVpnBusy -> "VPN выполняет операцию"
            isVpnConnected -> "Отключить VPN"
            else -> "Подключить VPN"
        }
        val caption = (vpnToggleButton.parent as? LinearLayout)?.getChildAt(1) as? TextView
        caption?.apply {
            text = when {
                isVpnBusy -> "ПОДОЖДИ…"
                isVpnConnected -> "ПОДКЛЮЧЕНО"
                else -> "ОТКЛЮЧЕНО"
            }
            setTextColor(when {
                isVpnBusy -> ACCENT
                isVpnConnected -> SUCCESS
                else -> MUTED
            })
        }
    }

    private fun requestVpnService() {
        setConnectionState("Проверка разрешений Android…", true)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                REQUEST_NOTIFICATIONS
            )
            return
        }
        if (!notificationsCanAppear()) {
            showNotificationSettingsDialog()
            setConnectionState("Включи уведомления WyT Mihomo в настройках Android", false)
            return
        }
        requestVpnPermission()
    }

    private fun notificationsCanAppear(): Boolean {
        val manager = getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = manager.getNotificationChannel("clash_status_channel")
            if (channel != null && channel.importance == NotificationManager.IMPORTANCE_NONE) {
                return false
            }
        }
        return true
    }

    private fun showNotificationSettingsDialog() {
        AlertDialog.Builder(this)
            .setTitle("Уведомления отключены")
            .setMessage("Android скрывает уведомление VPN, пока уведомления приложения или канал Clash не разрешены. Включи их, затем снова нажми «Подключить».")
            .setNegativeButton("Не сейчас", null)
            .setPositiveButton("Настройки") { _, _ ->
                val manager = getSystemService(NotificationManager::class.java)
                val channel = if (Build.VERSION.SDK_INT >= 26) {
                    manager.getNotificationChannel("clash_status_channel")
                } else null
                val settingsIntent = if (
                    Build.VERSION.SDK_INT >= 26 &&
                    channel != null &&
                    channel.importance == NotificationManager.IMPORTANCE_NONE
                ) {
                    Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                        .putExtra(Settings.EXTRA_CHANNEL_ID, "clash_status_channel")
                } else if (Build.VERSION.SDK_INT >= 26) {
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                } else {
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                }
                runCatching { startActivity(settingsIntent) }
                    .onFailure {
                        startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                        )
                    }
            }
            .show()
    }

    private fun requestVpnPermission() {
        setConnectionState("Ожидание разрешения VPN…", true)
        val consent = VpnService.prepare(this)
        if (consent != null) startActivityForResult(consent, REQUEST_VPN) else startVpnService()
    }

    @Deprecated("Deprecated in Android API")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_NOTIFICATIONS) {
            val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
            if (granted && notificationsCanAppear()) {
                requestVpnPermission()
            } else {
                setConnectionState("Разреши уведомления, чтобы VPN отображался в шторке", false)
                showNotificationSettingsDialog()
            }
        }
    }

    private fun startVpnService() {
        val file = selectedProfile
        if (file == null || !file.isFile) {
            setConnectionState("Сначала выбери YAML-профиль", false)
            Toast.makeText(this, "Сначала выбери YAML-профиль", Toast.LENGTH_LONG).show()
            return
        }

        setConnectionState("Подготовка профиля Mihomo…", true)
        Thread({
            try {
                runBlocking(Dispatchers.IO) {
                    val mappingKey = "upstream_profile_${file.name}"
                    prefs.getString(mappingKey, null)?.let { previous ->
                        runCatching { upstreamProfiles.delete(UUID.fromString(previous)) }
                    }

                    val uuid = upstreamProfiles.create(Profile.Type.File, file.nameWithoutExtension, "")
                    val config = File(filesDir, "pending/$uuid/config.yaml")
                    check(config.parentFile?.isDirectory == true) { "Не создан каталог профиля Mihomo" }
                    config.writeText(file.readText(Charsets.UTF_8), Charsets.UTF_8)

                    upstreamProfiles.commit(uuid)
                    val imported = upstreamProfiles.queryByUUID(uuid)
                        ?: error("Mihomo не сохранил импортированный профиль")
                    upstreamProfiles.setActive(imported)

                    val selected = selectedPackages()
                    ServiceStore(this@MainActivity).apply {
                        accessControlPackages = selected
                        accessControlMode = if (selected.isEmpty()) {
                            AccessControlMode.AcceptAll
                        } else {
                            AccessControlMode.AcceptSelected
                        }
                    }
                    prefs.edit().putString(mappingKey, uuid.toString()).apply()
                }

                runOnUiThread { setConnectionState("Запуск VPN-службы…", true) }
                val service = Intent(this, TunService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(service)
                } else {
                    startService(service)
                }
                runOnUiThread {
                    setConnectionState("Команда запуска отправлена. Ожидание ответа службы…", true)
                    Toast.makeText(
                        this,
                        "Профиль передан оригинальной VPN-службе Mihomo",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    setConnectionState("Ошибка запуска: ${e.message ?: "неизвестная ошибка"}", false)
                    Toast.makeText(
                        this,
                        "Не удалось подготовить профиль: ${e.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }, "wyt-profile-prepare").start()
    }

    private fun stopVpnService() {
        setConnectionState("Остановка VPN…", true)
        sendBroadcast(Intent(Intents.ACTION_CLASH_REQUEST_STOP).setPackage(packageName))

        // Fallback на случай, если внутренний stop-broadcast не дошёл до CloseModule.
        Handler(Looper.getMainLooper()).postDelayed({
            if (isVpnBusy && isVpnConnected) {
                stopService(Intent(this, TunService::class.java))
                Handler(Looper.getMainLooper()).postDelayed({
                    if (isVpnBusy) {
                        isVpnConnected = false
                        prefs.edit().putBoolean("vpn_connected", false).apply()
                        setConnectionState("VPN остановлен", false)
                    }
                }, 2500)
            }
        }, 2500)

        Toast.makeText(this, "Остановка VPN запрошена", Toast.LENGTH_SHORT).show()
    }
    private data class LaunchableApp(
        val packageName: String,
        val title: String,
        val icon: android.graphics.drawable.Drawable
    )

    private fun selectedPackages(): MutableSet<String> =
        prefs.getStringSet("selected_app_packages", emptySet())?.toMutableSet() ?: mutableSetOf()

    @Suppress("DEPRECATION")
    private fun loadLaunchableApps(): List<LaunchableApp> {
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val results: List<ResolveInfo> = if (Build.VERSION.SDK_INT >= 33) {
            packageManager.queryIntentActivities(
                launcherIntent,
                android.content.pm.PackageManager.ResolveInfoFlags.of(0)
            )
        } else {
            packageManager.queryIntentActivities(launcherIntent, 0)
        }

        return results.mapNotNull { info ->
            val activityInfo = info.activityInfo ?: return@mapNotNull null
            val pkg = activityInfo.packageName
            if (pkg == packageName) return@mapNotNull null
            val title = info.loadLabel(packageManager)?.toString()?.takeIf { it.isNotBlank() } ?: pkg
            LaunchableApp(pkg, title, info.loadIcon(packageManager))
        }.distinctBy { it.packageName }
            .sortedBy { it.title.lowercase(Locale.ROOT) }
    }

    private fun showAppPicker() {
        val workingSelection = selectedPackages()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val search = EditText(this).apply {
            hint = "Поиск приложений"
            setSingleLine(true)
            textSize = 15f
            setTextColor(TEXT)
            setHintTextColor(MUTED)
            background = rounded(CARD_LIGHT, 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        root.addView(search, matchWrap())
        val counter = label("Выбрано: ${workingSelection.size}", 12f, MUTED).apply {
            setPadding(0, dp(10), 0, dp(8))
        }
        root.addView(counter)
        val loading = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(12))
        }
        val spinner = ProgressBar(this)
        loading.addView(spinner, LinearLayout.LayoutParams(dp(24), dp(24)).apply {
            marginEnd = dp(10)
        })
        loading.addView(label("Загружаю приложения…", 13f, MUTED))
        root.addView(loading)
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(rows)
        }
        root.addView(scroll, LinearLayout.LayoutParams(-1, dp(390)))

        var apps: List<LaunchableApp> = emptyList()
        var appsLoaded = false

        fun renderRows(query: String) {
            if (!appsLoaded) return
            rows.removeAllViews()
            val filtered = apps.filter {
                it.title.contains(query, ignoreCase = true) ||
                    it.packageName.contains(query, ignoreCase = true)
            }
            if (filtered.isEmpty()) {
                rows.addView(label("Приложения не найдены", 13f, MUTED).apply {
                    setPadding(dp(4), dp(18), dp(4), dp(18))
                })
                return
            }
            filtered.forEach { app ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(5), 0, dp(5))
                }
                val icon = ImageView(this).apply {
                    setImageDrawable(app.icon)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }
                row.addView(icon, LinearLayout.LayoutParams(dp(38), dp(38)).apply {
                    marginEnd = dp(10)
                })
                val names = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                }
                names.addView(label(app.title, 14f, TEXT, true))
                names.addView(label(app.packageName, 10f, MUTED))
                row.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
                val check = CheckBox(this).apply {
                    buttonTintList = android.content.res.ColorStateList.valueOf(ACCENT)
                    isChecked = workingSelection.contains(app.packageName)
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) workingSelection.add(app.packageName)
                        else workingSelection.remove(app.packageName)
                        counter.text = "Выбрано: ${workingSelection.size}"
                    }
                }
                row.addView(check)
                row.setOnClickListener { check.isChecked = !check.isChecked }
                rows.addView(row)
                rows.addView(View(this).apply { setBackgroundColor(CARD_LIGHT) },
                    LinearLayout.LayoutParams(-1, dp(1)))
            }
        }

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                renderRows(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        val dialog = AlertDialog.Builder(this)
            .setTitle("Выбор приложений")
            .setView(root)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Сохранить") { _, _ ->
                prefs.edit().putStringSet("selected_app_packages", workingSelection.toSet()).apply()
                appPickerButton?.text = "Приложения  •  ${workingSelection.size}"
                Toast.makeText(this, "Сохранён выбор: ${workingSelection.size}", Toast.LENGTH_SHORT).show()
            }
            .create()
        dialog.show()

        Thread({
            val loaded = launchableAppsCache ?: synchronized(this) {
                launchableAppsCache ?: loadLaunchableApps().also { launchableAppsCache = it }
            }
            runOnUiThread {
                if (!dialog.isShowing) return@runOnUiThread
                apps = loaded
                appsLoaded = true
                loading.visibility = View.GONE
                renderRows(search.text?.toString().orEmpty())
            }
        }, "wyt-app-list-loader").start()
    }

    private fun openPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(intent, REQUEST_OPEN)
    }

    @Deprecated("Deprecated in Android API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_VPN) {
            if (resultCode == RESULT_OK) startVpnService()
            else {
                setConnectionState("Разрешение VPN не выдано", false)
                Toast.makeText(this, "Разрешение VPN не выдано", Toast.LENGTH_SHORT).show()
            }
            return
        }
        if (requestCode != REQUEST_OPEN || resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Не удалось прочитать файл")
            require(bytes.isNotEmpty()) { "Файл пустой" }
            require(bytes.size <= MAX_CONFIG_BYTES) { "Файл больше 2 МБ" }
            val yamlText = bytes.toString(Charsets.UTF_8)
            val parsed = parseConfig(yamlText)
            val displayName = queryDisplayName(uri)
            val sourceName = (displayName
                ?: Uri.decode(uri.lastPathSegment ?: "profile").substringAfterLast('/'))
                .substringBeforeLast('.', "profile")
                .replace(Regex("[^A-Za-zА-Яа-яЁё0-9 _.-]"), "_")
                .trim()
                .take(48)
                .ifBlank { "Профиль" }
            val baseFileName = sourceName
            var target = File(profileDir, "$baseFileName.yaml")
            var suffix = 2
            while (target.exists()) {
                target = File(profileDir, "$baseFileName ($suffix).yaml")
                suffix++
            }
            target.writeText(yamlText, Charsets.UTF_8)
            prefs.edit().putString("selected_profile", target.name).apply()
            selectedProfile = target
            refreshProfiles()
            Toast.makeText(this, "Профиль «$sourceName» импортирован", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            showImportError(e)
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) cursor.getString(index)?.takeIf { it.isNotBlank() } else null
                } else null
            }
    }

    private fun powerIconDrawable(): Drawable = object : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = dp(4).toFloat()
            strokeCap = Paint.Cap.ROUND
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            val side = minOf(b.width(), b.height()).toFloat()
            val cx = b.exactCenterX()
            val cy = b.exactCenterY()
            val radius = side * 0.34f
            canvas.drawArc(RectF(cx - radius, cy - radius, cx + radius, cy + radius), 135f, 270f, false, paint)
            canvas.drawLine(cx, cy - side * 0.43f, cx, cy + side * 0.02f, paint)
        }

        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) { paint.colorFilter = colorFilter }
        @Deprecated("Deprecated in Android API")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        override fun getIntrinsicWidth(): Int = dp(44)
        override fun getIntrinsicHeight(): Int = dp(44)
    }

    private fun parseConfig(text: String): Map<*, *> {
        require(text.isNotBlank()) { "Файл пустой" }
        val options = LoaderOptions().apply {
            setAllowDuplicateKeys(false)
            setMaxAliasesForCollections(50)
        }
        val parsed = Yaml(SafeConstructor(options)).load<Any?>(text)
        require(parsed is Map<*, *>) { "Корень YAML должен быть объектом" }
        return parsed
    }

    private fun refreshProfiles() {
        profileList.removeAllViews()
        val files = profileDir.listFiles { f -> f.isFile && f.extension.lowercase(Locale.ROOT) in listOf("yaml", "yml") }
            ?.sortedByDescending { it.lastModified() } ?: emptyList()
        if (files.isEmpty()) {
            profileList.addView(emptyCard())
            detailPanel.removeAllViews()
            return
        }
        val saved = prefs.getString("selected_profile", null)
        selectedProfile = files.firstOrNull { it.name == saved } ?: files.first()
        if (selectedProfile?.name != saved) {
            prefs.edit().putString("selected_profile", selectedProfile?.name).apply()
        }
        files.forEach { file -> profileList.addView(profileCard(file)) }
        renderDetails(selectedProfile!!)
    }

    private fun emptyCard(): View {
        val box = card()
        box.addView(label("Пока нет профилей", 17f, TEXT, true))
        box.addView(label("Импортируй YAML-файл Clash или Mihomo. Он сохранится в приложении.", 13f, MUTED)
            .apply { setPadding(0, dp(6), 0, 0) })
        return box
    }

    private fun profileCard(file: File): View {
        val selected = file.name == selectedProfile?.name
        val box = card().apply {
            background = rounded(if (selected) CARD_ACTIVE else CARD, 16)
            setOnClickListener {
                selectedProfile = file
                prefs.edit().putString("selected_profile", file.name).apply()
                refreshProfiles()
            }
        }
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val name = label(file.nameWithoutExtension, 15f, TEXT, true)
        line.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
        if (selected) line.addView(label("ВЫБРАН", 10f, ACCENT, true))
        box.addView(line)
        box.addView(label(
            "${formatBytes(file.length())}  •  ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(file.lastModified()))}",
            11f, MUTED
        ).apply { setPadding(0, dp(7), 0, 0) })
        return box
    }

    private fun renderDetails(file: File) {
        detailPanel.removeAllViews()
        val text = try { file.readText(Charsets.UTF_8) } catch (e: Exception) {
            detailPanel.addView(label("Не удалось открыть профиль: ${e.message}", 13f, ERROR))
            return
        }
        try {
            val config = parseConfig(text)
            val report = inspectConfig(config)
            val box = card()
            box.addView(label("ПРОВЕРКА ПРОФИЛЯ", 11f, MUTED, true))
            box.addView(label("YAML синтаксически корректен", 16f, SUCCESS, true)
                .apply { setPadding(0, dp(8), 0, dp(10)) })
            box.addView(label(report, 13f, TEXT))
            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(16), 0, 0)
            }
            actions.addView(actionButton("Поделиться", CARD_LIGHT) { shareProfile(file) },
                LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(8) })
            actions.addView(actionButton("Удалить", DANGER_BG, DANGER) { deleteProfile(file) },
                LinearLayout.LayoutParams(0, dp(46), 1f))
            box.addView(actions)
            detailPanel.addView(box)
        } catch (e: Exception) {
            val box = card()
            box.addView(label("Ошибка проверки YAML", 16f, ERROR, true))
            box.addView(label(formatError(e), 13f, TEXT).apply { setPadding(0, dp(8), 0, 0) })
            box.addView(actionButton("Удалить профиль", DANGER_BG, DANGER) { deleteProfile(file) }
                .apply { setPadding(0, dp(12), 0, 0) })
            detailPanel.addView(box)
        }
    }

    private fun inspectConfig(config: Map<*, *>): String {
        val known = listOf("proxies", "proxy-groups", "rules", "port", "socks-port", "mixed-port", "dns", "tun", "mode")
        val present = known.filter { config.containsKey(it) }
        val out = StringBuilder()
        fun countList(key: String, title: String) {
            if (!config.containsKey(key)) return
            val value = config[key]
            if (value is List<*>) {
                out.append("$title: ${value.size}\n")
                value.forEachIndexed { index, item ->
                    if (item !is Map<*, *> && item !is String) {
                        out.append("  Предупреждение: элемент ${index + 1} имеет неожиданный тип\n")
                    }
                }
            } else {
                out.append("Предупреждение: $key должен быть списком\n")
            }
        }
        countList("proxies", "Прокси")
        countList("proxy-groups", "Группы прокси")
        countList("rules", "Правила")
        if (present.isEmpty()) {
            out.append("Не найдены типичные поля Clash/Mihomo. Проверь формат файла.")
        } else if (out.isEmpty()) {
            out.append("Найдены поля: ${present.joinToString(", ")}")
        }
        out.append("\n\nЭто структурная проверка, не проверка подключения.")
        return out.toString().trim()
    }

    private fun logcatCard(): View {
        val box = card()
        box.addView(label("ЖУРНАЛ ПРИЛОЖЕНИЯ", 11f, MUTED, true))
        box.addView(label("Последние сообщения logcat процессов приложения", 12f, MUTED)
            .apply { setPadding(0, dp(5), 0, dp(10)) })
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(actionButton("Обновить", CARD_LIGHT) { refreshLogcat() },
            LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
        actions.addView(actionButton("Копировать", CARD_LIGHT) { copyLogcat() },
            LinearLayout.LayoutParams(0, dp(44), 1f))
        box.addView(actions)
        logOutput = label("Нажми «Обновить», чтобы получить журнал.", 10f, MUTED).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(0, dp(12), 0, 0)
        }
        val logScroll = ScrollView(this).apply {
            isFillViewport = false
            addView(logOutput)
        }
        box.addView(logScroll, LinearLayout.LayoutParams(-1, dp(220)))
        return box
    }

    private fun readLogcat(): String {
        return try {
            val process = ProcessBuilder("logcat", "-d", "-v", "threadtime", "-t", "500")
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            process.waitFor()
            output.takeLast(50_000).ifBlank { "Logcat пуст. Проверь, что приложение уже запускало VPN." }
        } catch (e: Exception) {
            "Не удалось прочитать logcat: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    private fun refreshLogcat() {
        logOutput.text = "Чтение журнала…"
        Thread({
            val logs = readLogcat()
            runOnUiThread { logOutput.text = logs }
        }, "wyt-logcat-reader").start()
    }

    private fun copyLogcat() {
        val current = logOutput.text?.toString().orEmpty()
        if (current.isBlank() || current.startsWith("Нажми «Обновить»")) {
            refreshLogcat()
            Toast.makeText(this, "Сначала обновляю журнал. Нажми «Копировать» ещё раз.", Toast.LENGTH_LONG).show()
            return
        }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("wVless logcat", current))
        Toast.makeText(this, "Журнал скопирован", Toast.LENGTH_SHORT).show()
    }

    private fun shareProfile(file: File) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            putExtra(Intent.EXTRA_TEXT, file.readText(Charsets.UTF_8))
        }
        startActivity(Intent.createChooser(send, "Поделиться конфигурацией"))
    }

    private fun deleteProfile(file: File) {
        file.delete()
        val mappingKey = "upstream_profile_${file.name}"
        val upstreamId = prefs.getString(mappingKey, null)
        prefs.edit().remove(mappingKey).remove("selected_profile").apply()
        if (upstreamId != null) {
            Thread({
                runCatching {
                    runBlocking(Dispatchers.IO) {
                        upstreamProfiles.delete(UUID.fromString(upstreamId))
                    }
                }
            }, "wyt-profile-delete").start()
        }
        selectedProfile = null
        refreshProfiles()
        Toast.makeText(this, "Профиль удалён", Toast.LENGTH_SHORT).show()
    }

    private fun showImportError(error: Exception) {
        val message = formatError(error)
        val box = card()
        box.addView(label("Не удалось импортировать YAML", 16f, ERROR, true))
        box.addView(label(message, 13f, TEXT).apply { setPadding(0, dp(8), 0, 0) })
        detailPanel.removeAllViews()
        detailPanel.addView(box)
    }

    private fun formatError(error: Exception): String {
        if (error is MarkedYAMLException) {
            val mark = error.problemMark ?: error.contextMark
            if (mark != null) {
                val detail = error.problem ?: error.message ?: "Некорректный YAML"
                return "$detail\nСтрока: ${mark.line + 1}, столбец: ${mark.column + 1}"
            }
        }
        return error.message ?: "Не удалось разобрать файл"
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))
        background = rounded(CARD, 16)
        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.bottomMargin = dp(10)
        layoutParams = lp
    }

    private fun label(value: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setLineSpacing(dp(2).toFloat(), 1f)
        }

    private fun actionButton(
        title: String,
        backgroundColor: Int,
        textColor: Int = TEXT,
        action: () -> Unit
    ) = Button(this).apply {
        text = title
        textSize = 14f
        isAllCaps = false
        setTextColor(textColor)
        background = rounded(backgroundColor, 14)
        setOnClickListener { action() }
        minHeight = dp(46)
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun oval(color: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

    private fun matchWrap() = LinearLayout.LayoutParams(-1, -2)
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    private fun formatBytes(bytes: Long): String =
        if (bytes < 1024) "$bytes Б" else String.format(Locale.getDefault(), "%.1f КБ", bytes / 1024.0)

    companion object {
        private const val REQUEST_OPEN = 41
        private const val REQUEST_VPN = 42
        private const val REQUEST_NOTIFICATIONS = 43
        private const val MAX_CONFIG_BYTES = 2 * 1024 * 1024
        private val BG = Color.rgb(13, 17, 25)
        private val CARD = Color.rgb(25, 32, 44)
        private val CARD_ACTIVE = Color.rgb(24, 48, 57)
        private val CARD_LIGHT = Color.rgb(42, 52, 68)
        private val TEXT = Color.rgb(238, 243, 250)
        private val MUTED = Color.rgb(151, 164, 181)
        private val ACCENT = Color.rgb(69, 211, 170)
        private val SUCCESS = Color.rgb(83, 218, 164)
        private val ERROR = Color.rgb(255, 115, 115)
        private val DANGER = Color.rgb(255, 150, 150)
        private val DANGER_BG = Color.rgb(75, 38, 46)
    }
}
