package cn.ifafu.ifafu.ui.widget

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.util.SizeF
import android.view.View
import android.view.ContextThemeWrapper
import android.widget.RemoteViews
import cn.ifafu.ifafu.R
import cn.ifafu.ifafu.constant.Constants
import cn.ifafu.ifafu.entity.GlobalSetting
import cn.ifafu.ifafu.schedule.ScheduleEvent
import cn.ifafu.ifafu.ui.activity.SplashActivity
import cn.ifafu.ifafu.util.ThemePreferences
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.MaterialColors
import com.google.android.material.color.utilities.Hct
import com.google.android.material.color.utilities.MaterialDynamicColors
import com.google.android.material.color.utilities.SchemeTonalSpot
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ScheduleWidget {
    const val EXTRA_EVENT = "widget_event"
    const val EXTRA_TARGET = "widget_target"
    const val ACTION_REFRESH = "cn.ifafu.ifafu.widget.REFRESH"
    private val providers = listOf(SyllabusWidget::class.java, CompactScheduleWidget::class.java,
        LargeScheduleWidget::class.java)

    fun requestUpdate(context: Context) {
        context.sendBroadcast(Intent(context, SyllabusWidget::class.java).setAction(ACTION_REFRESH))
    }

    private var lastRenderStamp: String? = null
    @Volatile private var nextClockAt = 0L
    internal fun clockTickDue(now: Long) = now >= nextClockAt
    private fun installedIds(context: Context, manager: AppWidgetManager) = providers
        .flatMap { manager.getAppWidgetIds(ComponentName(context, it)).toList() }
    fun restoreClock(context: Context) {
        val needed = installedIds(context, AppWidgetManager.getInstance(context)).isNotEmpty()
        WidgetClock.ensure(context, needed)
        // Any cold process entry can restore the cached frame immediately. This
        // must not wait for another minute broadcast or initialize repositories.
        if (needed) updateAll(context, force = true)
    }
    internal fun interactive(context: Context) =
        (context.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isInteractive

    @Synchronized fun updateAll(context: Context, force: Boolean = false) {
        val manager = AppWidgetManager.getInstance(context)
        val ids = installedIds(context, manager)
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pending = PendingIntent.getBroadcast(context, 4301,
            Intent(context, SyllabusWidget::class.java).setAction(ACTION_REFRESH),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        WidgetClock.ensure(context, ids.isNotEmpty())
        if (ids.isEmpty()) {
            alarm.cancel(pending)
            lastRenderStamp = null
            nextClockAt = Long.MAX_VALUE
            WidgetRefreshService.sync(context, false)
            return
        }
        val now = System.currentTimeMillis()
        val events = ScheduleWidgetStore.load(context)
        val time = UpcomingSchedule.nextRefresh(events, now)
        nextClockAt = time
        WidgetRefreshService.sync(context, true, time)
        // Ordinary non-wakeup alarms have no allow-while-idle quota and never wake a sleeping phone.
        try {
            if (Build.VERSION.SDK_INT < 31 || alarm.canScheduleExactAlarms()) alarm.setExact(AlarmManager.RTC, time, pending)
            else alarm.set(AlarmManager.RTC, time, pending)
        } catch (_: SecurityException) { alarm.set(AlarmManager.RTC, time, pending) }
        val visible = UpcomingSchedule.display(events, now)
        val stamp = ids.toString() + visible.joinToString { it.toString() + UpcomingSchedule.label(it, now) + UpcomingSchedule.urgent(it, now) } +
            ThemePreferences.getTheme(context) + ThemePreferences.getCourseSeed(context) + ThemePreferences.getWallpaperSeed(context) +
            UpcomingSchedule.next(events.filter { it.kind == "course" }, now)?.color + context.resources.configuration
        // TIME_TICK and the fallback deadline may coincide; send only one frame when labels changed.
        if (!force && lastRenderStamp == stamp) return
        val colors = palette(context, events, now)
        fun configured(night: Int): Context = context.createConfigurationContext(Configuration(context.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
        })
        val light = if (Build.VERSION.SDK_INT >= 31) palette(configured(Configuration.UI_MODE_NIGHT_NO), events, now) else colors
        val dark = if (Build.VERSION.SDK_INT >= 31) palette(configured(Configuration.UI_MODE_NIGHT_YES), events, now) else null
        ids.forEach { id ->
            val views = if (Build.VERSION.SDK_INT >= 31) RemoteViews(mapOf(
                SizeF(250f, 60f) to render(context, R.layout.timetable_widget, visible, light, now, dark),
                SizeF(250f, 80f) to render(context, R.layout.timetable_widget, visible, light, now, dark, roomy = true),
                SizeF(110f, 140f) to render(context, R.layout.widget_schedule_compact, visible, light, now, dark),
                SizeF(110f, 180f) to render(context, R.layout.widget_schedule_compact, visible, light, now, dark, roomy = true),
                SizeF(250f, 120f) to render(context, R.layout.widget_schedule_large, visible, light, now, dark),
                SizeF(250f, 150f) to render(context, R.layout.widget_schedule_large, visible, light, now, dark, roomy = true)
            )) else {
                val options = manager.getAppWidgetOptions(id)
                val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
                val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 60)
                render(context, layoutFor(width, height), visible, colors, now,
                    roomy = if (width >= 250) height >= if (height < 120) 80 else 150 else height >= 180)
            }
            manager.updateAppWidget(id, views)
        }
        lastRenderStamp = stamp
    }
    internal fun layoutFor(width: Int, height: Int) = when {
        width < 250 -> R.layout.widget_schedule_compact
        height >= 120 -> R.layout.widget_schedule_large
        else -> R.layout.timetable_widget
    }

    data class Colors(val surface: Int, val ink: Int, val secondary: Int, val accent: Int,
        val container: Int, val onContainer: Int, val error: Int, val errorContainer: Int, val onErrorContainer: Int, val card: Int)

    @SuppressLint("RestrictedApi")
    internal fun palette(context: Context, events: List<ScheduleEvent>, now: Long): Colors {
        val mode = ThemePreferences.getTheme(context)
        val preset = ThemePreferences.preset(mode)
        if (preset != null || mode == GlobalSetting.THEME_SYSTEM || Build.VERSION.SDK_INT < 31) {
            val themed = if (preset != null) ContextThemeWrapper(context, preset.style)
                else DynamicColors.wrapContextIfAvailable(ContextThemeWrapper(context, R.style.AppTheme))
            fun color(attr: Int) = MaterialColors.getColor(themed, attr, "desktop widget")
            return Colors(color(if (preset != null) com.google.android.material.R.attr.colorSurfaceContainerLow
                else com.google.android.material.R.attr.colorSurfaceVariant),
                color(com.google.android.material.R.attr.colorOnSurface),
                color(com.google.android.material.R.attr.colorOnSurfaceVariant),
                color(com.google.android.material.R.attr.colorPrimary),
                color(com.google.android.material.R.attr.colorSecondaryContainer),
                color(com.google.android.material.R.attr.colorOnSecondaryContainer),
                color(com.google.android.material.R.attr.colorError),
                color(com.google.android.material.R.attr.colorErrorContainer),
                color(com.google.android.material.R.attr.colorOnErrorContainer),
                color(com.google.android.material.R.attr.colorSurface))
        }
        val seed = if (mode == GlobalSetting.THEME_WALLPAPER) ThemePreferences.getWallpaperSeed(context)
            else UpcomingSchedule.next(events.filter { it.kind == "course" }, now)?.color
                ?: ThemePreferences.getCourseSeed(context)
        val dark = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val scheme = SchemeTonalSpot(Hct.fromInt(seed), dark, 0.1)
        val roles = MaterialDynamicColors()
        return Colors(roles.surfaceContainerLow().getArgb(scheme), roles.onSurface().getArgb(scheme),
            roles.onSurfaceVariant().getArgb(scheme), roles.primary().getArgb(scheme),
            roles.secondaryContainer().getArgb(scheme), roles.onSecondaryContainer().getArgb(scheme),
            roles.error().getArgb(scheme), roles.errorContainer().getArgb(scheme),
            roles.onErrorContainer().getArgb(scheme), roles.surface().getArgb(scheme))
    }

    internal fun render(context: Context, layout: Int, events: List<ScheduleEvent>, colors: Colors,
        now: Long, nightColors: Colors? = null, roomy: Boolean = false): RemoteViews =
        RemoteViews(context.packageName, layout).apply {
        fun tint(id: Int, method: String, light: Int, night: Int?) {
            if (Build.VERSION.SDK_INT >= 31 && night != null) setColorInt(id, method, light, night)
            else setInt(id, method, light)
        }
        tint(R.id.widget_surface, "setColorFilter", colors.surface, nightColors?.surface)
        tint(R.id.widget_empty, "setTextColor", colors.secondary, nightColors?.secondary)
        val titles = intArrayOf(R.id.widget_title, R.id.widget_title_2)
        val places = intArrayOf(R.id.widget_location, R.id.widget_location_2)
        val countdowns = intArrayOf(R.id.widget_countdown, R.id.widget_countdown_2)
        val times = intArrayOf(R.id.widget_time, R.id.widget_time_2)
        val cards = intArrayOf(R.id.widget_card, R.id.widget_card_2)
        val badges = intArrayOf(R.id.widget_badge, R.id.widget_badge_2)
        val rows = intArrayOf(R.id.widget_row_1, R.id.widget_row_2)
        val compact = layout == R.layout.widget_schedule_compact
        if (layout == R.layout.widget_schedule_large && roomy) {
            val inset = (6 * context.resources.displayMetrics.density).toInt()
            setViewPadding(R.id.widget_content, inset, inset, inset, inset)
        }
        val selected = UpcomingSchedule.display(events, now).take(if (layout == R.layout.timetable_widget) 1 else 2)
        setViewVisibility(R.id.widget_empty, if (selected.isEmpty()) View.VISIBLE else View.GONE)
        setViewVisibility(R.id.widget_content, if (selected.isEmpty()) View.GONE else View.VISIBLE)
        setTextViewText(R.id.widget_empty, "暂无后续安排")
        selected.forEachIndexed { index, event ->
            val urgent = UpcomingSchedule.urgent(event, now)
            setViewVisibility(rows[index], View.VISIBLE)
            setTextViewText(titles[index], (if (event.kind == "exam") "考试 · " else "") + event.title)
            setTextViewText(places[index], listOf(event.location.ifBlank { "地点待定" }, event.teacher).filter { it.isNotBlank() }.joinToString(" · "))
            setTextViewText(countdowns[index], UpcomingSchedule.label(event, now))
            setTextViewText(times[index], timeText(event))
            setViewVisibility(times[index], View.VISIBLE)
            if (compact) setInt(titles[index], "setMaxLines", if (roomy) 2 else 1)
            if (!compact && roomy) {
                setTextViewTextSize(titles[index], android.util.TypedValue.COMPLEX_UNIT_SP, 16f)
                setTextViewTextSize(places[index], android.util.TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextViewTextSize(times[index], android.util.TypedValue.COMPLEX_UNIT_SP, 11f)
            }
            tint(cards[index], "setColorFilter", colors.card, nightColors?.card)
            tint(badges[index], "setColorFilter", if (urgent) colors.errorContainer else colors.container,
                nightColors?.let { if (urgent) it.errorContainer else it.container })
            tint(titles[index], "setTextColor", colors.ink, nightColors?.ink)
            tint(places[index], "setTextColor", colors.ink, nightColors?.ink)
            tint(countdowns[index], "setTextColor", if (urgent) colors.onErrorContainer else colors.onContainer,
                nightColors?.let { if (urgent) it.onErrorContainer else it.onContainer })
            tint(times[index], "setTextColor", colors.secondary, nightColors?.secondary)
            setOnClickPendingIntent(rows[index], open(context, event))
        }
        if (selected.size < 2) setViewVisibility(R.id.widget_row_2, View.GONE)
        setOnClickPendingIntent(R.id.widget_root, open(context, selected.firstOrNull()))
    }

    internal fun open(context: Context, event: ScheduleEvent?): PendingIntent {
        val destination = when {
            event == null -> -1
            event.kind == "exam" -> Constants.ACTIVITY_EXAM
            else -> Constants.SYLLABUS_WIDGET
        }
        val intent = Intent(context, SplashActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .setData(android.net.Uri.Builder().scheme("ifafu").authority("widget")
                .appendPath(event?.uid ?: "home").build())
            .putExtra(EXTRA_EVENT, event?.uid)
            .putExtra("from", destination)
        return PendingIntent.getActivity(context, 4400 + destination, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    internal fun timeText(event: ScheduleEvent): String {
        val format = SimpleDateFormat("HH:mm", Locale.CHINA)
        return format.format(Date(event.start)) + if (event.end > event.start) "–" + format.format(Date(event.end)) else ""
    }
}
