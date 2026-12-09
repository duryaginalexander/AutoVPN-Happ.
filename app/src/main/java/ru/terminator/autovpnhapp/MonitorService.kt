package ru.terminator.autovpnhapp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper

class MonitorService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val defaultTargetPackages = setOf(
        "com.openai.chatgpt",
        "com.google.android.youtube",
        "com.google.android.apps.bard",
        "org.telegram.messenger",
        "com.instagram.android"
    )

    private fun targetPackages(): Set<String> =
        prefs.getStringSet("target_packages", null)?.toSet() ?: defaultTargetPackages
    private val neutralPackages = setOf("ru.terminator.autovpnhapp", "com.happproxy", "com.android.systemui")
    private val prefs by lazy { getSharedPreferences("autovpn_state", Context.MODE_PRIVATE) }
    private var foregroundPackage: String? = null
    private var lastEventTime = 0L
    private var stopAt = 0L
    private var lastToggleAt = 0L
    private var permissionBlocked = false
    private val stopDelayMs = 15_000L
    private val channelId = "autovpn_monitor"

    private val loop = object : Runnable {
        override fun run() {
            if (permissionBlocked) return
            scan()
            if (!permissionBlocked) handler.postDelayed(this, 1500L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(1, buildNotification("Мониторинг запущен"))
        handler.post(loop)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        permissionBlocked = false
        handler.removeCallbacks(loop)
        handler.post(loop)
        return START_STICKY
    }

    private fun scan() {
        try {
            val usage = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val now = System.currentTimeMillis()
            val begin = if (lastEventTime == 0L) now - 20_000L else lastEventTime + 1L
            val events = usage.queryEvents(begin, now)
            val event = UsageEvents.Event()

            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                when (event.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED,
                    UsageEvents.Event.MOVE_TO_FOREGROUND -> foregroundPackage = event.packageName

                    UsageEvents.Event.ACTIVITY_PAUSED,
                    UsageEvents.Event.MOVE_TO_BACKGROUND -> {
                        if (foregroundPackage == event.packageName) foregroundPackage = null
                    }
                }
                lastEventTime = maxOf(lastEventTime, event.timeStamp)
            }

            val current = foregroundPackage
            val vpnActive = isVpnActive()
            val managedVpn = prefs.getBoolean("managed_vpn", false)

            when {
                current in targetPackages() -> {
                    stopAt = 0L
                    if (!vpnActive && now - lastToggleAt >= 8_000L) {
                        sendHappToggle()
                        prefs.edit().putBoolean("managed_vpn", true).apply()
                        lastToggleAt = now
                    }
                    updateNotification("Целевое приложение: ${label(current!!)}")
                }
                current in neutralPackages -> Unit
                else -> {
                    if (stopAt == 0L) stopAt = now + stopDelayMs
                    if (now >= stopAt) {
                        if (managedVpn && vpnActive && now - lastToggleAt >= 8_000L) {
                            sendHappToggle()
                            prefs.edit().putBoolean("managed_vpn", false).apply()
                            lastToggleAt = now
                        } else if (managedVpn && !vpnActive) {
                            prefs.edit().putBoolean("managed_vpn", false).apply()
                        }
                        stopAt = 0L
                        updateNotification(if (managedVpn) "Автоматическое отключение запрошено" else "Нет целевых приложений; ручной VPN не трогаем")
                    } else {
                        updateNotification("Нет целевых приложений; активно: ${current ?: "неизвестно"}; проверка через 15 секунд")
                    }
                }
            }
        } catch (e: SecurityException) {
            permissionBlocked = true
            updateNotification("Нет доступа к статистике. Открой AutoVPN Happ и выдай разрешение «Доступ к данным об использовании». Затем перезапусти мониторинг.")
        } catch (e: Exception) {
            val detail = (e.message ?: "без описания").take(100)
            updateNotification("Ошибка статистики: ${e.javaClass.simpleName}: $detail")
        }
    }

    private fun isVpnActive(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return cm.allNetworks.any { network ->
            cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }
    }

    private fun sendHappToggle() {
        val intent = Intent("com.happproxy.action.widget.click").setPackage("com.happproxy")
        sendBroadcast(intent)
    }

    private fun label(pkg: String): String = when (pkg) {
        "com.openai.chatgpt" -> "ChatGPT"
        "com.google.android.youtube" -> "YouTube"
        "com.google.android.apps.bard" -> "Gemini"
        "org.telegram.messenger" -> "Telegram"
        "com.instagram.android" -> "Instagram"
        else -> pkg
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(channelId, "AutoVPN monitor", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(message: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, channelId)
                .setContentTitle("AutoVPN Happ")
                .setContentText(message)
                .setStyle(Notification.BigTextStyle().bigText(message))
                .setSmallIcon(android.R.drawable.ic_lock_lock)
                .setContentIntent(openIntent)
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("AutoVPN Happ")
                .setContentText(message)
                .setSmallIcon(android.R.drawable.ic_lock_lock)
                .setContentIntent(openIntent)
                .setOngoing(true)
                .build()
        }
    }

    private fun updateNotification(message: String) {
        getSystemService(NotificationManager::class.java).notify(1, buildNotification(message))
    }

    override fun onDestroy() {
        handler.removeCallbacks(loop)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}