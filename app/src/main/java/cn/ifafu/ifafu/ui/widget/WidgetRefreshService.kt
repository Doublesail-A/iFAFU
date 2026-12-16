package cn.ifafu.ifafu.ui.widget

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import cn.ifafu.ifafu.R
import cn.ifafu.ifafu.schedule.ScheduleToolsActivity

/** Visible while desktop widgets exist. Never holds a wake lock or polls the network. */
class WidgetRefreshService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val tick = Runnable { ScheduleWidget.updateAll(this) }

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "小组件实时刷新",
                NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false); setSound(null, null) })
        }
        val intent = PendingIntent.getActivity(this, 4430, Intent(this, ScheduleToolsActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_m3_calendar_month).setContentTitle("桌面课表正在更新")
            .setContentText("点按管理实时刷新与提醒").setContentIntent(intent)
            .setShowWhen(false).setOngoing(true).setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW).build()
        try {
            startForeground(4430, notification)
            active = this
        } catch (_: RuntimeException) {
            // A background-start exemption can expire between request and delivery.
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        starting = false
        if (active !== this || !enabled(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        ScheduleWidget.updateAll(this, force = intent == null)
        return if (active === this) START_STICKY else START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        if (active === this) active = null
        starting = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null

    private fun plan(deadline: Long) {
        handler.removeCallbacks(tick)
        if (ScheduleWidget.interactive(this)) {
            handler.postDelayed(tick, (deadline - System.currentTimeMillis()).coerceAtLeast(100))
        }
    }

    companion object {
        private const val CHANNEL = "desktop_clock"
        @Volatile private var active: WidgetRefreshService? = null
        @Volatile private var starting = false
        private fun prefs(context: Context) = context.getSharedPreferences(CHANNEL, MODE_PRIVATE)
        fun enabled(context: Context) = prefs(context).getBoolean("enabled", true)
        fun enable(context: Context, enabled: Boolean) {
            prefs(context).edit().putBoolean("enabled", enabled).apply()
            ScheduleWidget.updateAll(context, force = true)
        }

        @Synchronized fun sync(context: Context, installed: Boolean, deadline: Long = 0L) {
            val app = context.applicationContext
            val intent = Intent(app, WidgetRefreshService::class.java)
            if (!installed || !enabled(app)) {
                active?.let { it.handler.removeCallbacks(it.tick) }
                if (active != null || starting) app.stopService(intent)
                starting = false
                return
            }
            active?.let { it.plan(deadline); return }
            if (starting) return
            starting = true
            try {
                // Android 12+ may reject cold starts outside a user interaction.
                ContextCompat.startForegroundService(app, intent)
            } catch (_: IllegalStateException) { starting = false }
            catch (_: SecurityException) { starting = false }
        }
    }
}
