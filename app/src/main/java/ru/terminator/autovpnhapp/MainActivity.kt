package ru.terminator.autovpnhapp

import android.Manifest
import android.app.Activity
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var count: TextView
    private lateinit var appList: LinearLayout
    private val requestCode = 701
    private val prefs by lazy { getSharedPreferences("autovpn_state", Context.MODE_PRIVATE) }
    private val defaults = setOf("com.openai.chatgpt", "com.google.android.youtube", "com.google.android.apps.bard", "org.telegram.messenger", "com.instagram.android")

    private data class AppItem(val pkg: String, val label: String, val icon: android.graphics.drawable.Drawable)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun bg(color: Int, radius: Int = 16) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }
    private fun label(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value; textSize = size; setTextColor(color); if (bold) setTypeface(typeface, Typeface.BOLD)
    }
    private fun selected(): MutableSet<String> = (prefs.getStringSet("target_packages", null)?.toMutableSet() ?: defaults.toMutableSet())
    private fun save(items: Set<String>) {
        prefs.edit().putStringSet("target_packages", items.toSet()).apply()
        if (::count.isInitialized) count.text = "Выбрано: ${items.size}"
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
        if (!hasUsageAccess()) { status.text = "Разреши доступ к статистике использования для AutoVPN Happ."; openUsageSettings(); return }
        try {
            val intent = Intent(this, MonitorService::class.java)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
            status.text = "Мониторинг запущен · настройки сохранены"
        } catch (e: SecurityException) { status.text = "Не удалось запустить службу: ${e.message ?: "SecurityException"}" }
    }
    private fun button(title: String, color: Int, action: () -> Unit) = Button(this).apply {
        text = title; isAllCaps = false; textSize = 13f; setTextColor(Color.WHITE)
        background = bg(color, 14); setPadding(dp(8), dp(6), dp(8), dp(6)); setOnClickListener { action() }
    }

    private fun installedApps(): List<AppItem> {
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packageManager.queryIntentActivities(query, 0).mapNotNull { info ->
            val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
            if (pkg == packageName) return@mapNotNull null
            try { AppItem(pkg, info.loadLabel(packageManager)?.toString() ?: pkg, info.loadIcon(packageManager)) }
            catch (_: Exception) { null }
        }.distinctBy { it.pkg }.sortedBy { it.label.lowercase() }
    }
    private fun renderApps() {
        appList.removeAllViews()
        val chosen = selected()
        val apps = installedApps()
        if (apps.isEmpty()) { appList.addView(label("Список приложений недоступен.", 14f, Color.DKGRAY)); return }
        apps.forEach { app ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(8), dp(8), dp(8)); background = bg(Color.WHITE, 13)
            }
            row.addView(ImageView(this).apply { setImageDrawable(app.icon); scaleType = ImageView.ScaleType.FIT_CENTER },
                LinearLayout.LayoutParams(dp(38), dp(38)))
            val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(4), 0) }
            names.addView(label(app.label, 14f, Color.rgb(30, 41, 59), true))
            names.addView(label(app.pkg, 10f, Color.rgb(100, 116, 139)))
            row.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(CheckBox(this).apply {
                isChecked = app.pkg in chosen
                setOnCheckedChangeListener { _, checked ->
                    val next = selected()
                    if (checked) next.add(app.pkg) else next.remove(app.pkg)
                    save(next)
                }
            })
            appList.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.rgb(241, 245, 249))
            setPadding(dp(16), dp(16), dp(16), dp(12))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(20), dp(20), dp(20))
            background = bg(Color.rgb(15, 23, 42), 22)
        }
        header.addView(label("AutoVPN Happ", 25f, Color.WHITE, true))
        header.addView(label("Автоматическое управление VPN", 13f, Color.rgb(203, 213, 225)))
        page.addView(header)

        status = label("Проверка разрешений…", 13f, Color.rgb(51, 65, 85))
        status.setPadding(dp(4), dp(12), dp(4), dp(8)); page.addView(status)

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(button("Запустить мониторинг", Color.rgb(37, 99, 235)) {
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), requestCode)
            else startMonitoring()
        }, LinearLayout.LayoutParams(0, dp(50), 1f))
        actions.addView(button("Остановить", Color.rgb(71, 85, 105)) {
            stopService(Intent(this, MonitorService::class.java)); status.text = "Мониторинг остановлен"
        }, LinearLayout.LayoutParams(0, dp(50), 1f).apply { leftMargin = dp(8) })
        page.addView(actions)

        val heading = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(18), 0, dp(6)) }
        heading.addView(label("Целевые приложения", 18f, Color.rgb(15, 23, 42), true), LinearLayout.LayoutParams(0, -2, 1f))
        count = label("", 12f, Color.rgb(37, 99, 235), true); heading.addView(count); page.addView(heading)
        page.addView(label("Отметь приложения, при запуске которых VPN должен включаться. Выбор сохраняется автоматически.", 12f, Color.rgb(71, 85, 105)))

        val scroll = ScrollView(this).apply { clipToPadding = false; setPadding(0, dp(10), 0, dp(4)) }
        appList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(appList)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val footer = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
        footer.addView(button("Рекомендуемые", Color.rgb(100, 116, 139)) { save(defaults); renderApps() },
            LinearLayout.LayoutParams(0, dp(46), 1f))
        footer.addView(button("Доступ к статистике", Color.rgb(15, 23, 42)) { openUsageSettings() },
            LinearLayout.LayoutParams(0, dp(46), 1f).apply { leftMargin = dp(8) })
        page.addView(footer)
        setContentView(page)
        renderApps()
        count.text = "Выбрано: ${selected().size}"
    }

    override fun onResume() {
        super.onResume()
        if (::status.isInitialized) status.text = if (hasUsageAccess()) "● Доступ к статистике разрешён" else "● Требуется разрешение на статистику использования"
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == this.requestCode) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) startMonitoring()
            else status.text = "Уведомления запрещены. Разреши их в настройках."
        }
    }
}