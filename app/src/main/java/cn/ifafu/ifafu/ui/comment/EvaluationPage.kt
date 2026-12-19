package cn.ifafu.ifafu.ui.comment

import okhttp3.HttpUrl
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/** One server response and its postback state. Never reuse the fields after a POST. */
internal class EvaluationPage(val url: HttpUrl, html: String, private val legacy: List<Course>? = null,
                              private val allDone: Boolean = false) {
    private val document = Jsoup.parse(html)
    private val form = document.selectFirst("form:has(select[name=pjkc]),form:has(#Datagrid1),form:has(#DataGrid1)")
        ?: error("没有找到评教表，请确认评教是否开放。")
    private val picker = form.selectFirst("select[name=pjkc]")
    private val grid = form.selectFirst("#DataGrid1,#Datagrid1")
    private val saveButton = form.selectFirst("input[name=Button1]")
    private val submitButton = form.selectFirst("input[name=Button2]")
    private val note = form.selectFirst("textarea[name=pjxx],textarea[name=txt_pjxx]")
    private val action = form.attr("action").trim()
    val destination = if (action.isEmpty()) url else url.resolve(action) ?: error("评教表单地址无效。")
    val courses = legacy ?: picker?.select("option:not([disabled])").orEmpty()
        .filter { it.value().isNotBlank() }.map { Course(it.value(), it.text()) }
    val current = if (legacy != null) url.toString() else picker?.selectedOption()?.value().orEmpty()
    val waitSeconds = form.selectFirst("input[name=TextBox1]")?.value()?.trim()?.toIntOrNull()?.coerceAtLeast(0) ?: 0
    private val legacyMode = legacy != null

    init {
        check(destination.scheme == url.scheme && destination.host == url.host && destination.port == url.port &&
            destination.encodedPath == url.encodedPath && destination.username.isEmpty() && destination.password.isEmpty() &&
            listOf("xh", "xkkh", "zgh").all { key ->
                (key != "xh" && !legacyMode) || destination.queryParameterValues(key) == url.queryParameterValues(key)
            }) { "评教表单地址已变化，请重新进入。" }
        check(courses.isNotEmpty() && courses.distinctBy { it.id }.size == courses.size) { "课程列表为空或存在重复，请重新读取。" }
        check(legacyMode == (picker == null)) { "评教表单格式已变化，请重新读取。" }
    }

    private fun Element.selectedOption(): Element? = selectFirst("option[selected]") ?: selectFirst("option")
    private fun Element.value() = if (tagName() == "option" && !hasAttr("value")) text() else attr("value")
    private fun String.normalizeLines() = replace("\r\n", "\n").replace('\r', '\n')

    private fun parse(): EvaluationForm {
        val grades = mutableListOf<String>()
        val criteria = mutableListOf<Criterion>()
        val hasTextbooks by lazy { "评教材" in form.text() }
        if (legacyMode) {
            val table = grid ?: error("当前课程没有评价项目。")
            table.select("input[type=radio][name]").groupBy { it.attr("name") }.forEach { (key, radios) ->
                check(key.matches(Regex("Datagrid1[:$].*[:$]rb", RegexOption.IGNORE_CASE))) { "无法识别评分字段。" }
                val labelId = radios.first().id().replace(Regex("_rb_\\d+$", RegexOption.IGNORE_CASE), "_lbl_pjnr")
                val title = document.getElementById(labelId)?.text().orEmpty()
                val options = radios.map { r -> Choice(r.value(), r.parent()?.selectFirst("label")?.text() ?: r.value()) }
                criteria += Criterion(key, title.ifBlank { "评价项目 " + (criteria.size + 1) }, options)
                grades += radios.firstOrNull { it.hasAttr("checked") }?.value().orEmpty()
            }
        } else {
            // The school may render a second, independent textbook table. Its IDs and
            // field names differ across courses. Preserve each original POST key.
            for (control in form.select("select[name]")) {
                if (control === picker) continue
                val key = control.attr("name")
                val choices = control.select("option:not([disabled])").toList().filter { it.value().isNotBlank() }
                    .map { Choice(it.value(), it.text().ifBlank { it.value() }) }
                val table = control.parents().firstOrNull { it.tagName() == "table" }
                val teacherScore = key.matches(teacherField)
                if (!teacherScore && choices.map { it.label } != gradeScale) {
                    check(table !== grid || grid == null) { "无法识别评分字段。" }
                    continue
                }
                val tr = control.parents().firstOrNull { it.tagName() == "tr" } ?: error("未找到评教题目。")
                val text = tr.selectFirst("td.FFF,[id$=lbl_pjnr]")?.text()
                    ?: tr.children().toList().filter { it.selectFirst("input,select,textarea") == null }
                        .map { it.text() }.filterNot { it.matches(Regex("[\\d.、% ]*")) }.maxByOrNull { it.length }
                    ?: "评价项目 " + (criteria.size + 1)
                val teacher = if (table != null && tr.select("select[name]").size > 1) {
                    val col = control.parents().firstOrNull { it.tagName() == "td" }?.elementSiblingIndex()
                    table.selectFirst("tr")?.children()?.getOrNull(col ?: -1)?.text().orEmpty()
                } else ""
                val group = when {
                    !teacherScore && table !== grid && hasTextbooks -> "教材"
                    teacher.isNotBlank() -> teacher
                    teacherScore || table === grid -> "教师"
                    else -> "附加评价"
                }
                val title = if (group == "教师") text else "$group · $text"
                criteria += Criterion(key, title, choices, group)
                grades += control.selectedOption()?.value().orEmpty()
            }
        }
        check(criteria.isNotEmpty()) { "本门课程暂无可填写的评价项目。" }
        val label = submitButton?.value()?.filterNot { it.isWhitespace() }.orEmpty()
        val ready = if (legacyMode) allDone else submitButton != null && !submitButton.hasAttr("disabled") &&
            "提交" in label && "先完成" !in label && "未完成" !in label
        return EvaluationForm(courses, current, criteria, grades, note?.wholeText()?.normalizeLines(), ready)
    }

    val evaluation: EvaluationForm by lazy { parse() }

    private fun fields(): MutableMap<String, String> {
        val values = linkedMapOf<String, String>()
        for (el in form.select("input[name],textarea[name],select[name]")) {
            if (el.hasAttr("disabled")) continue
            val key = el.attr("name")
            if (el.tagName() == "input") when (el.attr("type").lowercase()) {
                "button", "submit", "image", "reset", "file", "password" -> continue
                "radio", "checkbox" -> if (!el.hasAttr("checked")) continue
            }
            values[key] = when (el.tagName()) {
                "textarea" -> el.wholeText().normalizeLines()
                "select" -> el.selectedOption()?.value().orEmpty()
                else -> el.value()
            }
        }
        check(!values["__VIEWSTATE"].isNullOrBlank()) { "教务表单已过期，请重新读取。" }
        values["__EVENTTARGET"] = ""
        values["__EVENTARGUMENT"] = ""
        return values
    }

    fun changeCourse(id: String): Map<String, String> {
        check(picker != null && !picker.hasAttr("disabled") && courses.any { it.id == id }) { "课程不可切换，请重新读取。" }
        return fields().apply {
            put("pjkc", id)
            put("__EVENTTARGET", "pjkc")
        }
    }

    fun save(grades: List<String>, comment: String?): Map<String, String> {
        val button = saveButton ?: error("教务系统未开放保存。")
        val expected = if (legacyMode) "提交" else "保存"
        check(!button.hasAttr("disabled") && button.value().filterNot { it.isWhitespace() }.contains(expected)) {
            "教务系统未开放保存。"
        }
        val questions = evaluation.criteria
        evaluation.ratingError(grades)?.let { error(it) }
        return fields().apply {
            questions.forEachIndexed { i, row ->
                val controls = form.getElementsByAttributeValue("name", row.key)
                check(controls.any { !it.hasAttr("disabled") && (it.tagName() == "select" || it.value() == grades[i]) }) {
                    "当前课程的评分不可修改。"
                }
                put(row.key, grades[i])
            }
            if (note != null && comment != evaluation.note) {
                check(!note.hasAttr("disabled") && !note.hasAttr("readonly")) { "本门课的意见不可修改。" }
                put(note.attr("name"), comment.orEmpty().normalizeLines())
            }
            put("Button1", button.value())
        }
    }

    fun submit(): Map<String, String> {
        check(!legacyMode && evaluation.ready && evaluation.complete && submitButton != null) { "教务系统尚未开放提交。" }
        return fields().apply { put("Button2", submitButton.value()) }
    }

    companion object {
        private val teacherField = Regex("DataGrid1[:$].*[:$]JS\\d+", RegexOption.IGNORE_CASE)
        private val gradeScale = listOf("优秀", "良好", "中等", "合格", "不合格")

        // Immediate alerts are responses. Ignore alerts in helper functions.
        private val alert = Regex("""^\s*(?:<!--\s*)?(?:window\.)?alert\s*\(\s*['"]([^'"]{1,180})['"]\s*\)""")
        private val submitted = Regex("^(?:您|恭喜您)?(?:已|已经)?(?:评价数据提交成功|提交成功|评教成功|评价成功|完成评价|完成了评价|评价已提交|评教已提交)[！!。]*$")
        fun responseMessage(html: String): String? = Jsoup.parse(html).select("script")
            .firstNotNullOfOrNull { alert.find(it.data())?.groupValues?.get(1)?.trim() }

        fun confirmed(html: String) = submitted.matches(responseMessage(html) ?: Jsoup.parse(html).body().text().trim())
    }
}
