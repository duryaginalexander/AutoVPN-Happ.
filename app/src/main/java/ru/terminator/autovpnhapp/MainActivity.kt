package ru.terminator.autovpnhapp

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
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
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var count: TextView
    private val requestCode = 701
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
    private fun actionButton(title: String, action: () -> Unit) = Button(this).apply {
        text = title
        isAllCaps = false
        textSize = 14f
        setTextColor(Color.WHITE)
        background = bg(Color.rgb(75, 85, 99), 12)
        minWidth = dp(210)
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
                        (getChildAt(i) as? TextView)?.setTextColor(Color.WHITE)
                    }
                }
                fixVisibleText()
                setOnScrollListener(object : android.widget.AbsListView.OnScrollListener {
                    override fun onScrollStateChanged(view: android.widget.AbsListView?, scrollState: Int) = Unit
                    override fun onScroll(view: android.widget.AbsListView?, firstVisibleItem: Int, visibleItemCount: Int, totalItemCount: Int) {
                        fixVisibleText()
                    }
                })
            }
        }
        dialog.show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(17, 24, 39)
        window.navigationBarColor = Color.rgb(17, 24, 39)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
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

        fun addAction(title: String, action: () -> Unit) {
            page.addView(actionButton(title, action), LinearLayout.LayoutParams(-2, dp(48)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(10)
            })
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
        addAction("Целевые приложения") { showTargetPicker() }

        count = label("", 12f, Color.rgb(156, 163, 175))
        count.gravity = Gravity.CENTER
        count.setPadding(0, dp(2), 0, dp(12))
        page.addView(count)
        addAction("Доступ к статистике") { openUsageSettings() }

        page.addView(label("Выбор приложений сохраняется автоматически.", 12f, Color.rgb(107, 114, 128)).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, 0)
        })
        setContentView(page)
        count.text = "Выбрано приложений: ${selected().size}"
    }

    override fun onResume() {
        super.onResume()
        if (::status.isInitialized) status.text = if (hasUsageAccess()) "● Доступ к статистике разрешён" else "● Требуется разрешение на статистику"
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == this.requestCode) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) startMonitoring()
            else status.text = "Уведомления запрещены. Разреши их в настройках."
        }
    }
}
