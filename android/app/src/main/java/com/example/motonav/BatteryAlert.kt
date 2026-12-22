package com.example.motonav

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat

/**
 * 版本：跟随 App 版本，见 MainActivity.kt 里的 APP_VERSION（v8.5.6 新增）
 *
 * 圆屏低电量提醒：NavService 每 60 秒调一次 tick()；
 * 圆屏已连接、电量 ≤15% 且没在充电时发一条系统通知，30 分钟内不重复；
 * 电量回升 / 插上充电后清零，下次再低还能再提醒。
 */
object BatteryAlert {
    private const val CHANNEL_ID = "battery_low"
    private const val NOTIFY_ID = 2
    private const val LOW_PCT = 15
    private const val REPEAT_MS = 30 * 60_000L
    private var lastAt = 0L

    fun tick(c: Context) {
        val pct = BleLink.screenBatteryPct
        val charging = BleLink.screenBattery.contains("⚡")
        if (pct > LOW_PCT || charging) { lastAt = 0L; return }
        if (!BleLink.isConnected || pct < 0) return
        val now = System.currentTimeMillis()
        if (lastAt != 0L && now - lastAt < REPEAT_MS) return
        lastAt = now
        try {
            val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= 26) {
                val ch = NotificationChannel(CHANNEL_ID, "圆屏低电量提醒", NotificationManager.IMPORTANCE_DEFAULT)
                ch.description = "圆屏电量低于 15% 时提醒充电"
                nm.createNotificationChannel(ch)
            }
            val open = PendingIntent.getActivity(
                c, 1,
                Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE
            )
            val n = NotificationCompat.Builder(c, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle("圆屏电量低")
                .setContentText("圆屏电量只剩 $pct%，请尽快充电")
                .setContentIntent(open)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            nm.notify(NOTIFY_ID, n)
        } catch (_: Exception) { }
    }
}
