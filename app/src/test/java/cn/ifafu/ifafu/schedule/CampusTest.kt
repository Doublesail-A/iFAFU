package cn.ifafu.ifafu.schedule

import cn.ifafu.ifafu.entity.NewCourse
import cn.ifafu.ifafu.entity.SyllabusSetting
import cn.ifafu.ifafu.ui.widget.UpcomingSchedule
import cn.ifafu.ifafu.util.CourseSchedule
import org.junit.Assert.*
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

class CampusTest {
    private val town = SyllabusSetting().apply { applyCampus(Campus.UNIVERSITY_TOWN) }
    private fun at(hour: Int, minute: Int) = Calendar.getInstance().apply {
        clear()
        set(2026, Calendar.SEPTEMBER, 7, hour, minute)
    }.time

    @Test fun allTwelvePeriodsMatchTheRevisedUniversityTownNotice() {
        val expected = listOf("08:20–09:05", "09:10–09:55", "10:15–11:00", "11:05–11:50",
            "11:55–12:40", "14:10–14:55", "15:00–15:45", "16:00–16:45", "16:50–17:35",
            "18:30–19:15", "19:20–20:05", "20:10–20:55")
        assertEquals(expected, (1..12).map { town.hours(it, 1, "数学", "")?.text() })
        assertEquals(expected.map { it.substringBefore("–").removePrefix("0") }, town.getBeginTimeText().drop(1))
        assertNull(town.hours(0, 1, "", ""))
        assertNull(town.hours(11, 3, "", ""))
        assertNull(town.hours(4, 0, "", ""))
        assertEquals("18:30–20:55", town.hours(10, 3, "实验", "")!!.text())
        assertEquals("08:00–09:35", SyllabusSetting().hours(1, 2, "", "")!!.text())
    }

    @Test fun threePeriodLabExceptionsApplyOnlyAtSpecifiedHoursOnThisCampus() {
        assertEquals("10:15–12:30", town.hours(3, 3, "[调课]植物学实验A", "")!!.text())
        assertEquals("14:10–16:25", town.hours(6, 3, "物理", "化学实验室")!!.text())
        assertEquals("10:15–12:40", town.hours(3, 3, "普通化学", "旗教205")!!.text())
        assertEquals("14:10–16:45", town.hours(6, 3, "普通化学", "旗教205")!!.text())
        assertEquals("10:15–11:50", town.hours(3, 2, "化学实验", "")!!.text())
        assertEquals("09:55–12:20", SyllabusSetting().hours(3, 3, "化学实验", "")!!.text())
    }

    @Test fun aliasesUnknownRoomsMixedTermsAndManualChoice() {
        for (location in listOf("旗 教 201", "大学城校区教学楼", "旗山校区", "旗综1002-2", "旗实203")) {
            assertEquals(Campus.UNIVERSITY_TOWN, Campus.fromLocation(location))
        }
        for (location in listOf("仓山校区", "创104", "诚B502", "明北附201", "金山校区")) {
            assertEquals(Campus.CANGSHAN, Campus.fromLocation(location))
        }
        assertNull(Campus.detect(listOf("", "线上", "地点待定")))
        assertNull(Campus.detect(listOf("创104", "旗教201", "未定")))
        assertEquals(Campus.UNIVERSITY_TOWN, Campus.detect(listOf("线上", "待定", "旗教201")))
        assertEquals(Campus.CANGSHAN, Campus.detect(listOf("诚B502", "创101", "旗教201")))
        val setting = SyllabusSetting().apply { campusOverride = Campus.UNIVERSITY_TOWN.name }
        setting.applyCampus(Campus.CANGSHAN)
        assertEquals(1015, setting.beginTime[3])
        setting.campusOverride = null
        setting.applyCampus(Campus.CANGSHAN)
        assertEquals(955, setting.beginTime[3])
        setting.applyCampus(null)
        assertEquals(800, setting.beginTime[1])
        setting.applyCampus(Campus.UNIVERSITY_TOWN)
        assertEquals(820, setting.beginTime[1])
    }

    @Test fun homeWidgetAlarmSeedAndCalendarShareTheSameActualInterval() {
        val courses = listOf(NewCourse(name = "化学实验", classroom = "旗教102", beginNode = 3, nodeLength = 3,
            weekday = Calendar.MONDAY, weeks = sortedSetOf(1)))
        val opening = at(0, 0)
        val events = ScheduleEvents.courses(courses, opening, town) { 1 }
        val event = events.single()
        assertEquals(at(10, 15).time, event.start)
        assertEquals(at(12, 30).time, event.end)
        assertEquals(at(10, 0).time, event.reminderAt)
        assertEquals(courses.first(), CourseSchedule.nextCourse(courses, opening, town, at(10, 12).time))
        assertTrue(UpcomingSchedule.urgent(event, at(10, 1).time))
        assertEquals(event, TodaySchedule.today(events, at(12, 29).time).single())
        assertTrue(UpcomingSchedule.today(events, at(12, 30).time).isEmpty())
        val stamp = SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val calendar = CalendarExport.ics(events)
        assertTrue(calendar.contains("DTSTART:" + stamp.format(at(10, 15))))
        assertTrue(calendar.contains("DTEND:" + stamp.format(at(12, 30))))
    }
}
