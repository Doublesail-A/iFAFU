package cn.ifafu.ifafu.schedule

import cn.ifafu.ifafu.ui.comment.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class EvaluationTest {
    private val courses = listOf(Course("a", "语文"), Course("b", "化学"), Course("c", "体育"))
    private val prompts = listOf("授课内容丰富，联系专业前沿", "讲解有条理，重点清楚", "严格考勤，管理课堂纪律",
        "及时批改作业，给予反馈", "提高分析问题的能力")
    private fun form(id: String = "a", count: Int = 5): EvaluationForm {
        val labels = listOf("优秀", "良好", "中等", "合格", "不合格")
        val criteria = List(count) { i ->
            Criterion("q" + i, prompts[i % prompts.size], labels.mapIndexed { j, label -> Choice("$id-$i-$j", label) })
        }
        return EvaluationForm(courses, id, criteria, List(count) { "" }, "意见" + id, false)
    }

    @Test fun legacyPopupLinksAndMultipleTeacherEntriesUseTheSameNativeForm() {
        val html = """<table id="Datagrid1"><tr><td>课程</td><td>教师</td></tr>
            <tr><td>数学</td><td>
            <a onclick="window.open('xsjxpj2_2.aspx?xkkh=a&amp;xh=test&amp;bsx=ll','window')">甲(已评价)</a>
            <a onclick="window.open('xsjxpj2_2.aspx?xkkh=b&amp;xh=test&amp;bsx=ll','window')">乙</a>
            </td></tr></table>"""
        val items = cn.ifafu.ifafu.service.mapper.commentlist.CommentListListMapper().map(html).data!!
        assertEquals(listOf("甲", "乙"), items.map { it.teacherName })
        assertEquals(listOf(true, false), items.map { it.isDone })
        assertEquals("xsjxpj2_2.aspx?xkkh=a&xh=test&bsx=ll", items.first().commentFullUrl)
    }

    @Test fun incompleteAlertIsNotASuccess() {
        val mapper = cn.ifafu.ifafu.service.mapper.commentcommit.CommentCommitMapper()
        assertFalse(mapper.map("<script>alert('请先完成评价！');</script>").isSuccess())
        assertTrue(mapper.map("<script>alert('完成评价！');</script>").isSuccess())
    }

    @Test fun allSimpleCombinationsAreBoundedAndNeverFlat() {
        val f = form(count = 17)
        assertEquals(5, EvaluationScoring.prompts.size)
        for (combination in 0 until 3125) {
            var n = combination
            val answers = List(5) { (n % 5).also { n /= 5 } }
            val result = EvaluationScoring.simple(f, answers)
            assertEquals(17, result.size)
            assertTrue(result.all { it.endsWith("-0") || it.endsWith("-1") })
            assertTrue(result.any { it.endsWith("-0") })
            assertTrue(result.any { it.endsWith("-1") })
        }
    }

    @Test fun questionMeaningBeatsPositionAndBothStrictnessExtremesAreSymmetric() {
        val f = form()
        val answers = listOf(0, 4, 0, 4, 0)
        val ratings = EvaluationScoring.simple(f, answers)
        assertEquals(listOf("a-0-1", "a-1-0", "a-2-1", "a-3-0", "a-4-1"), ratings)
        assertEquals(ratings.reversed(), EvaluationScoring.simple(f.copy(criteria = f.criteria.reversed()), answers))
        assertEquals(ratings, EvaluationScoring.simple(f, listOf(0, 4, 4, 4, 0)))
        assertEquals("a-2-0", EvaluationScoring.simple(f, listOf(0, 4, 2, 4, 0))[2])
    }

    @Test fun autoUsesTheActualValueOfExactlyOneRandomSecondChoicePerCourse() {
        val f = form(count = 17)
        val random = Random(43)
        val positions = List(100) {
            val values = EvaluationScoring.automatic(f, random)
            assertEquals(16, values.count { it.endsWith("-0") })
            assertEquals(1, values.count { it.endsWith("-1") })
            values.indexOfFirst { it.endsWith("-1") }
        }
        assertTrue(positions.distinct().size > 1)
        assertFalse(form(count = 1).canGenerate)
        assertFalse(f.copy(criteria = f.criteria.map { it.copy(choices = it.choices.reversed()) }).canGenerate)
    }

    private inner class Simulated : EvaluationGateway {
        val forms = courses.mapIndexed { i, c -> c.id to form(c.id, 5 + i) }.toMap().toMutableMap()
        val requests = mutableListOf<String>()
        var allowSubmit = true
        var mismatch = false
        var switchFailed = false
        override suspend fun select(form: EvaluationForm, target: String) = if (switchFailed) form else forms.getValue(target)
        override suspend fun save(form: EvaluationForm, ratings: List<String>, note: String?): EvaluationForm {
            requests += "save:" + form.current
            val updated = form.copy(ratings = ratings, note = note)
            if (!mismatch) forms[form.current] = updated
            val ready = allowSubmit && forms.values.all { it.complete }
            forms.keys.toList().forEach { forms[it] = forms.getValue(it).copy(ready = ready) }
            // School redirects to a different course after saving.
            return forms.getValue(if (form.current == "a") "b" else "a")
        }
        override suspend fun submit(form: EvaluationForm) { requests += "submit" }
    }

    @Test fun automaticReopensSavedCourseVerifiesAndSubmitsExactlyOnce() = runBlocking {
        val site = Simulated()
        val session = EvaluationSession(site)
        session.automatic(site.forms.getValue("b")) { _, _ -> }
        assertEquals(listOf("save:b", "save:a", "save:c", "submit"), site.requests)
        for (course in site.forms.values) {
            assertEquals(1, course.ratings.count { it.endsWith("-1") })
            assertEquals("意见" + course.current, course.note)
        }
    }

    @Test fun wrongCourseBadReadBackAndBlockedSubmitStopWithoutSubmitting() = runBlocking {
        repeat(3) { reason ->
            val site = Simulated().apply {
                switchFailed = reason == 0
                mismatch = reason == 1
                allowSubmit = reason != 2
            }
            val result = runCatching { EvaluationSession(site).automatic(form()) { _, _ -> } }
            assertTrue(result.isFailure)
            assertFalse(site.requests.contains("submit"))
            assertEquals(if (reason == 2) 3 else 1, site.requests.size)
        }
    }

    @Test fun manualSupportsEveryGradeAndDoesNotAutomaticallySubmit() = runBlocking {
        val site = Simulated()
        val f = form()
        val session = EvaluationSession(site)
        val allA = f.criteria.map { it.choices.first().value }
        assertTrue(runCatching { session.save(f, allA, null) }.isFailure)
        assertTrue(runCatching { session.save(f, listOf(""), null) }.isFailure)
        assertTrue(site.requests.isEmpty())
        val grades = f.criteria.mapIndexed { i, q -> q.choices[i].value }
        val result = session.save(f, grades, "独立意见")
        assertEquals(grades, result.ratings)
        assertEquals("独立意见", result.note)
        assertEquals(listOf("save:a"), site.requests)
    }
}
