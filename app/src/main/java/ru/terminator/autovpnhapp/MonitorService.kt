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
    companion object {
        const val ACTION_PAUSE = "ru.terminator.autovpnhapp.PAUSE"
        const val ACTION_RESUME = "ru.terminator.autovpnhapp.RESUME"
        const val ACTION_STOP = "ru.terminator.autovpnhapp.STOP"
        const val ACTION_MANUAL_CONNECT = "ru.terminator.autovpnhapp.MANUAL_CONNECT"
        const val ACTION_MANUAL_DISCONNECT = "ru.terminator.autovpnhapp.MANUAL_DISCONNECT"
        const val ACTION_AUTO = "ru.terminator.autovpnhapp.RETURN_AUTO"
        private const val NOTIFICATION_ID = 1
    }

    private val handler = Handler(Looper.getMainLooper())
    private val defaultTargetPackages = setOf(
        "com.openai.chatgpt", "com.google.android.youtube",
        "com.google.android.apps.bard", "org.telegram.messenger",
        "com.instagram.android"
    )
    private fun targetPackages(): Set<String> =
        prefs.getStringSet("target_packages", null)?.toSet() ?: defaultTargetPackages

    private val neutralPackages = setOf("ru.terminator.autovpnhapp", "com.happproxy", "com.android.systemui")
    private val prefs by lazy { getSharedPreferences("autovpn_state", Context.MODE_PRIVATE) }
    private var foregroundPackage: String? = null
    private var lastEventTime = 0L
    private var stopAt = 0L
    private var lastCommandAt = 0L
    private var pendingVpnCommand: PendingVpnCommand? = null
    private var blockedCommand: VpnCommand? = null
    private var permissionBlocked = false
    private var lastNotificationTitle: String? = null
    private var lastNotificationMessage: String? = null
    private val stopDelayMs = 15_000L
    private val commandTimeoutMs = 10_000L
    private val commandCooldownMs = 8_000L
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
        if (prefs.getLong("service_started_at", 0L) == 0L) {
            prefs.edit().putLong("service_started_at", System.currentTimeMillis()).apply()
        }
        logEvent("Служба запущена")
        startForeground(NOTIFICATION_ID, buildNotification("Автоматика активна", "Ожидаю целевые приложения"))
        handler.post(loop)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> {
                prefs.edit().putBoolean("automation_paused", true).apply()
                logEvent("Автоматика приостановлена")
                updateNotification("Автоматика на паузе", "VPN не переключается автоматически")
            }
            ACTION_RESUME, ACTION_AUTO -> {
                prefs.edit().putBoolean("automation_paused", false)
                    .putBoolean("manual_override", false).apply()
                logEvent("Автоматическое управление возобновлено")
                updateNotification("Автоматика активна", "Правила снова управляют VPN")
            }
            ACTION_MANUAL_CONNECT, ACTION_MANUAL_DISCONNECT -> {
                val connected = intent.action == ACTION_MANUAL_CONNECT
                prefs.edit().putBoolean("manual_override", true)
                    .putBoolean("manual_vpn_connected", connected).apply()
                blockedCommand = null
                stopAt = 0L
                logEvent(if (connected) "Ручное включение VPN" else "Ручное отключение VPN")
            }
            ACTION_STOP -> {
                logEvent("Служба остановлена пользователем")
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
        }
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
                    UsageEvents.Event.ACTIVITY_RESUMED, UsageEvents.Event.MOVE_TO_FOREGROUND ->
                        foregroundPackage = event.packageName
                    UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.MOVE_TO_BACKGROUND ->
                        if (foregroundPackage == event.packageName) foregroundPackage = null
                }
                lastEventTime = maxOf(lastEventTime, event.timeStamp)
            }

            val current = foregroundPackage
            val previousObserved = prefs.getString("last_observed_package", null)
            if (current != previousObserved) {
                val packageValue = current ?: ""
                val isTarget = current != null && current in targetPackages()
                prefs.edit()
                    .putString("last_observed_package", packageValue)
                    .putBoolean("last_observed_is_target", isTarget)
                    .apply()
                if (current != null) {
                    logEvent("Активное приложение: ${label(current)} · $current · ${if (isTarget) "цель" else "не цель"}")
                } else {
                    logEvent("Активное приложение не определено")
                }
            }
            val vpnActive = isVpnActive()
            reconcileVpnCommand(vpnActive, now)

            if (prefs.getBoolean("manual_override", false)) {
                val desired = prefs.getBoolean("manual_vpn_connected", false)
                if (vpnActive == desired) {
                    updateNotification("Ручное управление", if (vpnActive) "VPN включён вручную" else "VPN выключен вручную")
                } else {
                    requestVpnCommand(if (desired) VpnCommand.CONNECT else VpnCommand.DISCONNECT, now)
                }
                return
            }

            if (prefs.getBoolean("automation_paused", false)) {
                updateNotification("Автоматика на паузе", if (vpnActive) "VPN включён; автоматические переключения приостановлены" else "VPN выключен; автоматические переключения приостановлены")
                return
            }

            val managedVpn = prefs.getBoolean("managed_vpn", false)
            when {
                current in targetPackages() -> {
                    stopAt = 0L
                    if (!profileAllowsCurrentNetwork()) {
                        if (managedVpn && vpnActive) requestVpnCommand(VpnCommand.DISCONNECT, now)
                        else updateNotification("Профиль сети не разрешает VPN", "Целевое приложение: ${label(current!!)}")
                        return
                    }
                    if (blockedCommand == VpnCommand.DISCONNECT) blockedCommand = null
                    when {
                        pendingVpnCommand?.command == VpnCommand.CONNECT ->
                            updateNotification("Подключаем VPN", "Ожидаем подтверждение Happ")
                        !vpnActive && blockedCommand != VpnCommand.CONNECT ->
                            requestVpnCommand(VpnCommand.CONNECT, now)
                        !vpnActive ->
                            updateNotification("Не удалось подключить VPN", "Повтор заблокирован до смены состояния")
                        else -> updateNotification("VPN включён", "Активно приложение: ${label(current!!)}")
                    }
                }
                current in neutralPackages -> Unit
                else -> {
                    if (stopAt == 0L) stopAt = now + stopDelayMs
                    if (now >= stopAt) {
                        when {
                            pendingVpnCommand != null ->
                                updateNotification("Завершаем переключение", "Ожидаем ответ Happ")
                            managedVpn && vpnActive -> requestVpnCommand(VpnCommand.DISCONNECT, now)
                            managedVpn -> {
                                prefs.edit().putBoolean("managed_vpn", false).apply()
                                blockedCommand = null
                                updateNotification("VPN выключен", "Автоматика готова к следующему запуску")
                            }
                            else -> updateNotification("Ожидание", if (vpnActive) "Ручной VPN не трогаем" else "Нет активных целевых приложений")
                        }
                        stopAt = 0L
                    } else {
                        updateNotification("Ожидание отключения", "Нет целевых приложений · ждём 15 секунд перед отключением")
                    }
                }
            }
        } catch (e: SecurityException) {
            permissionBlocked = true
            updateNotification("Требуется разрешение", "Открой AutoVPN Happ и разреши доступ к статистике использования")
            logEvent("Потерян доступ к статистике использования")
        } catch (e: Exception) {
            updateNotification("Ошибка мониторинга", e.javaClass.simpleName + ": " + (e.message ?: "без описания").take(70))
        }
    }

    private fun profileAllowsCurrentNetwork(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val networks = cm.allNetworks
        var wifi = false
        var mobile = false
        for (network in networks) {
            val caps = cm.getNetworkCapabilities(network) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) wifi = true
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) mobile = true
        }
        if (!wifi && !mobile) return true
        return (wifi && prefs.getBoolean("profile_wifi_enabled", true)) ||
            (mobile && prefs.getBoolean("profile_mobile_enabled", true))
    }

    private fun requestVpnCommand(command: VpnCommand, now: Long) {
        if (pendingVpnCommand != null || blockedCommand == command) return
        if (now - lastCommandAt < commandCooldownMs) return
        sendHappToggle()
        pendingVpnCommand = PendingVpnCommand(command, now)
        lastCommandAt = now
        updateNotification(if (command == VpnCommand.CONNECT) "Подключаем VPN" else "Отключаем VPN", "Ожидаем подтверждение Happ")
    }

    private fun reconcileVpnCommand(vpnActive: Boolean, now: Long) {
        val pending = pendingVpnCommand
        if (pending != null && vpnActive == pending.command.expectedConnected) {
            confirmVpnCommand(pending.command)
            pendingVpnCommand = null
            blockedCommand = null
            return
        }
        val blocked = blockedCommand
        if (blocked != null && vpnActive == blocked.expectedConnected) {
            confirmVpnCommand(blocked)
            blockedCommand = null
            return
        }
        if (pending != null && now - pending.requestedAtMillis >= commandTimeoutMs) {
            pendingVpnCommand = null
            blockedCommand = pending.command
            updateNotification("Не удалось подтвердить VPN", "Повторная команда заблокирована во избежание двойного переключения")
            logEvent("Тайм-аут подтверждения команды ${pending.command}")
        }
    }

    private fun confirmVpnCommand(command: VpnCommand) {
        prefs.edit().putBoolean("managed_vpn", command == VpnCommand.CONNECT).apply()
        logEvent(if (command == VpnCommand.CONNECT) "VPN подключён" else "VPN отключён")
    }

    private fun isVpnActive(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return cm.allNetworks.any { network ->
            cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }
    }

    private fun sendHappToggle() {
        sendBroadcast(Intent("com.happproxy.action.widget.click").setPackage("com.happproxy"))
    }

    private fun label(pkg: String): String = when (pkg) {
        "com.openai.chatgpt" -> "ChatGPT"
        "com.google.android.youtube" -> "YouTube"
        "com.google.android.apps.bard" -> "Gemini"
        "org.telegram.messenger" -> "Telegram"
        "com.instagram.android" -> "Instagram"
        else -> try {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (_: Exception) { "Приложение" }
    }

    private fun logEvent(value: String) {
        val now = System.currentTimeMillis()
        val old = prefs.getString("event_log", "") ?: ""
        val lines = (old.lines().filter { it.isNotBlank() } + "$now|$value").takeLast(60)
        prefs.edit().putString("event_log", lines.joinToString("\n")).apply()
        prefs.edit().putInt("vpn_switch_count", prefs.getInt("vpn_switch_count", 0) + if (value == "VPN подключён" || value == "VPN отключён") 1 else 0).apply()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(channelId, "AutoVPN Happ", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Постоянный статус автоматического управления VPN"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun serviceAction(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, MonitorService::class.java).setAction(action)
        return PendingIntent.getService(this, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun buildNotification(title: String, message: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val paused = prefs.getBoolean("automation_paused", false)
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, channelId) else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        builder.setContentTitle(title)
            .setContentText(message)
            .setStyle(Notification.BigTextStyle().bigText(message))
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_media_pause, if (paused) "Возобновить" else "Пауза", serviceAction(if (paused) ACTION_RESUME else ACTION_PAUSE, 2))
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Остановить", serviceAction(ACTION_STOP, 3))
        return builder.build()
    }

    private fun updateNotification(title: String, message: String) {
        if (title == lastNotificationTitle && message == lastNotificationMessage) return
        lastNotificationTitle = title
        lastNotificationMessage = message
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(title, message))
    }

    override fun onDestroy() {
        handler.removeCallbacks(loop)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
