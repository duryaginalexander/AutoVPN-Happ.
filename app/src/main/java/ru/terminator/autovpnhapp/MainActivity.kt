package ru.terminator.autovpnhapp

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.widget.CheckedTextView
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var count: TextView
    private lateinit var automationIndicator: TextView
    private val requestCode = 701
    private val exportRequestCode = 702
    private val importRequestCode = 703
    private val prefs by lazy { getSharedPreferences("autovpn_state", Context.MODE_PRIVATE) }
    private val defaults = setOf("com.openai.chatgpt", "com.google.android.youtube", "com.google.android.apps.bard", "org.telegram.messenger", "com.instagram.android")
    private data class AppItem(val pkg: String, val label: String)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun bg(color: Int, radius: Int = 14) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }
    private fun label(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value; textSize = size; setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }
    private fun selected(): MutableSet<String> = prefs.getStringSet("target_packages", null)?.toMutableSet() ?: defaults.toMutableSet()
    private fun save(items: Set<String>) {
        prefs.edit().putStringSet("target_packages", items.toSet()).apply()
        if (::count.isInitialized) count.text = "Выбрано приложений: ${items.size}"
    }
    private fun hasUsageAccess(): Boolean = try {
        val ops = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), packageName) == AppOpsManager.MODE_ALLOWED
    } catch (_: Exception) { false }

    private fun openUsageSettings() {
        try { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
        catch (_: Exception) { status.text = "Открой настройки Android → Специальный доступ → Доступ к данным об использовании." }
    }

    private fun startMonitoring() {
        if (!hasUsageAccess()) { status.text = "Нужно разрешить доступ к статистике использования."; openUsageSettings(); return }
        try {
            val intent = Intent(this, MonitorService::class.java)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
            status.text = "Служба запущена"
        } catch (e: SecurityException) { status.text = "Ошибка запуска службы: ${e.message ?: "SecurityException"}" }
    }

    private fun serviceAction(action: String) {
        try {
            val intent = Intent(this, MonitorService::class.java).setAction(action)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
            Toast.makeText(this, "Команда отправлена", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Не удалось выполнить команду: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun actionButton(title: String, action: () -> Unit) = Button(this).apply {
        text = title
        isAllCaps = false
        textSize = 14f
        setTextColor(Color.WHITE)
        background = bg(Color.rgb(75, 85, 99), 12)
        minWidth = 0
        minimumHeight = dp(46)
        setPadding(dp(18), dp(8), dp(18), dp(8))
        setOnClickListener { action() }
    }

    private fun installedApps(): List<AppItem> {
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packageManager.queryIntentActivities(query, 0).mapNotNull { info ->
            val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
            if (pkg == packageName) return@mapNotNull null
            AppItem(pkg, info.loadLabel(packageManager)?.toString() ?: pkg)
        }.distinctBy { it.pkg }.sortedBy { it.label.lowercase() }
    }

    private fun showTargetPicker() {
        val apps = installedApps()
        val chosen = selected()
        val names = apps.map { it.label }.toTypedArray()
        val checked = BooleanArray(apps.size) { apps[it].pkg in chosen }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Целевые приложения")
            .setMultiChoiceItems(names, checked) { _, which, isChecked ->
                if (isChecked) chosen.add(apps[which].pkg) else chosen.remove(apps[which].pkg)
                save(chosen)
            }
            .setPositiveButton("Готово", null)
            .setNeutralButton("Рекомендуемые") { _, _ -> save(defaults) }
            .create()
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawable(bg(Color.rgb(31, 41, 55), 18))
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(Color.WHITE)
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setTextColor(Color.LTGRAY)
            dialog.listView?.apply {
                setBackgroundColor(Color.rgb(31, 41, 55))
                fun fixVisibleText() {
                    for (i in 0 until childCount) {
                        val item = getChildAt(i)
                        (item as? TextView)?.setTextColor(Color.WHITE)
                        (item as? CheckedTextView)?.checkMarkTintList = ColorStateList.valueOf(Color.WHITE)
                    }
                }
                fixVisibleText()
                setOnScrollListener(object : android.widget.AbsListView.OnScrollListener {
                    override fun onScrollStateChanged(view: android.widget.AbsListView?, scrollState: Int) = Unit
                    override fun onScroll(view: android.widget.AbsListView?, firstVisibleItem: Int, visibleItemCount: Int, totalItemCount: Int) { fixVisibleText() }
                })
            }
        }
        dialog.show()
    }

    private fun showNetworkProfiles() {
        val names = arrayOf("Wi-Fi", "Мобильная сеть")
        val checked = booleanArrayOf(
            prefs.getBoolean("profile_wifi_enabled", true),
            prefs.getBoolean("profile_mobile_enabled", true)
        )
        AlertDialog.Builder(this)
            .setTitle("Профили подключения")
            .setMultiChoiceItems(names, checked) { _, which, value -> checked[which] = value }
            .setPositiveButton("Сохранить") { _, _ ->
                prefs.edit()
                    .putBoolean("profile_wifi_enabled", checked[0])
                    .putBoolean("profile_mobile_enabled", checked[1])
                    .apply()
                Toast.makeText(this, "Профили сохранены", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun exportSettings() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "autovpn-settings-backup.json")
        }
        startActivityForResult(intent, exportRequestCode)
    }

    private fun importSettings() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
        }
        startActivityForResult(intent, importRequestCode)
    }

    private fun writeSettingsBackup(uri: Uri) {
        try {
            val root = JSONObject()
            val values = JSONObject()
            prefs.all.forEach { (key, value) ->
                val item = JSONObject()
                when (value) {
                    is String -> { item.put("type", "string"); item.put("value", value) }
                    is Boolean -> { item.put("type", "boolean"); item.put("value", value) }
                    is Int -> { item.put("type", "int"); item.put("value", value) }
                    is Long -> { item.put("type", "long"); item.put("value", value) }
                    is Float -> { item.put("type", "float"); item.put("value", value.toDouble()) }
                    is Set<*> -> {
                        item.put("type", "stringSet")
                        item.put("value", JSONArray(value.filterIsInstance<String>()))
                    }
                }
                if (item.has("type")) values.put(key, item)
            }
            root.put("format", "autovpn-settings-v1")
            root.put("values", values)
            contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(root.toString(2)) }
                ?: throw IllegalStateException("Не удалось открыть файл")
            Toast.makeText(this, "Резервная копия настроек сохранена", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Ошибка экспорта: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun readSettingsBackup(uri: Uri) {
        try {
            val raw = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: throw IllegalStateException("Не удалось прочитать файл")
            val root = JSONObject(raw)
            require(root.optString("format") == "autovpn-settings-v1") { "Неподдерживаемый формат копии" }
            val values = root.getJSONObject("values")
            val editor = prefs.edit().clear()
            val keys = values.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val item = values.getJSONObject(key)
                when (item.getString("type")) {
                    "string" -> editor.putString(key, item.getString("value"))
                    "boolean" -> editor.putBoolean(key, item.getBoolean("value"))
                    "int" -> editor.putInt(key, item.getInt("value"))
                    "long" -> editor.putLong(key, item.getLong("value"))
                    "float" -> editor.putFloat(key, item.getDouble("value").toFloat())
                    "stringSet" -> {
                        val array = item.getJSONArray("value")
                        val set = (0 until array.length()).map { array.getString(it) }.toSet()
                        editor.putStringSet(key, set)
                    }
                }
            }
            editor.apply()
            refreshStatus()
            Toast.makeText(this, "Настройки восстановлены. Перезапусти службу мониторинга.", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Ошибка импорта: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            exportRequestCode -> writeSettingsBackup(uri)
            importRequestCode -> readSettingsBackup(uri)
        }
    }

    private fun showStatisticsAndLog() {
        val started = prefs.getLong("service_started_at", 0L)
        val uptime = if (started == 0L) "Служба ещё не запускалась" else {
            val seconds = ((System.currentTimeMillis() - started) / 1000L).coerceAtLeast(0L)
            val hours = seconds / 3600L
            val minutes = (seconds % 3600L) / 60L
            "С момента первого запуска: ${hours} ч ${minutes} мин"
        }
        val switches = prefs.getInt("vpn_switch_count", 0)
        val formatter = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        val events = (prefs.getString("event_log", "") ?: "").lines().filter { it.isNotBlank() }.takeLast(20).asReversed()
        val log = events.joinToString("\n") { line ->
            val parts = line.split("|", limit = 2)
            val time = parts.firstOrNull()?.toLongOrNull()?.let { formatter.format(Date(it)) } ?: "--:--:--"
            "$time  ${parts.getOrNull(1) ?: line}"
        }
        val observedPackage = prefs.getString("last_observed_package", "") ?: ""
        val observedLabel = if (observedPackage.isBlank()) "не определено" else try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(observedPackage, 0)).toString()
        } catch (_: Exception) { observedPackage }
        val observedTarget = observedPackage.isNotBlank() && observedPackage in selected()
        val diagnostic = "Последнее обнаруженное: $observedLabel" +
            (if (observedPackage.isNotBlank()) " ($observedPackage)" else "") +
            "\\nСовпадает с целевым списком: ${if (observedTarget) "да" else "нет"}"
        AlertDialog.Builder(this)
            .setTitle("Статистика и журнал")
            .setMessage("Переключений VPN: $switches\n$uptime\n\n$diagnostic\n\nПоследние события:\n${log.ifBlank { "Пока нет событий" }}")
            .setPositiveButton("Закрыть", null)
            .show()
    }

    private fun refreshStatus() {
        if (!::status.isInitialized) return
        val allowed = hasUsageAccess()
        val paused = prefs.getBoolean("automation_paused", false)
        val manual = prefs.getBoolean("manual_override", false)
        val automationOn = allowed && !paused && !manual
        if (::automationIndicator.isInitialized) {
            automationIndicator.text = if (automationOn) "● АВТОМАТИКА ВКЛ" else "● АВТОМАТИКА ВЫКЛ"
            automationIndicator.setTextColor(if (automationOn) Color.rgb(74, 222, 128) else Color.rgb(248, 113, 113))
        }
        status.text = when {
            !allowed -> "● Требуется разрешение на статистику"
            manual -> "● Ручное управление VPN"
            paused -> "● Автоматика приостановлена"
            else -> "● Доступ к статистике разрешён · автоматика готова"
        }
        if (::count.isInitialized) count.text = "Выбрано приложений: ${selected().size}"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(17, 24, 39)
        window.navigationBarColor = Color.rgb(17, 24, 39)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.rgb(17, 24, 39))
            setPadding(dp(20), dp(24), dp(20), dp(20))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(24), dp(20), dp(24))
            background = bg(Color.rgb(31, 41, 55), 20)
        }
        header.addView(label("AutoVPN Happ", 25f, Color.WHITE, true))
        header.addView(label("Автоматическое управление VPN", 13f, Color.rgb(156, 163, 175)))
        page.addView(header, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(20) })

        status = label("Проверка разрешений…", 13f, Color.rgb(209, 213, 219))
        status.gravity = Gravity.CENTER
        status.setPadding(dp(4), dp(4), dp(4), dp(12))
        page.addView(status)

        fun addSection(title: String) {
            page.addView(label(title, 15f, Color.rgb(209, 213, 219), true).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(12), 0, dp(8))
            })
        }
        fun addAction(title: String, action: () -> Unit) {
            page.addView(actionButton(title, action), LinearLayout.LayoutParams(-1, dp(48)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(9)
            })
        }

        addSection("Управление")
        automationIndicator = label("● АВТОМАТИКА ВЫКЛ", 13f, Color.rgb(248, 113, 113), true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(10))
        }
        page.addView(automationIndicator, LinearLayout.LayoutParams(-1, -2))
        addAction("Автоматический режим") {
            val isOn = !prefs.getBoolean("automation_paused", false) && !prefs.getBoolean("manual_override", false)
            serviceAction(if (isOn) MonitorService.ACTION_PAUSE else MonitorService.ACTION_AUTO)
            automationIndicator.text = if (isOn) "● АВТОМАТИКА ВЫКЛ" else "● АВТОМАТИКА ВКЛ"
            automationIndicator.setTextColor(if (isOn) Color.rgb(248, 113, 113) else Color.rgb(74, 222, 128))
        }
        addAction("Запуск службы") {
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), requestCode)
            else startMonitoring()
        }
        addAction("Остановка службы") {
            stopService(Intent(this, MonitorService::class.java))
            status.text = "Служба остановлена"
        }

        addSection("Ручное управление VPN")
        addAction("Включить VPN вручную") { serviceAction(MonitorService.ACTION_MANUAL_CONNECT) }
        addAction("Выключить VPN вручную") { serviceAction(MonitorService.ACTION_MANUAL_DISCONNECT) }

        addSection("Правила и профили")
        addAction("Целевые приложения") { showTargetPicker() }
        count = label("", 12f, Color.rgb(156, 163, 175))
        count.gravity = Gravity.CENTER
        count.setPadding(0, dp(2), 0, dp(8))
        page.addView(count)
        addAction("Профили Wi-Fi / мобильная сеть") { showNetworkProfiles() }

        addSection("Диагностика")
        addAction("Экспорт настроек") { exportSettings() }
        addAction("Импорт настроек") { importSettings() }
        addAction("Статистика и журнал событий") { showStatisticsAndLog() }
        addAction("Доступ к статистике") { openUsageSettings() }

        page.addView(label("Настройки сохраняются на устройстве. Сетевой трафик не анализируется.", 12f, Color.rgb(107, 114, 128)).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, 0)
        })
        val scroll = ScrollView(this).apply { isFillViewport = true; addView(page) }
        setContentView(scroll)
        count.text = "Выбрано приложений: ${selected().size}"
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == this.requestCode) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) startMonitoring()
            else status.text = "Уведомления запрещены. Разреши их в настройках."
        }
    }
}
