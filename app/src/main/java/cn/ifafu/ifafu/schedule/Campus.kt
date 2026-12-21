package cn.ifafu.ifafu.schedule

import cn.ifafu.ifafu.entity.SyllabusSetting
import java.util.Locale

/** HHmm starts, indexed by the one-based period in the school's timetable. */
enum class Campus(val label: String, val starts: List<Int>) {
    CANGSHAN("仓山校区", listOf(0, 800, 850, 955, 1045, 1135, 1400, 1450, 1550, 1640, 1825, 1915, 2005)),
    UNIVERSITY_TOWN("大学城校区", listOf(0, 820, 910, 1015, 1105, 1155, 1410, 1500, 1600, 1650, 1830, 1920, 2010));

    companion object {
        private val spacing = Regex("[\\s　]+")
        private val townRooms = Regex("大学城|旗山|旗教|旗综|旗实|旗体|旗工|溪源宫路")
        private val mainRooms = Regex("仓山|金山校区|校本部|上下店路|创新楼|诚智楼|明德楼|明北|明南|北区田径场|[创诚田禧][A-Za-z]?\\d{2,4}")
        fun fromLocation(location: String): Campus? {
            val place = location.replace(spacing, "")
            return when {
                "大学城校区" in place || "旗山校区" in place -> UNIVERSITY_TOWN
                "仓山校区" in place || "金山校区" in place -> CANGSHAN
                townRooms.containsMatchIn(place) -> UNIVERSITY_TOWN
                mainRooms.containsMatchIn(place) -> CANGSHAN
                else -> null
            }
        }

        /** Give each downloaded class row a vote. Unknown rooms never outvote known ones. */
        fun detect(locations: List<String>): Campus? {
            val votes = locations.mapNotNull(::fromLocation)
            val town = votes.count { it == UNIVERSITY_TOWN }
            val main = votes.size - town
            return when {
                town > main -> UNIVERSITY_TOWN
                main > town -> CANGSHAN
                else -> null
            }
        }

        fun fromPreference(value: String?): Campus? = values().firstOrNull { it.name == value }
    }
}

data class ClassHours(val start: Int, val end: Int) {
    private fun clock(minute: Int) = "%02d:%02d".format(Locale.ROOT, minute / 60, minute % 60)
    fun text() = clock(start) + "–" + clock(end)
}

fun SyllabusSetting.startMinute(node: Int): Int? {
    if (node < 1) return null
    val value = beginTime.getOrNull(node) ?: return null
    return value / 100 * 60 + value % 100
}

/** The two shorter blocks are laboratory exceptions, not changes to periods 5 and 8. */
fun SyllabusSetting.hours(first: Int, length: Int, name: String, room: String): ClassHours? {
    if (length < 1) return null
    val start = startMinute(first) ?: return null
    val last = startMinute(first + length - 1) ?: return null
    val lab = length == 3 && beginTime == Campus.UNIVERSITY_TOWN.starts &&
        ("实验" in name || "实验室" in room || "实验中心" in room)
    val end = when {
        lab && first == 3 -> 12 * 60 + 30
        lab && first == 6 -> 16 * 60 + 25
        else -> last + nodeLength
    }
    return if (end > start) ClassHours(start, end) else null
}
