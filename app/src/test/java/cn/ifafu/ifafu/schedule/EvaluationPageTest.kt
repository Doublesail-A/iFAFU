package cn.ifafu.ifafu.schedule

import cn.ifafu.ifafu.ui.comment.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class EvaluationPageTest {
    private val url = "https://fixture.invalid/course?xh=test".toHttpUrl()
    private fun exam(): String {
        val options = "<option value=''></option>" +
            listOf("优秀", "良好", "中等", "合格", "不合格").mapIndexed { i, label ->
                "<option value='v$i'>$label</option>"
            }.joinToString("")
        fun row(key: String, label: String) =
            "<tr><td class='FFF'>$label</td><td><select name='$key'>$options</select></td></tr>"
        val teaching = List(12) { row("DataGrid1:_ctl" + (it + 2) + ":JS1", "教学 $it") }.joinToString("")
        val books = List(3) { row("book.$it", "教材内容 $it") }.joinToString("")
        return """<form method='post'><input type='hidden' name='__VIEWSTATE' value='abc/+='>
            <select name='pjkc'><option value='one'>课程</option></select>
            <table id='DataGrid1'>$teaching</table><h2>评教材</h2><table>$books</table>
            <select name='term'><option value='current'>本学期</option></select>
            <input name='Button1' type='submit' value='保 存'>
            <input name='Button2' type='submit' value='提交' disabled></form>"""
    }

    @Test fun archivedQuestionnairesMatchBothGenerationsOfSchoolForms() {
        for (name in listOf("2_01", "fafu_comment_inner01")) {
            val html = File("src/test/java/cn/ifafu/ifafu/mapper/commentinner/html/$name.html").readText()
            val path = Jsoup.parse(html).selectFirst("form")!!.attr("action")
            val endpoint = url.resolve(path)!!
            val legacy = if (name == "2_01") null else listOf(Course(endpoint.toString(), "课程"))
            val form = EvaluationPage(endpoint, html, legacy).evaluation
            assertEquals(17, form.criteria.size)
            assertTrue(form.canGenerate)
            assertTrue(form.canSimplify)
        }
    }

    @Test fun everyModeIncludesTextbooksAndPreservesUnrelatedFields() {
        val page = EvaluationPage(url, exam())
        val f = page.evaluation
        assertEquals(15, f.criteria.size)
        assertTrue(f.criteria.last().title.contains("教材内容 2"))
        val manual = f.criteria.indices.map { "v" + it % 5 }
        for (grades in listOf(manual, EvaluationScoring.automatic(f), EvaluationScoring.simple(f, listOf(2,3,1,4,2)))) {
            val params = page.save(grades, null)
            assertEquals(grades, f.criteria.map { params[it.key] })
            assertEquals("current", params["term"])
            assertEquals("abc/+=", params["__VIEWSTATE"])
            assertFalse(params.containsKey("Button2"))
            assertEquals(grades.takeLast(3), List(3) { params["book.$it"] })
        }
        assertTrue(runCatching { page.save(manual.take(12), null) }.isFailure)
        val incomplete = EvaluationPage(url, exam().replace("value='v0'", "selected value='v0'")
            .replace("name='book.2'><option", "name='book.2'><option selected")).evaluation
        assertFalse(incomplete.complete)
    }

    @Test fun teacherAndBookGradesMustVaryIndependentlyEvenAtExtremeScores() {
        val page = EvaluationPage(url, exam())
        val f = page.evaluation
        assertEquals(mapOf("教师" to 12, "教材" to 3), f.groups.mapValues { it.value.size })
        val noBookVariation = List(15) { if (it == 1) "v1" else "v0" }
        assertTrue(f.ratingError(noBookVariation)!!.contains("教材"))
        assertTrue(runCatching { page.save(noBookVariation, null) }.isFailure)
        assertTrue(f.ratingError(noBookVariation.reversed())!!.contains("教师"))
        for (seed in 0 until 100) {
            val auto = EvaluationScoring.automatic(f, kotlin.random.Random(seed))
            assertNull(f.ratingError(auto))
            assertEquals(1, auto.take(12).count { it == "v1" })
            assertEquals(1, auto.takeLast(3).count { it == "v1" })
        }
        for (number in 0 until 3125) {
            var n = number
            val answers = List(5) { (n % 5).also { n /= 5 } }
            val grades = EvaluationScoring.simple(f, answers)
            assertNull(f.ratingError(grades))
            assertTrue(grades.all { it in listOf("v0", "v1", "v2", "v3") })
            f.groups.values.forEach { rows ->
                assertTrue(rows.map { grades[it].drop(1).toInt() }.average() <= 2.0)
            }
        }
    }

    @Test fun foreignPostTargetsAndDisabledSavesAreRejected() {
        for (target in listOf("https://other.invalid/course?xh=test", "/course?xh=different", "/different?xh=test")) {
            assertTrue(runCatching { EvaluationPage(url, exam().replace("<form ", "<form action='$target' ")) }.isFailure)
        }
        val page = EvaluationPage(url, exam().replace("name='Button1'", "disabled name='Button1'"))
        assertTrue(runCatching { page.save(EvaluationScoring.automatic(page.evaluation), null) }.isFailure)
        assertTrue(runCatching { page.submit() }.isFailure)
    }

    @Test fun onlyAnExplicitSuccessAcknowledgesFinalSubmission() {
        val missing = "<script>alert('当前<评教材>的指标，请全部评完！')</script>"
        assertEquals("当前<评教材>的指标，请全部评完！", EvaluationPage.responseMessage(missing))
        assertFalse(EvaluationPage.confirmed(missing))
        assertFalse(EvaluationPage.confirmed("<script>function show(){alert('提交成功！')}</script>"))
        assertFalse(EvaluationPage.confirmed("保存成功！"))
        assertTrue(EvaluationPage.confirmed("<script>window.alert('完成评价！')</script>"))
    }
}
