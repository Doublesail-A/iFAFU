package cn.ifafu.ifafu.ui.comment

import kotlin.random.Random

data class Course(val id: String, val title: String)
data class Choice(val value: String, val label: String)
data class Criterion(val key: String, val title: String, val choices: List<Choice>, val group: String = "教师") {
    // Only infer grades when the school actually identifies the top two options.
    fun supportsAB() = choices.size >= 3 &&
        choices[0].label.trim().matches(Regex("优秀|优|A([.、：: ]*优秀)?", RegexOption.IGNORE_CASE)) &&
        choices[1].label.trim().matches(Regex("良好|良|B([.、：: ]*良好)?", RegexOption.IGNORE_CASE))

    fun supportsAD() = choices.size >= 5 && supportsAB() &&
        choices[2].label.trim().matches(Regex("中等|中|一般|C([.、：: ]*(中等|一般))?", RegexOption.IGNORE_CASE)) &&
        choices[3].label.trim().matches(Regex("合格|及格|D([.、：: ]*(合格|及格))?", RegexOption.IGNORE_CASE))
}

data class EvaluationForm(
    val courses: List<Course>,
    val current: String,
    val criteria: List<Criterion>,
    val ratings: List<String>,
    val note: String?,
    val ready: Boolean
) {
    val course get() = courses.first { it.id == current }
    // The site validates each teacher and the textbook section independently.
    val groups = criteria.indices.groupBy { criteria[it].group }
    val canGenerate get() = groups.values.any { it.size >= 2 } && criteria.all { it.supportsAB() }

    val canSimplify = canGenerate && criteria.all { it.supportsAD() }
    val simplified by lazy { SimpleEvaluation(this) }

    fun ratingError(grades: List<String>): String? {
        if (grades.size != criteria.size) return "请先完成每一项评分。"
        val ranks = criteria.mapIndexed { i, q -> q.choices.indexOfFirst { it.value == grades[i] } }
        if (-1 in ranks) return "请先完成每一项评分。"
        for ((name, rows) in groups) {
            if (rows.size > 1 && rows.all { ranks[it] == ranks[rows.first()] }) {
                return "「" + name + "」的评分不能全部相同，请核对这一组。"
            }
        }
        return null
    }
    val complete get() = criteria.indices.all { i -> criteria[i].choices.any { it.value == ratings[i] } }

    init {
        require(courses.any { it.id == current } && courses.map { it.id }.distinct().size == courses.size)
        require(criteria.isNotEmpty() && criteria.size == ratings.size && criteria.distinctBy { it.key }.size == criteria.size)
        require(criteria.all { q ->
            q.choices.size >= 2 && q.choices.all { it.value.isNotBlank() } &&
                q.choices.distinctBy { it.value }.size == q.choices.size
        })
    }
}

enum class EvaluationMode(val title: String) {
    AUTO("一键评教"), SIMPLE("简易评教"), MANUAL("手动评教")
}

object EvaluationScoring {
    fun simple(form: EvaluationForm, answers: List<Int>) = form.simplified.grades(answers)

    fun automatic(form: EvaluationForm, random: Random = Random.Default): List<String> {
        require(form.canGenerate)
        val seconds = form.groups.values.filter { it.size > 1 }.map { it.random(random) }.toSet()
        return form.criteria.mapIndexed { i, q -> q.choices[if (i in seconds) 1 else 0].value }
    }
}

/** Only a new server response may acknowledge a save. No retries of POSTs. */
interface EvaluationGateway {
    suspend fun select(form: EvaluationForm, target: String): EvaluationForm
    suspend fun save(form: EvaluationForm, ratings: List<String>, note: String?): EvaluationForm
    suspend fun submit(form: EvaluationForm)
}

class EvaluationSession(private val gateway: EvaluationGateway) {
    private fun checked(form: EvaluationForm, response: EvaluationForm, target: String): EvaluationForm {
        check(response.current == target && response.courses.map { it.id }.toSet() == form.courses.map { it.id }.toSet()) {
            "课程列表发生变化，请重新读取。"
        }
        return response
    }

    suspend fun select(form: EvaluationForm, target: String): EvaluationForm {
        require(form.courses.any { it.id == target })
        return if (target == form.current) form else checked(form, gateway.select(form, target), target)
    }

    suspend fun save(form: EvaluationForm, grades: List<String>, note: String?): EvaluationForm {
        form.ratingError(grades)?.let { throw IllegalArgumentException(it) }
        val response = gateway.save(form, grades, note)
        // Some versions move to the following course immediately after saving.
        val saved = checked(form, select(response, form.current), form.current)
        check(saved.criteria == form.criteria && saved.ratings == grades &&
            saved.note?.trim() == note?.trim()) { "未能核对「" + form.course.title + "」的保存结果，请重新读取。" }
        return saved
    }

    suspend fun submit(form: EvaluationForm) {
        check(form.ready && form.complete) { "教务系统尚未开放提交，请核对每门课的保存状态。" }
        gateway.submit(form)
    }

    suspend fun automatic(start: EvaluationForm, replaceSaved: Boolean = false, progress: (Int, Course?) -> Unit) {
        var current = start
        val queue = listOf(start.course) + start.courses.filterNot { it.id == start.current }
        for ((index, course) in queue.withIndex()) {
            progress(index, course)
            current = select(current, course.id)
            if (!replaceSaved && current.complete) continue
            check(current.canGenerate) { "「" + course.title + "」的选项需要手动核对，已停止。" }
            current = save(current, EvaluationScoring.automatic(current), current.note)
        }
        progress(queue.size, null)
        submit(current)
    }
}
