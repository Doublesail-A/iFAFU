package cn.ifafu.ifafu.schedule

import androidx.room.withTransaction
import cn.ifafu.ifafu.db.JiaowuDatabase
import cn.ifafu.ifafu.entity.AgendaItem
import cn.ifafu.ifafu.entity.NewCourse
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ManualBackup(val account: String, val agenda: List<AgendaItem>, val courses: List<NewCourse>) {
    val size get() = agenda.size + courses.size
    val summary get() = "日程 " + agenda.size + " 项 · 手动课程 " + courses.size + " 门"
}

/** Explicit wire keys stay stable across obfuscated releases. Account and school credentials never leave Room. */
object BackupJson {
    private const val LIMIT = 8 * 1024 * 1024
    fun read(input: InputStream): String = input.use {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = it.read(buffer)
            if (n < 0) break
            require(out.size() + n <= LIMIT) { "文件超过 8 MB" }
            out.write(buffer, 0, n)
        }
        out.toByteArray().toString(Charsets.UTF_8)
    }

    fun encode(data: ManualBackup): String {
        require(data.account.isNotBlank() && data.courses.all { it.local && it.account == data.account } &&
            data.agenda.all { it.account == data.account })
        val json = JsonObject().apply {
            addProperty("format", "ifafu.personal")
            addProperty("version", 1)
            addProperty("created", Instant.now().toString())
            add("agenda", com.google.gson.JsonArray().apply {
                data.agenda.forEach { a -> add(JsonObject().apply {
                    addProperty("id", a.id)
                    addProperty("title", a.title)
                    addProperty("date", a.date)
                    addProperty("start", a.startMinute)
                    addProperty("end", a.endMinute)
                    addProperty("location", a.location)
                    addProperty("notes", a.notes)
                    addProperty("color", a.color)
                }) }
            })
            add("courses", com.google.gson.JsonArray().apply {
                data.courses.forEach { c -> add(JsonObject().apply {
                    addProperty("name", c.name)
                    addProperty("teacher", c.teacher)
                    addProperty("classroom", c.classroom)
                    addProperty("year", c.year)
                    addProperty("term", c.term)
                    addProperty("weekday", c.weekday)
                    addProperty("begin", c.beginNode)
                    addProperty("length", c.nodeLength)
                    add("weeks", com.google.gson.JsonArray().apply { c.weeks.forEach { add(it) } })
                }) }
            })
        }.toString()
        // Never create a snapshot which this version cannot read back.
        require(json.toByteArray().size <= LIMIT)
        decode(json, data.account)
        return json
    }

    private fun JsonObject.text(key: String, limit: Int = 2048) =
        getAsJsonPrimitive(key).also { require(it.isString) }.asString.also { require(it.length <= limit) }
    private fun JsonObject.number(key: String) =
        getAsJsonPrimitive(key).also { require(it.isNumber) }.asString.toInt()

    fun decode(text: String, account: String): ManualBackup {
        require(account.isNotBlank() && text.length <= LIMIT)
        try {
            val root = JsonParser().parse(text).asJsonObject
            require(root.text("format") == "ifafu.personal" && root.number("version") == 1)
            val entries = root.getAsJsonArray("agenda")
            val classes = root.getAsJsonArray("courses")
            require(entries.size() + classes.size() <= 10000)
            val agenda = entries.map { value -> with(value.asJsonObject) {
                val id = text("id", 36)
                require(UUID.fromString(id).toString() == id)
                val item = AgendaItem(id, account, text("title"), text("date", 10), number("start"),
                    number("end"), text("location"), text("notes", 65536), number("color"))
                AgendaEvents.validate(item)
                require(LocalDate.parse(item.date).year in 1900..2200 && (item.color ushr 24) == 255)
                item
            } }
            val courses = classes.map { value -> with(value.asJsonObject) {
                val weekList = getAsJsonArray("weeks")
                require(weekList.size() in 1..60)
                val weeks = weekList.map { require(it.asJsonPrimitive.isNumber); it.asString.toInt() }.toSortedSet()
                require(weeks.all { it in 1..60 })
                val c = NewCourse(name = text("name"), teacher = text("teacher"), classroom = text("classroom"),
                    year = text("year", 9), term = text("term", 2), weekday = number("weekday"),
                    beginNode = number("begin"), nodeLength = number("length"), weeks = weeks,
                    account = account, local = true)
                require(c.name.isNotBlank() && c.year.matches(Regex("[0-9]{4}-[0-9]{4}")) &&
                    c.term.matches(Regex("[1-9]")) && c.weekday in 1..7 && c.beginNode in 1..12 &&
                    c.nodeLength in 1..12 && c.endNode <= 12)
                c
            } }
            return ManualBackup(account, agenda, courses)
        } catch (e: Exception) {
            throw IllegalArgumentException("文件损坏、内容不完整或备份版本不兼容", e)
        }
    }
}

class ManualBackupRepository @Inject constructor(private val db: JiaowuDatabase) {
    fun account() = db.userDao.getUsingAccount().orEmpty().also { require(it.isNotBlank()) { "请先登录" } }
    suspend fun snapshot() = withContext(Dispatchers.IO) {
        db.withTransaction {
            val user = account()
            ManualBackup(user, db.agendaDao.all(user), db.newCourseDao.getAllCourses(user).filter { it.local })
        }
    }

    suspend fun merge(data: ManualBackup) = withContext(Dispatchers.IO) {
        db.withTransaction {
            val user = account()
            require(data.account == user) { "账号已切换，请重新导入" }
            val stored = db.agendaDao.all(user)
            val ids = stored.mapTo(mutableSetOf()) { it.id }
            val contents = stored.mapTo(mutableSetOf()) { it.copy(id = "") }
            var added = 0
            data.agenda.forEach { item ->
                require(item.account == user)
                if (ids.add(item.id) && contents.add(item.copy(id = ""))) {
                    // A different account may own this global ID.
                    if (db.agendaDao.insertIfAbsent(item) == -1L) {
                        check(db.agendaDao.insertIfAbsent(item.copy(id = UUID.randomUUID().toString())) != -1L)
                    }
                    added++
                }
            }
            fun key(c: NewCourse) = Triple(c.year, c.term, c)
            val keys = db.newCourseDao.getAllCourses(user).filter { it.local }.mapTo(mutableSetOf(), ::key)
            data.courses.forEach { c ->
                require(c.account == user && c.local)
                if (keys.add(key(c))) {
                    db.newCourseDao.insertNew(c.copy(id = java.util.Objects.hash(user, c.year, c.term, c)))
                    added++
                }
            }
            require(account() == user) { "账号已切换，请重新导入" }
            added
        }
    }
}
