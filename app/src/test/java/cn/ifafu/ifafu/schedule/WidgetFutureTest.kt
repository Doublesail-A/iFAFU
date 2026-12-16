package cn.ifafu.ifafu.schedule

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class WidgetFutureTest {
    private val date = LocalDate.of(2026, 12, 31)
    private fun at(day: Long, hour: Int, minute: Int = 0) =
        date.plusDays(day).atTime(hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun item(day: Long, hour: Int, minute: Int = 0, kind: String = "course") =
        ScheduleEvent("$day-$hour-$minute-$kind", "", "", "", "", at(day,hour,minute), at(day,hour+1,minute), 0, kind)
    @Test fun rollsOnlyAfterLastClassEnds() {
        val one = item(0, 12)
        val two = item(1, 8)
        val three = item(1, 9, 55, "exam")
        val events = listOf(three, item(2, 10), one, two, two)
        assertEquals(listOf(one), TodaySchedule.display(events, at(0,12,59)))
        assertEquals(listOf(two, three), TodaySchedule.display(events, one.end))
        assertEquals("明天8:00上课", TodaySchedule.label(two, one.end))
        assertEquals("明天9:55考试", TodaySchedule.label(three, one.end))
        assertEquals("后天9:55考试", TodaySchedule.label(three, at(-1, 23,59)))
        assertEquals("2月22日上课", TodaySchedule.label(item(53,10), one.end))
        assertEquals(at(1,0), TodaySchedule.nextRefresh(events, one.end))
        assertEquals("8小时后上课", TodaySchedule.label(two, at(1,0)))
        assertTrue(TodaySchedule.display(events, at(3, 1)).isEmpty())
    }
}
