package cn.ifafu.ifafu.schedule

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import okhttp3.HttpUrl.Companion.toHttpUrl
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.ifafu.ifafu.R
import cn.ifafu.ifafu.databinding.EvaluationActivityBinding
import cn.ifafu.ifafu.ui.comment.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class EvaluationFormTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext
    private val names = listOf("准时上下课，认真管理课堂纪律。", "授课时重点突出，难点分析透彻。",
        "授课内容丰富，注重理论联系实际并适当前沿拓展。", "老师鼓励学生提出问题，并能及时给予解答。",
        "教师的讲解、提问能有效引导我们独立思考，提高分析解决问题的能力。", "老师及时批改作业并给予反馈。",
        "老师平等地对待每一位学生。", "多媒体课件设计清晰直观，板书工整规范。", "上课能够合理有效安排课堂时间。")
    private val labels = listOf("优秀", "良好", "中等", "合格", "不合格")
    private val courses = listOf(Course("a", "高等数学 D"), Course("b", "植物学实验 A"), Course("c", "普通化学（双语课）"))
    private fun fixture(legacy: Boolean): String {
        val options = courses.joinToString("") { "<option value='" + it.id + "'>" + it.title + "</option>" }
        val selector = if (legacy) "" else "<select name='pjkc' onchange='window.selected=this.value'>" + options + "</select>"
        val rows = names.mapIndexed { index, title ->
            val prefix = "DataGrid1:_ctl" + (index + 2) + ":"
            val id = prefix.replace(':', '_')
            val question = if (legacy) {
                "<span id='" + id + "lbl_pjnr'>" + title + "</span>" + labels.mapIndexed { i, label ->
                    "<div><input type='radio' name='" + prefix + "rb' id='" + id + "rb_" + i + "' value='" + (94-12*i) +
                        "'><label>" + label + "</label></div>"
                }.joinToString("")
            } else {
                "<select name='" + prefix + "JS1'><option value=''></option>" +
                    labels.joinToString("") { "<option>" + it + "</option>" } + "</select>"
            }
            "<tr><td>教学过程</td><td>1</td><td class='FFF'>" + title + "</td><td>" + question + "</td></tr>"
        }.joinToString("")
        val save = if (legacy) " 提 交 " else " 保 存 "
        return """<html><head><meta charset="utf-8"></head><body>
            <form method="post"><input type="hidden" name="__VIEWSTATE" value="abc/+="/>$selector
            <table id="DataGrid1">$rows</table>
            <textarea name="pjxx">保留意见</textarea>
            <input type="submit" name="Button1" value="$save" onclick="window.saved=true;return false">
            <input type="submit" name="Button2" value="提交" onclick="window.finalized=true;return false" disabled>
            </form></body></html>"""
    }

    private fun testForm(legacy: Boolean) {
        val url = "https://fixture.invalid/grades?xh=test".toHttpUrl()
        val page = EvaluationPage(url, fixture(legacy),
            if (legacy) courses.mapIndexed { i, c -> if (i == 0) c.copy(id = url.toString()) else c } else null)
        val f = page.evaluation
        assertEquals(courses.map { it.title }, f.courses.map { it.title })
        assertEquals(names, f.criteria.map { it.title })
        assertTrue(f.canGenerate)
        val grades = EvaluationScoring.simple(f, listOf(3, 4, 2, 4, 2))
        val params = page.save(grades, "有帮助")
        assertEquals("有帮助", params["pjxx"])
        assertEquals("abc/+=", params["__VIEWSTATE"])
        assertFalse(params.containsKey("Button2"))
        assertTrue(params.containsKey("Button1"))
        assertEquals(grades, f.criteria.map { params[it.key] })
        assertTrue(runCatching { page.submit() }.isFailure)
        if (!legacy) {
            val change = page.changeCourse("b")
            assertEquals("b", change["pjkc"])
            assertEquals("pjkc", change["__EVENTTARGET"])
            assertFalse(change.containsKey("Button1") || change.containsKey("Button2"))
            assertEquals("保留意见", change["pjxx"])
        }
    }

    @Test fun dropdownFormSavesPostedScoresAndGatesFinalSubmission() = testForm(false)
    @Test fun radioFormMapsRealOptionValues() = testForm(true)

    @Test fun nativeFormShowsAllChoicesAndRetainsDraftsAcrossModes() {
        val questions = names.mapIndexed { i, title -> Criterion("q" + i, title, labels.map { Choice(it, it) }) }
        val form = EvaluationForm(courses, "a", questions, List(names.size) { "" }, "", false)
        val drafts = EvaluationDrafts()
        ins.runOnMainSync {
            for ((width, night) in listOf(384 to false, 320 to true)) {
                val config = Configuration(ctx.resources.configuration).apply {
                    screenWidthDp = width
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                        (if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
                }
                val theme = ContextThemeWrapper(ctx.createConfigurationContext(config), R.style.AppTheme)
                val b = EvaluationActivityBinding.inflate(LayoutInflater.from(theme))
                val panel = EvaluationPanel(b)
                val d = drafts.draft(form)
                panel.onMode = { panel.render(d, it) }
                fun picture(name: String) {
                    val w = (width * theme.resources.displayMetrics.density).roundToInt()
                    val h = (820 * theme.resources.displayMetrics.density).roundToInt()
                    b.root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                    b.root.layout(0, 0, w, h)
                    fun check(view: View) {
                        assertFalse(view is WebView)
                        if (view.visibility != View.VISIBLE) return
                        if (view is ViewGroup) for (i in 0 until view.childCount) check(view.getChildAt(i))
                        if (view is TextView && view.text.isNotEmpty()) assertTrue(view.width > 0)
                    }
                    check(b.root)
                    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    b.root.draw(Canvas(bitmap))
                    File(ctx.getExternalFilesDir(null), "eval-" + name + width + ".png").outputStream().use {
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                    bitmap.recycle()
                }
                panel.render(d, panel.mode)
                assertEquals(EvaluationMode.SIMPLE, panel.mode)
                assertFalse(b.action.isEnabled)
                (0..4).forEach { i ->
                    val row = (b.questions.getChildAt(i * 2) as LinearLayout).getChildAt(2) as LinearLayout
                    assertEquals(5, row.childCount)
                    row.getChildAt(listOf(4, 3, 2, 4, 3)[i]).performClick()
                }
                assertTrue(b.action.isEnabled)
                assertTrue(b.preview.isEnabled)
                picture("simple")
                b.modes.getChildAt(2).performClick()
                assertEquals(EvaluationMode.MANUAL, panel.mode)
                assertEquals(EvaluationScoring.simple(form, d.simple), d.manual)
                for (i in names.indices) {
                    val row = b.questions.getChildAt(i * 2) as LinearLayout
                    val buttons = row.getChildAt(1) as LinearLayout
                    assertEquals(5, buttons.childCount)
                    buttons.getChildAt(i % 5).performClick()
                    assertEquals(labels[i % 5], d.manual[i])
                }
                picture("manual")
                assertTrue(b.action.isEnabled)
                b.modes.getChildAt(0).performClick()
                assertEquals(EvaluationMode.AUTO, panel.mode)
                picture("auto")
                b.modes.getChildAt(1).performClick()
                assertEquals(listOf(4, 3, 2, 4, 3), d.simple)
                d.answer(0, 0)
                assertEquals(labels[4], d.manual[4]) // changing simple answers keeps explicit manual edits
                assertTrue(drafts.draft(form.copy(current = "b")).manual.all { it == "" })
                assertSame(d, drafts.draft(form))
                drafts.courses.clear()
                val practical = form.copy(current = "b", criteria = questions.mapIndexed { i, q ->
                    q.copy(title = listOf("实验设备准备", "实验原理和操作示范", "实验报告批改",
                        "实验安全教育", "预习检查", "掌握实验操作").getOrElse(i) { "教材内容" },
                        group = if (i >= 6) "教材" else "教师")
                })
                val fresh = drafts.draft(practical)
                panel.render(fresh, EvaluationMode.SIMPLE)
                fun prompt(i: Int) = ((b.questions.getChildAt(i * 2) as LinearLayout).getChildAt(0) as TextView).text
                assertEquals("准备与安全", prompt(0).toString())
                assertEquals("教材体验", prompt(4).toString())
                assertFalse(b.action.isEnabled)
                listOf(4, 3, 2, 4, 0).forEachIndexed { i, option -> fresh.answer(i, option) }
                panel.render(fresh, EvaluationMode.SIMPLE)
                assertTrue(b.preview.isEnabled)
                assertTrue(fresh.manual.takeLast(3).contains("合格"))
                assertFalse(fresh.manual.contains("不合格"))
                picture("lab")
                drafts.courses.clear()
            }
        }
    }
}
