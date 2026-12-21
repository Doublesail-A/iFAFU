package cn.ifafu.ifafu.schedule

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.ifafu.ifafu.R
import cn.ifafu.ifafu.bean.dto.Term
import cn.ifafu.ifafu.constant.Constants
import cn.ifafu.ifafu.db.JiaowuDatabase
import cn.ifafu.ifafu.entity.AgendaItem
import cn.ifafu.ifafu.entity.NewCourse
import cn.ifafu.ifafu.entity.SyllabusSetting
import cn.ifafu.ifafu.entity.User
import cn.ifafu.ifafu.ui.setting.SettingActivity
import cn.ifafu.ifafu.ui.timetable_item.TimetableItemActivity
import cn.ifafu.ifafu.ui.timetable_setting.TimetableSettingActivity
import com.blankj.utilcode.util.SPUtils
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CampusIntegrationTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext
    private val account = "campus-fixture"
    private val year = "2026-2027"
    private fun course(room: String) = NewCourse(id = 24601, account = account, name = "植物学实验",
        classroom = room, year = year, term = "1", weekday = 2, beginNode = 3, nodeLength = 3, weeks = sortedSetOf(1, 2))

    @Test fun upgradeAndDetectionSurviveAnEmptyFirstReadAndRespectAccountAndTerm() = runBlocking {
        val name = "campus-test.db"
        ctx.deleteDatabase(name)
        val isolated = object : ContextWrapper(ctx) {
            override fun getApplicationContext(): Context = this
            override fun getDatabasePath(ignored: String) = ctx.getDatabasePath(name)
            override fun openOrCreateDatabase(ignored: String, mode: Int, factory: SQLiteDatabase.CursorFactory?) =
                ctx.openOrCreateDatabase(name, mode, factory)
            override fun openOrCreateDatabase(ignored: String, mode: Int, factory: SQLiteDatabase.CursorFactory?,
                                              handler: DatabaseErrorHandler?) = ctx.openOrCreateDatabase(name, mode, factory, handler)
        }
        val event = AgendaItem(account = account, title = "自习", date = "2026-12-01", startMinute = 600, endMinute = 660)
        var db = JiaowuDatabase.getInstance(isolated)
        db.agendaDao.save(event)
        db.syllabusSettingDao.saveSetting(SyllabusSetting(account).apply {
            textSize = 16
            beginTime = listOf(0, 820, 910, 1010, 1100, 1150, 1410, 1500, 1555, 1645, 1825, 1915, 2005)
        })
        db.newCourseDao.saveCourse(course("旗山校区").copy(local = true, id = 24602))
        db.close()
        SQLiteDatabase.openDatabase(ctx.getDatabasePath(name).path, null, 0).use {
            it.execSQL("ALTER TABLE SyllabusSetting DROP COLUMN campusOverride")
            it.version = 19
        }
        db = JiaowuDatabase.getInstance(isolated)
        try {
            val dao = db.syllabusSettingDao
            fun current() = dao.getTimetableSetting(account, year, "1")
            assertNull(current().detectedCampus)
            assertEquals(16, current().textSize)
            assertEquals(event, db.agendaDao.find(event.id, account))
            assertTrue(db.newCourseDao.getCourseById(24602)!!.local)
            db.newCourseDao.saveCourses(course("旗综1002"), course("诚B502").copy(id = 24603, term = "2"),
                course("创新楼").copy(id = 24604, account = "other"))
            val old = current()
            assertEquals(1015, old.beginTime[3])
            assertEquals(955, dao.getTimetableSetting(account, year, "2").beginTime[3])
            dao.changeCampus(account, Campus.CANGSHAN)
            old.textSize = 14
            dao.saveDisplay(old)
            assertEquals(955, current().beginTime[3])
            dao.changeCampus(account, Campus.UNIVERSITY_TOWN)
            assertEquals(1015, dao.getTimetableSetting(account, year, "2").beginTime[3])
            assertEquals(955, dao.getTimetableSetting("other", year, "1").beginTime[3])
            db.close()
            db = JiaowuDatabase.getInstance(isolated)
            assertEquals(1015, db.syllabusSettingDao.getTimetableSetting(account, year, "2").beginTime[3])
            db.syllabusSettingDao.changeCampus(account, null)
            assertEquals(1015, db.syllabusSettingDao.getTimetableSetting(account, year, "1").beginTime[3])
            assertEquals(955, db.syllabusSettingDao.getTimetableSetting(account, year, "2").beginTime[3])
            assertEquals(14, db.syllabusSettingDao.getTimetableSetting(account, year, "1").textSize)
        } finally {
            db.close()
            ctx.deleteDatabase(name)
        }
    }

    @Test fun settingsAndCourseDetailsDisplayTheSameDetectedCampus() = runBlocking {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("isolatedCampusTest") == "true")
        val prefs = SPUtils.getInstance(Constants.SP_USER_INFO)
        val previous = prefs.getString("account", "")
        val db = JiaowuDatabase.getInstance(ctx)
        val lesson = course("旗教201")
        db.userDao.saveUsing(User(account = account))
        try {
            db.newCourseDao.saveOptions(listOf(Term(year, "1")))
            db.newCourseDao.saveDefaultOptions(Term(year, "1"))
            db.newCourseDao.saveCourse(lesson)
            ctx.getSharedPreferences("startup_permissions_v1", 0).edit()
                .putBoolean("notifications", true).putBoolean("exact", true).commit()
            fun <T : android.app.Activity> waitForText(scenario: ActivityScenario<T>, id: Int, match: String) {
                var text = ""
                for (i in 0..50) {
                    ins.waitForIdleSync()
                    scenario.onActivity { activity -> text = activity.findViewById<TextView>(id).text.toString() }
                    if (match in text) return
                    Thread.sleep(100)
                }
                scenario.onActivity { activity ->
                    val name = activity.findViewById<TextView>(R.id.tv_course_name)?.text
                    val edit = activity.findViewById<TextView>(R.id.et_course_name)?.text
                    fail("Expected $match in $text. Course $name (edit field $edit)")
                }
            }
            val settings = Intent(ctx, SettingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ActivityScenario.launch<SettingActivity>(settings).use { scenario ->
                waitForText(scenario, R.id.campus_value, "大学城校区")
                scenario.onActivity { activity ->
                    val root = activity.window.decorView
                    val bitmap = android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888)
                    root.draw(android.graphics.Canvas(bitmap))
                    java.io.File(ctx.getExternalFilesDir(null), "campus-settings.png").outputStream().use {
                        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                    }
                    bitmap.recycle()
                }
            }
            fun detail(time: String) {
                val intent = TimetableItemActivity.intentForCheck(ctx, lesson).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ActivityScenario.launch<TimetableItemActivity>(intent).use { scenario ->
                    waitForText(scenario, R.id.tv_course_name, lesson.name)
                    waitForText(scenario, R.id.tv_course_time, time)
                }
            }
            detail("10:15–12:30")
            fun tap(label: String) {
                val automation = ins.uiAutomation
                for (i in 0..50) {
                    val nodes = automation.rootInActiveWindow?.findAccessibilityNodeInfosByText(label).orEmpty()
                    var node = nodes.firstOrNull { it.text?.toString() == label && it.isVisibleToUser }
                    while (node != null && !node.isClickable) node = node.parent
                    if (node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return
                    Thread.sleep(100)
                }
                fail("Unable to click " + label)
            }
            fun choose(label: String, expected: String) {
                ActivityScenario.launch<SettingActivity>(settings).use { scenario ->
                    waitForText(scenario, R.id.campus_value, "校区")
                    tap("上课校区")
                    tap(label)
                    waitForText(scenario, R.id.campus_value, expected)
                }
            }
            choose("仓山校区 · 08:00 上课", "手动 · 仓山校区")
            detail("09:55–12:20")
            val tableSettings = Intent(ctx, TimetableSettingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("year", year).putExtra("term", "1")
            ActivityScenario.launch<TimetableSettingActivity>(tableSettings).use { scenario ->
                waitForText(scenario, R.id.campus_value, "手动 · 仓山校区")
                tap("上课校区")
                tap("大学城校区 · 08:20 上课")
                waitForText(scenario, R.id.campus_value, "手动 · 大学城校区")
            }
            choose("自动识别 · 大学城校区", "自动识别 · 大学城校区")
            detail("10:15–12:30")
        } finally {
            db.userDao.deleteAllData(account)
            prefs.put("account", previous, true)
            db.close()
        }
    }
}
