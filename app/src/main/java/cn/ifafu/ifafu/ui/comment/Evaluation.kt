package cn.ifafu.ifafu.ui.comment

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random

data class Course(val id: String, val title: String)
data class Choice(val value: String, val label: String)
data class Criterion(val key: String, val title: String, val choices: List<Choice>) {
    // Only infer grades when the school actually identifies the top two options.
    fun supportsAB() = choices.size >= 3 &&
        choices[0].label.trim().matches(Regex("优秀|优|A([.、：: ]*优秀)?", RegexOption.IGNORE_CASE)) &&
        choices[1].label.trim().matches(Regex("良好|良|B([.、：: ]*良好)?", RegexOption.IGNORE_CASE))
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
    val canGenerate get() = criteria.size >= 2 && criteria.all { it.supportsAB() }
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
    data class Prompt(val title: String, val hint: String, val labels: List<String>)

    val prompts = listOf(
        Prompt("学术水平", "不看讲课技巧，老师的专业功底如何？",
            listOf("很浅", "较浅", "一般", "扎实", "深厚")),
        Prompt("教学水平", "老师讲解难点时，你听得懂、跟得上吗？",
            listOf("很难懂", "较难懂", "一般", "清楚", "很清楚")),
        Prompt("严格程度", "考勤和作业有多严？要求合适时得分最高。",
            listOf("太松", "偏松", "合适", "偏严", "太严")),
        Prompt("交流与反馈", "老师的答疑和作业反馈有帮助吗？",
            listOf("没有", "较少", "一般", "有帮助", "很有用")),
        Prompt("学习收获", "上完这门课，你觉得自己学到了多少？",
            listOf("很少", "较少", "一般", "较多", "很多"))
    )

    // Classify by the actual wording, never by a semester-specific question number.
    private val strictness = Regex("考勤|纪律|严格|准时|考核|学习要求|课后要求|上下课|调停课|课堂管理")
    private val feedback = Regex("交流|答疑|解答|反馈|批改|平等|尊重|关心|互动|辅导|鼓励|耐心|指导")
    private val gains = Regex("收获|掌握|受益|提高|兴趣|独立思考|学习方法|认识|能力|启发|学到|视野")
    private val knowledge = Regex("专业|学科|学术|理论|知识|前沿|熟悉|备课|内容丰富|科研|拓展|准确|实践")
    private val clarity = Regex("教学|讲|教法|条理|清晰|难点|重点|板书|课件|组织|时间|进度|演示|节奏|课堂")

    private fun relevance(text: String, scores: List<Int>): Double = when {
        strictness.containsMatchIn(text) -> scores[2].toDouble()
        feedback.containsMatchIn(text) -> scores[3].toDouble()
        gains.containsMatchIn(text) -> scores[4].toDouble()
        knowledge.containsMatchIn(text) -> scores[0].toDouble()
        clarity.containsMatchIn(text) -> scores[1].toDouble()
        else -> scores.average()
    }

    /** Five answers in 0..4. Course-wide strength determines how many A's;
     * the strongest matching criteria receive those A's. Both grades must occur. */
    fun simple(form: EvaluationForm, answers: List<Int>): List<String> {
        require(form.canGenerate && answers.size == prompts.size && answers.all { it in 0..4 })
        val scores = answers.toMutableList()
        scores[2] = 4 - 2 * abs(answers[2] - 2)
        val count = form.criteria.size
        val excellent = (scores.average() * count / 4).roundToInt().coerceIn(1, count - 1)
        val strongest = form.criteria.indices.sortedByDescending { relevance(form.criteria[it].title, scores) }
            .take(excellent).toSet()
        return form.criteria.mapIndexed { i, q -> q.choices[if (i in strongest) 0 else 1].value }
    }

    fun automatic(form: EvaluationForm, random: Random = Random.Default): List<String> {
        require(form.canGenerate)
        val second = random.nextInt(form.criteria.size)
        return form.criteria.mapIndexed { i, q -> q.choices[if (i == second) 1 else 0].value }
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
        require(grades.size == form.criteria.size && form.criteria.indices.all { i ->
            form.criteria[i].choices.any { it.value == grades[i] }
        }) { "请先完成每一项评分。" }
        require(!form.criteria.indices.all { form.criteria[it].choices.first().value == grades[it] }) {
            "教务系统不接受全 A，请核对评分。"
        }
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

    suspend fun automatic(start: EvaluationForm, progress: (Int, Course?) -> Unit) {
        var current = start
        val queue = listOf(start.course) + start.courses.filterNot { it.id == start.current }
        for ((index, course) in queue.withIndex()) {
            progress(index, course)
            current = select(current, course.id)
            check(current.canGenerate) { "「" + course.title + "」的选项需要手动核对，已停止。" }
            current = save(current, EvaluationScoring.automatic(current), current.note)
        }
        progress(queue.size, null)
        submit(current)
    }
}
