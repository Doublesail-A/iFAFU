package cn.ifafu.ifafu.ui.widget

import android.content.ComponentName
import android.content.Context
import android.content.res.Configuration
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.pow
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.ifafu.ifafu.R
import cn.ifafu.ifafu.constant.Constants
import cn.ifafu.ifafu.entity.GlobalSetting
import cn.ifafu.ifafu.schedule.ScheduleEvent
import cn.ifafu.ifafu.util.ThemePreferences
import com.blankj.utilcode.util.SPUtils
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WidgetIntegrationTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    // Independent WCAG measurement; do not add production keep rules for a test-only API.
    private fun contrast(first: Int, second: Int): Double {
        fun luminance(color: Int): Double {
            fun channel(shift: Int): Double {
                val value = ((color ushr shift) and 255) / 255.0
                return if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
            }
            return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
        }
        val a = luminance(first); val b = luminance(second)
        return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
    }
    private fun fixture(kind: String = "course", start: Long = System.currentTimeMillis() + 3600000) =
        ScheduleEvent("widget-test-" + kind, "", "高等数学D（课程信息验证）", "创104", "", start, start + 5700000,
            0xff92d8ce.toInt(), kind)

    @Test fun threeSizesApplyWithReadableLightAndDarkColorsAndNoClippedLocation() {
        val original = ThemePreferences.getTheme(context)
        try {
            ThemePreferences.setTheme(context, GlobalSetting.THEME_COURSE)
            for (night in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
                val configuration = Configuration(context.resources.configuration).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night; fontScale = 1f
                }
                val themed = context.createConfigurationContext(configuration)
                val now = java.util.Calendar.getInstance().apply { clear(); set(2026, 9, 9, 0, 0) }.timeInMillis
                val course = fixture(start = now + 12 * 60000).copy(teacher = "林老师", week = 6)
                val exam = fixture("exam", now + 1400 * 60000).copy(title = "普通化学", location = "考场201")
                val events = listOf(course, exam)
                val colors = ScheduleWidget.palette(themed, events, now)
                fun paletteFor(mode: Int) = ScheduleWidget.palette(context.createConfigurationContext(
                    Configuration(configuration).apply { uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mode }
                ), events, now)
                val day = paletteFor(Configuration.UI_MODE_NIGHT_NO)
                val dark = paletteFor(Configuration.UI_MODE_NIGHT_YES)
                assertTrue(contrast(colors.ink, colors.surface) >= 4.5)
                assertTrue(contrast(colors.secondary, colors.surface) >= 4.5)
                for ((layout, size) in listOf(R.layout.timetable_widget to (280 to 60),
                    R.layout.widget_schedule_compact to (110 to 140), R.layout.widget_schedule_compact to (150 to 190),
                    R.layout.widget_schedule_large to (280 to 120), R.layout.widget_schedule_large to (280 to 150), R.layout.widget_schedule_large to (280 to 190))) {
                    instrumentation.runOnMainSync {
                        val view = ScheduleWidget.render(themed, layout, events, day, now, dark, roomy = size.second >= if (layout == R.layout.widget_schedule_large) 150 else 180)
                            .apply(themed, FrameLayout(themed))
                        val density = themed.resources.displayMetrics.density
                        val width = (size.first * density).toInt(); val height = (size.second * density).toInt()
                        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                        view.layout(0, 0, width, height)
                        // Complete TextView pre-draw scrolling, as a launcher does before presenting its frame.
                        view.viewTreeObserver.dispatchOnPreDraw()
                        assertEquals(course.title, view.findViewById<TextView>(R.id.widget_title).text.toString())
                        val ids = (if (layout == R.layout.timetable_widget) listOf(R.id.widget_location, R.id.widget_countdown)
                            else listOf(R.id.widget_location, R.id.widget_countdown, R.id.widget_location_2, R.id.widget_countdown_2)) +
                            if (layout == R.layout.timetable_widget) listOf(R.id.widget_time) else listOf(R.id.widget_time, R.id.widget_time_2)
                        for (id in ids) {
                            val text = view.findViewById<TextView>(id)
                            assertTrue("Required text must have a complete visible line: " + id + " layout=" + layout + " size=" + size + " actual=" + text.height + " metrics=" + text.paint.fontMetrics + " siblingHeights=" + listOf(R.id.widget_title, R.id.widget_location, R.id.widget_time).map { id -> view.findViewById<TextView>(id).let { it.height.toString() + "/" + it.lineHeight + "/" + it.lineSpacingExtra + "/" + it.textSize } },
                                text.height >= (text.paint.fontMetrics.descent - text.paint.fontMetrics.ascent).toInt())
                            val rect = android.graphics.Rect(); text.getDrawingRect(rect)
                            (view as android.view.ViewGroup).offsetDescendantRectToMyCoords(text, rect)
                            assertTrue("Text exceeds widget bounds: " + rect + " height=" + height, rect.bottom <= height)
                            assertEquals("Required text cannot be ellipsized: " + text.text, 0, text.layout.getEllipsisCount(0))
                            for (line in 0 until text.layout.lineCount) assertTrue("Text line must fit: " + text.text,
                                text.layout.getLineWidth(line) <= text.width - text.compoundPaddingLeft - text.compoundPaddingRight + 1)
                        }
                        assertEquals(UpcomingSchedule.countdownText(12, "course"), view.findViewById<TextView>(R.id.widget_countdown).text.toString())
                        assertEquals(colors.ink, view.findViewById<TextView>(R.id.widget_title).currentTextColor)
                        if (layout != R.layout.timetable_widget) {
                            assertEquals("考试 · 普通化学", view.findViewById<TextView>(R.id.widget_title_2).text.toString())
                            assertEquals(UpcomingSchedule.countdownText(1400, "exam"), view.findViewById<TextView>(R.id.widget_countdown_2).text.toString())
                        } else assertEquals(View.GONE, view.findViewById<View>(R.id.widget_row_2).visibility)
                        assertTrue(view.findViewById<TextView>(R.id.widget_location).text.toString().contains("林老师"))
                        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.widget_time).visibility)
                        val countdown = view.findViewById<TextView>(R.id.widget_countdown)
                        assertEquals(android.view.Gravity.CENTER, countdown.gravity)
                        assertEquals("Countdown line count must match its presentation", 1, countdown.layout.lineCount)
                        assertTrue("All countdown lines must be visible: " + countdown.layout.height + "/" + countdown.height, countdown.layout.height <= countdown.height)
                        assertEquals(colors.onErrorContainer, countdown.currentTextColor)
                        assertTrue(contrast(colors.onErrorContainer, colors.errorContainer) >= 4.5)
                        assertTrue(contrast(colors.onContainer, colors.container) >= 4.5)
                        if (layout != R.layout.widget_schedule_compact) {
                            val badgeRect = android.graphics.Rect(); countdown.getDrawingRect(badgeRect)
                            (view as android.view.ViewGroup).offsetDescendantRectToMyCoords(countdown, badgeRect)
                            val row = view.findViewById<View>(R.id.widget_row_1)
                            val rowRect = android.graphics.Rect(); row.getDrawingRect(rowRect)
                            view.offsetDescendantRectToMyCoords(row, rowRect)
                            assertTrue("Badge must be vertically centered in the course card", kotlin.math.abs(rowRect.exactCenterY() - badgeRect.exactCenterY()) <= 1f)
                        }
                        val bitmap = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
                        view.draw(android.graphics.Canvas(bitmap))
                        java.io.File(context.getExternalFilesDir(null), "today-widget-" + layout + "-" + size.second + "-" + night + ".png")
                            .outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                        for (glyphId in if (layout == R.layout.timetable_widget) listOf(R.id.widget_countdown)
                            else listOf(R.id.widget_countdown, R.id.widget_countdown_2)) {
                            val label = view.findViewById<TextView>(glyphId)
                            assertEquals("Every badge must remain one line", 1, label.layout.lineCount)
                            val rect = android.graphics.Rect(); label.getDrawingRect(rect)
                            (view as android.view.ViewGroup).offsetDescendantRectToMyCoords(label, rect)
                            var pixels = 0
                            for (y in rect.top.coerceAtLeast(0) until rect.bottom.coerceAtMost(height))
                                for (x in rect.left.coerceAtLeast(0) until rect.right.coerceAtMost(width))
                                    if (bitmap.getPixel(x, y) == label.currentTextColor) pixels++
                            assertTrue("Badge must draw visible glyphs: " + label.text, pixels > 5)
                        }
                        bitmap.recycle()
                    }
                }
                instrumentation.runOnMainSync {
                    val tomorrow = course.copy(start = now + 86400000 + 8 * 3600000, end = now + 86400000 + 9 * 3600000)
                    // L8 shrinks the instrumentation APK separately. Exercise its own
                    // date/time accessors so it can't shadow the complete app runtime.
                    val wallTime = java.time.Instant.ofEpochMilli(tomorrow.start).atZone(java.time.ZoneId.systemDefault())
                    assertEquals(8, wallTime.hour)
                    assertEquals(0, wallTime.minute)
                    assertEquals(10, wallTime.monthValue)
                    assertEquals(10, wallTime.dayOfMonth)
                    val later = tomorrow.copy(start = tomorrow.start + 2 * 86400000L, end = tomorrow.end + 2 * 86400000L)
                    val laterView = ScheduleWidget.render(themed, R.layout.widget_schedule_compact, listOf(later), colors, now)
                        .apply(themed, FrameLayout(themed))
                    assertEquals("10月12日上课", laterView.findViewById<TextView>(R.id.widget_countdown).text.toString())
                    val view = ScheduleWidget.render(themed, R.layout.widget_schedule_compact, listOf(tomorrow), colors, now)
                        .apply(themed, FrameLayout(themed))
                    assertEquals("明天8:00上课", view.findViewById<android.widget.TextView>(R.id.widget_countdown).text.toString())
                    val empty = ScheduleWidget.render(themed, R.layout.widget_schedule_compact, emptyList(), colors, now)
                        .apply(themed, FrameLayout(themed))
                    assertEquals(View.VISIBLE, empty.findViewById<View>(R.id.widget_empty).visibility)
                    assertEquals(View.GONE, empty.findViewById<View>(R.id.widget_content).visibility)
                }
            }
        } finally { ThemePreferences.setTheme(context, original) }
    }

    @Test fun singleWidgetShowsLongAndStartedLabelsOnOneLine() {
        val midnight = java.util.Calendar.getInstance().apply { clear(); set(2026, 9, 9, 0, 0) }.timeInMillis
        val noon = midnight + 12 * 3600000
        val scenarios = listOf(Triple(midnight, fixture(start = midnight + 1400 * 60000), "23小时20分后上课"),
            Triple(noon, fixture(start = noon - 599000), "1小时26分后下课"))
        for ((now, course, expected) in scenarios) instrumentation.runOnMainSync {
            val colors = ScheduleWidget.palette(context, listOf(course), now)
            val view = ScheduleWidget.render(context, R.layout.timetable_widget, listOf(course), colors, now)
                .apply(context, FrameLayout(context))
            val density = context.resources.displayMetrics.density
            val width = (280 * density).toInt(); val height = (60 * density).toInt()
            view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, width, height); view.viewTreeObserver.dispatchOnPreDraw()
            val label = view.findViewById<TextView>(R.id.widget_countdown)
            assertEquals(expected, label.text.toString())
            assertEquals(1, label.layout.lineCount); assertEquals(0, label.layout.getEllipsisCount(0))
            assertEquals(colors.onContainer, label.currentTextColor)
            val bitmap = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bitmap))
            val rect = android.graphics.Rect(); label.getDrawingRect(rect)
            (view as android.view.ViewGroup).offsetDescendantRectToMyCoords(label, rect)
            var pixels = 0
            for (y in rect.top until rect.bottom) for (x in rect.left until rect.right)
                if (bitmap.getPixel(x, y) == label.currentTextColor) pixels++
            assertTrue(pixels > 5); bitmap.recycle()
        }
    }

    @Test fun realClockUpdatesCachedWidgetThroughStartAndElapsedMinute() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("isolatedWidgetTest") == "true")
        assertTrue("Test device must be awake", ScheduleWidget.interactive(context))
        val inexact = InstrumentationRegistry.getArguments().getString("widgetInexactTest") == "true"
        assertEquals(!inexact, (context.getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager).canScheduleExactAlarms())
        val account = "widget-test-account"
        SPUtils.getInstance(Constants.SP_USER_INFO).put("account", account, true)
        val updates = java.util.concurrent.atomic.AtomicInteger()
        val host = object : AppWidgetHost(context, 9274) {
            override fun onCreateView(context: Context, id: Int, info: android.appwidget.AppWidgetProviderInfo) =
                object : android.appwidget.AppWidgetHostView(context) {
                    override fun updateAppWidget(remoteViews: android.widget.RemoteViews?) {
                        updates.incrementAndGet(); super.updateAppWidget(remoteViews)
                    }
                }
        }
        val manager = AppWidgetManager.getInstance(context)
        val id = host.allocateAppWidgetId()
        var view: android.appwidget.AppWidgetHostView? = null
        try {
            assertTrue(manager.bindAppWidgetIdIfAllowed(id, ComponentName(context, SyllabusWidget::class.java)))
            instrumentation.runOnMainSync {
                host.startListening()
                view = host.createView(context, id, manager.getAppWidgetInfo(id))
            }
            var now = System.currentTimeMillis()
            if (inexact && 60000 - now % 60000 < 5000) { Thread.sleep(5000); now = System.currentTimeMillis() }
            val start = if (inexact) (now / 60000 + 1) * 60000 + 10 * 60000 else now + 5000
            val course = fixture(start = start).copy(teacher = "林老师")
            ScheduleWidgetStore.save(context, listOf(course), account)
            fun label(): String {
                var value = ""
                instrumentation.runOnMainSync { value = view!!.findViewById<TextView>(R.id.widget_countdown)?.text?.toString().orEmpty() }
                return value
            }
            fun waitFor(expected: String, timeout: Long) {
                val deadline = android.os.SystemClock.elapsedRealtime() + timeout
                while (label() != expected && android.os.SystemClock.elapsedRealtime() < deadline) Thread.sleep(100)
                assertEquals(expected, label())
            }
            waitFor(if (inexact) "11分钟后上课" else "1分钟后上课", 4000)
            Thread.sleep(300)
            val count = updates.get()
            ScheduleWidget.updateAll(context); ScheduleWidget.updateAll(context)
            Thread.sleep(300)
            assertEquals("Coincident refreshes must not send duplicate frames", count, updates.get())
            assertSame("Unchanged schedules must reuse parsed data", ScheduleWidgetStore.load(context), ScheduleWidgetStore.load(context))
            if (inexact) { waitFor("10分钟后上课", 65000); return }
            waitFor("1小时35分后下课", 10000)
            // A repository refresh during an ongoing class must retain it until the end.
            ScheduleWidgetStore.save(context, listOf(course), account)
            assertEquals(course.uid, ScheduleWidgetStore.load(context).single().uid)
            waitFor("1小时34分后下课", 65000)
        } finally {
            instrumentation.runOnMainSync { host.stopListening() }
            host.deleteAppWidgetId(id)
            SPUtils.getInstance(Constants.SP_USER_INFO).put("account", "", true)
            ScheduleWidgetStore.clearIfAccountChanged(context, "")
        }
    }

    @Test fun ongoingClassBeyondTenMinutesHandsOffExactlyAtItsEnd() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("isolatedWidgetTest") == "true")
        val account = "widget-end-fixture"
        SPUtils.getInstance(Constants.SP_USER_INFO).put("account", account, true)
        val host = AppWidgetHost(context, 9276)
        val manager = AppWidgetManager.getInstance(context)
        val id = host.allocateAppWidgetId()
        var view: android.appwidget.AppWidgetHostView? = null
        try {
            assertTrue(manager.bindAppWidgetIdIfAllowed(id, ComponentName(context, SyllabusWidget::class.java)))
            instrumentation.runOnMainSync { host.startListening(); view = host.createView(context, id, manager.getAppWidgetInfo(id)) }
            val now = System.currentTimeMillis()
            val current = fixture(start = now - 20 * 60000).copy(uid = "ongoing-end-test", end = now + 5000)
            val next = fixture(start = now + 90000).copy(uid = "next-end-test", title = "下一项安排")
            ScheduleWidgetStore.save(context, listOf(current, next), account)
            assertEquals(2, ScheduleWidgetStore.load(context).size)
            fun title(): String {
                var text = ""
                instrumentation.runOnMainSync { text = view!!.findViewById<TextView>(R.id.widget_title).text.toString() }
                return text
            }
            val initialDeadline = android.os.SystemClock.elapsedRealtime() + 2000
            while (title() != current.title && android.os.SystemClock.elapsedRealtime() < initialDeadline) Thread.sleep(50)
            assertEquals(current.title, title())
            val deadline = android.os.SystemClock.elapsedRealtime() + 9000
            while (title() != next.title && android.os.SystemClock.elapsedRealtime() < deadline) Thread.sleep(100)
            assertEquals(next.title, title())
        } finally {
            instrumentation.runOnMainSync { host.stopListening() }; host.deleteAppWidgetId(id)
            SPUtils.getInstance(Constants.SP_USER_INFO).put("account", "", true)
            ScheduleWidgetStore.clearIfAccountChanged(context, "")
        }
    }

    @Test fun prepareColdWidget() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("widgetColdStart") == "true")
        val account = "widget-test-account"
        SPUtils.getInstance(Constants.SP_USER_INFO).put("account", account, true)
        val host = AppWidgetHost(context, 9272)
        val id = host.allocateAppWidgetId()
        context.getSharedPreferences("widget_test", Context.MODE_PRIVATE).edit().putInt("host_id", id).commit()
        assertTrue(AppWidgetManager.getInstance(context).bindAppWidgetIdIfAllowed(id, ComponentName(context, SyllabusWidget::class.java)))
        val now = System.currentTimeMillis()
        ScheduleWidgetStore.save(context, listOf(fixture(start = now + 30000), fixture("exam", now + 1800000)), account)
    }

    @Test fun verifyColdWidgetShowsOngoingCourseAfterWake() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("widgetColdVerify") == "true")
        assertTrue(ScheduleWidget.interactive(context))
        val id = context.getSharedPreferences("widget_test", Context.MODE_PRIVATE).getInt("host_id", -1)
        assertTrue(id >= 0)
        val host = AppWidgetHost(context, 9272)
        val manager = AppWidgetManager.getInstance(context)
        try {
            instrumentation.runOnMainSync {
                host.startListening()
                val view = host.createView(context, id, manager.getAppWidgetInfo(id))
                assertTrue("Waking must show the already-started course without opening the app",
                    view.findViewById<TextView>(R.id.widget_countdown).text.toString().endsWith("后下课"))
            }
        } finally { instrumentation.runOnMainSync { host.stopListening() } }
    }

    @Test fun cleanColdWidget() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("widgetColdCleanup") == "true")
        val id = context.getSharedPreferences("widget_test", Context.MODE_PRIVATE).getInt("host_id", -1)
        if (id >= 0) AppWidgetHost(context, 9272).deleteAppWidgetId(id)
        context.getSharedPreferences("widget_test", Context.MODE_PRIVATE).edit().clear().commit()
        SPUtils.getInstance(Constants.SP_USER_INFO).put("account", "", true)
        ScheduleWidgetStore.clearIfAccountChanged(context, "")
    }

    @Test fun installedProvidersBindAndCacheIsIndependentOfRemindersAndAccounts() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("isolatedWidgetTest") == "true")
        val account = "widget-test-account"
        SPUtils.getInstance(Constants.SP_USER_INFO).put("account", account, true)
        val host = AppWidgetHost(context, 9271)
        val manager = AppWidgetManager.getInstance(context)
        val ids = mutableListOf<Int>()
        try {
            for (provider in listOf(SyllabusWidget::class.java, CompactScheduleWidget::class.java, LargeScheduleWidget::class.java)) {
                val id = host.allocateAppWidgetId(); ids.add(id)
                assertTrue("Test launcher needs appwidget grantbind", manager.bindAppWidgetIdIfAllowed(id, ComponentName(context, provider)))
            }
            val events = listOf(fixture().copy(teacher = "林老师", week = 6), fixture("exam", System.currentTimeMillis() + 1800000))
            ScheduleWidgetStore.save(context, events, account)
            assertEquals("exam", UpcomingSchedule.today(ScheduleWidgetStore.load(context), System.currentTimeMillis()).first().kind)
            assertEquals("林老师", ScheduleWidgetStore.load(context).first { it.kind == "course" }.teacher)
            // Native RemoteViews are pushed to every registered provider, without enabling notifications.
            ScheduleWidget.updateAll(context)
            for (id in ids) {
                val info = manager.getAppWidgetInfo(id)
                assertNotNull(info)
                assertEquals("System periodic wakeups must be disabled", 0, info.updatePeriodMillis)
                instrumentation.runOnMainSync {
                    val view = host.createView(context, id, info)
                    assertNotNull(view.findViewById<TextView>(R.id.widget_title))
                    assertTrue(view.findViewById<TextView>(R.id.widget_title).text.toString().startsWith("考试 · "))
                }
            }
            SPUtils.getInstance(Constants.SP_USER_INFO).put("account", "another-account", true)
            assertTrue(ScheduleWidgetStore.load(context).isEmpty())
            ScheduleWidgetStore.clearIfAccountChanged(context, "another-account")
            assertTrue(ScheduleWidgetStore.load(context).isEmpty())
        } finally {
            ids.forEach { host.deleteAppWidgetId(it) }
            SPUtils.getInstance(Constants.SP_USER_INFO).put("account", "", true)
            ScheduleWidgetStore.clearIfAccountChanged(context, "")
        }
    }
}
