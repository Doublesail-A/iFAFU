package cn.ifafu.ifafu.schedule

import cn.ifafu.ifafu.entity.AgendaItem
import cn.ifafu.ifafu.entity.NewCourse
import cn.ifafu.ifafu.service.mapper.commentlist.CommentListListMapper
import org.junit.Assert.*
import org.junit.Test

class BackupTest {
    private val owner = "user-never-export"
    private val item = AgendaItem(account = owner, title = "社团 & 答辩", date = "2027-01-02",
        startMinute = 1350, endMinute = 1440, location = "北楼", notes = "第一行\n第二行")
    private val course = NewCourse(123, "高数", "老师", "教学楼", sortedSetOf(1,3,7),
        2, 1, 2, "2026-2027", "1", owner, true)
    private val backup = ManualBackup(owner, listOf(item), listOf(course))

    @Test fun roundTripDoesNotExportIdentity() {
        val json = BackupJson.encode(backup)
        assertFalse(json.contains(owner))
        val result = BackupJson.decode(json, "second")
        assertEquals(item.copy(account = "second"), result.agenda.single())
        val c = result.courses.single()
        assertEquals(course.copy(account = "second"), c)
        assertEquals("2026-2027", c.year)
        assertTrue(c.local)
        assertEquals(0, c.id)
        assertTrue(runCatching { BackupJson.encode(backup.copy(courses = listOf(course.copy(local = false)))) }.isFailure)
    }

    @Test fun malformedFileIsRejectedInFull() {
        val json = BackupJson.encode(backup)
        listOf(json.dropLast(1), json.replace("2027-01-02","2027-02-30"),
            json.replace("1350", "1441"), json.replace("[1,3,7]", "[0,3,7]"),
            json.replace("\"version\":1", "\"version\":2")).forEach {
            assertTrue(runCatching { BackupJson.decode(it, owner) }.isFailure)
        }
        assertTrue(runCatching { BackupJson.read(ByteArray(8 * 1024 * 1024 + 1).inputStream()) }.isFailure)
    }

    @Test fun davAcceptsOnlyAppFilesAndHttpsDirectories() {
        val name = "ifafu-20261216-123000-deadbeef.json"
        val xml = """<D:multistatus xmlns:D="DAV:"><D:response><D:href>/x/$name</D:href></D:response>
            <D:response><D:href>/x/private.json</D:href></D:response></D:multistatus>"""
        assertEquals(listOf(name), BackupDav.parseList(xml))
        listOf("http://example.org/", "https://user:secret@example.org/", "https://example.org/?query").forEach {
            assertTrue(runCatching { BackupDav(it, "test", "example") }.isFailure)
        }
        assertTrue(runCatching { BackupDav("https://example.org/", "test", "pw").download("../x") }.isFailure)
    }

    @Test fun recognizesCurrentEvaluationAndRejectsEmptyOldTables() {
        val mapper = CommentListListMapper()
        val page = """<form><select name="pjkc"><option value="">请选择</option>
            <option value="a">课程一</option><option value="b">课程二</option></select></form>"""
        val items = mapper.map(page).data!!
        assertEquals(listOf("a","b"), items.map { it.formValue })
        assertTrue(items.none { it.isDone == true })
        assertFalse(mapper.map("<table id='Table2'><tr><td>暂无</td></tr></table>").isSuccess())
    }
}
