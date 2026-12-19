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
        assertEquals(5, f.simplified.prompts.size)
        for (combination in 0 until 3125) {
            var n = combination
            val answers = List(5) { (n % 5).also { n /= 5 } }
            val result = EvaluationScoring.simple(f, answers)
            assertEquals(17, result.size)
            val ranks = result.map { it.substringAfterLast('-').toInt() }
            assertTrue(ranks.all { it in 0..3 })
            assertTrue(ranks.average() <= 2)
            assertNull(f.ratingError(result))
        }
    }

    @Test fun questionMeaningBeatsPositionAndBothStrictnessExtremesAreSymmetric() {
        val f = form()
        val answers = listOf(0, 4, 0, 4, 0)
        val ratings = EvaluationScoring.simple(f, answers)
        assertEquals(listOf("a-0-3", "a-1-0", "a-2-3", "a-3-0", "a-4-3"), ratings)
        assertEquals(ratings.reversed(), EvaluationScoring.simple(f.copy(criteria = f.criteria.reversed()), answers))
        assertEquals(ratings, EvaluationScoring.simple(f, listOf(0, 4, 4, 4, 0)))
        assertEquals("a-2-0", EvaluationScoring.simple(f, listOf(0, 4, 2, 4, 0))[2])
    }

    @Test fun courseWordingSelectsPromptsAndTheRightAnswerForEachRow() {
        fun questionnaire(vararg questions: String): EvaluationForm {
            val f = form(count = questions.size)
            return f.copy(criteria = f.criteria.mapIndexed { i, row ->
                row.copy(title = questions[i], group = if (questions[i].startsWith("教材")) "教材" else "教师")
            })
        }
        fun labels(f: EvaluationForm) = f.criteria.indices.map { f.simplified.basis(it) }
        val lab = questionnaire("实验材料准备", "课前预习检查", "实验操作前的安全教育",
            "实验原理讲解和步骤示范", "发现实验错误并及时纠正", "实验报告批改", "掌握实验操作", "加深对原理的理解")
        assertEquals(listOf("准备与安全", "实验要求", "准备与安全", "原理与示范", "纠错与反馈",
            "纠错与反馈", "实验收获", "实验收获"), labels(lab))
        val sport = questionnaire("场地和器材", "动作要领示范", "考勤", "纠正动作错误",
            "我掌握了所学运动", "教材有助于掌握技能", "教材内容准确", "教材编排清晰")
        assertEquals(listOf("场地与器材", "示范与掌握", "训练要求", "指导与纠错", "示范与掌握",
            "教材体验", "教材体验", "教材体验"), labels(sport))
        val low = sport.simplified.grades(listOf(4, 4, 2, 3, 0))
        val high = sport.simplified.grades(listOf(4, 4, 2, 3, 4))
        assertEquals(low.take(5), high.take(5))
        assertTrue(low.takeLast(3).any { it.endsWith("-3") })
        assertNotEquals(low.takeLast(3), high.takeLast(3))
        val practice = questionnaire("实习任务量", "实习指导", "现场答疑", "实践准备", "提高实践能力")
        assertEquals(listOf("实践要求", "实践指导", "跟进与反馈", "实践准备", "实践收获"), labels(practice))
        val lecture = questionnaire("明确考核方法", "讲课清晰，吸引兴趣", "了解学科前沿", "独立思考", "新出现的未知项目")
        assertEquals(listOf("教学水平", "教学水平", "学术水平", "学习收获", "教学体验综合"), labels(lecture))
    }

    @Test fun allFourGradesAreReachableAndUnknownScalesCannotBeInferred() {
        val f = form()
        val grades = f.simplified.grades(listOf(4, 3, 1, 0, 2))
        assertEquals(setOf("0","1","2","3"), grades.map { it.substringAfterLast('-') }.toSet())
        val unknown = f.copy(criteria = f.criteria.map { it.copy(choices = it.choices.take(4)) })
        assertFalse(unknown.canSimplify)
        assertTrue(runCatching { EvaluationScoring.simple(unknown, List(5) { 0 }) }.isFailure)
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

    @Test fun validationComparesChoiceRanksAndDoesNotSendAUniformSection() = runBlocking {
        val site = Simulated()
        val initial = form(count = 7)
        val mixed = initial.copy(criteria = initial.criteria.mapIndexed { index, question ->
            question.copy(group = if (index % 2 == 0) "教师" else "教材")
        })
        val uniformBook = mixed.criteria.mapIndexed { i, q -> q.choices[if (i == 2) 0 else 1].value }
        assertTrue(mixed.ratingError(uniformBook)!!.contains("教材"))
        val result = runCatching { EvaluationSession(site).save(mixed, uniformBook, "") }
        assertTrue(result.isFailure)
        assertTrue(site.requests.isEmpty())
    }

    @Test fun interruptedRunResumesWithoutOverwritingSavedGradesUnlessRequested() = runBlocking {
        for (replace in listOf(false, true)) {
            val site = Simulated()
            val initial = site.forms.getValue("a")
            val prior = initial.copy(ratings = initial.criteria.map { it.choices[2].value })
            site.forms["a"] = prior
            EvaluationSession(site).automatic(prior, replace) { _, _ -> }
            assertEquals(replace, "save:a" in site.requests)
            if (!replace) assertEquals(prior.ratings, site.forms.getValue("a").ratings)
            assertEquals(1, site.requests.count { it == "submit" })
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
