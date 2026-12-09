package ru.terminator.autovpnhapp

import android.app.Activity
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private fun hasUsageAccess(): Boolean {
        val ops = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        return ops.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            android.os.Process.myUid(),
            packageName
        ) == AppOpsManager.MODE_ALLOWED
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(32, 32, 32, 32)
        }
        layout.addView(TextView(this).apply {
            text = "AutoVPN Happ\n\nАвтоматически управляет VPN Happ для ChatGPT, YouTube, Gemini, Telegram и Instagram.\n\nРаботает по приложению на переднем плане. Фоновую активность других приложений не отслеживает."
            textSize = 18f
        })
        layout.addView(Button(this).apply {
            text = "1. Разрешить доступ к статистике"
            setOnClickListener { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
        })
        layout.addView(Button(this).apply {
            text = "2. Запустить мониторинг"
            setOnClickListener {
                if (!hasUsageAccess()) {
                    startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                } else {
                    val service = Intent(this@MainActivity, MonitorService::class.java)
                    if (Build.VERSION.SDK_INT >= 26) startForegroundService(service) else startService(service)
                }
            }
        })
        layout.addView(Button(this).apply {
            text = "Остановить мониторинг"
            setOnClickListener { stopService(Intent(this@MainActivity, MonitorService::class.java)) }
        })
        setContentView(layout)
    }
}
