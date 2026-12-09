package ru.terminator.autovpnhapp

import android.Manifest
import android.app.Activity
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var status: TextView
    private val notificationRequestCode = 701

    private fun hasUsageAccess(): Boolean {
        return try {
            val ops = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            ops.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(),
                packageName
            ) == AppOpsManager.MODE_ALLOWED
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    private fun openUsageAccessSettings() {
        try {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        } catch (_: Exception) {
            status.text = "Не удалось открыть настройки. Открой: Настройки → Приложения → Специальный доступ → Доступ к данным об использовании."
        }
    }

    private fun startMonitoring() {
        if (!hasUsageAccess()) {
            status.text = "Нет разрешения. Включи «Разрешить доступ к статистике использования» для AutoVPN Happ, вернись сюда и запусти мониторинг."
            openUsageAccessSettings()
            return
        }
        try {
            val service = Intent(this, MonitorService::class.java)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(service) else startService(service)
            status.text = "Мониторинг запускается. Проверь уведомление AutoVPN Happ."
        } catch (e: SecurityException) {
            status.text = "Android запретил запуск службы: ${e.message ?: "SecurityException"}"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(32, 32, 32, 32)
        }
        layout.addView(TextView(this).apply {
            text = "AutoVPN Happ\n\nАвтоматически управляет VPN Happ для ChatGPT, YouTube, Gemini, Telegram и Instagram.\n\nРаботает по приложению на переднем плане. Фоновую активность других приложений не отслеживает.\n\nДля работы требуется специальное разрешение Android: доступ к статистике использования."
            textSize = 18f
        })
        status = TextView(this).apply {
            text = "Статус: ожидание"
            textSize = 14f
            setPadding(0, 24, 0, 24)
        }
        layout.addView(status)
        layout.addView(Button(this).apply {
            text = "1. Открыть разрешение статистики"
            setOnClickListener { openUsageAccessSettings() }
        })
        layout.addView(Button(this).apply {
            text = "2. Запустить мониторинг"
            setOnClickListener {
                if (Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), notificationRequestCode)
                } else {
                    startMonitoring()
                }
            }
        })
        layout.addView(Button(this).apply {
            text = "Остановить мониторинг"
            setOnClickListener {
                stopService(Intent(this@MainActivity, MonitorService::class.java))
                status.text = "Команда остановки отправлена."
            }
        })
        setContentView(layout)
    }

    override fun onResume() {
        super.onResume()
        if (::status.isInitialized) {
            status.text = if (hasUsageAccess()) {
                "Доступ к статистике: разрешён. Можно запускать мониторинг."
            } else {
                "Доступ к статистике: НЕ разрешён. Нажми кнопку 1 и включи разрешение для AutoVPN Happ."
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == notificationRequestCode) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startMonitoring()
            } else {
                status.text = "Уведомления запрещены. Разреши их в настройках приложения, затем запусти мониторинг."
            }
        }
    }
}