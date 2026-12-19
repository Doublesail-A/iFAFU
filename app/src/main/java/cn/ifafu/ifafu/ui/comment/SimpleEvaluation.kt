package cn.ifafu.ifafu.ui.comment

import kotlin.math.abs

/** Five answers per course. The section membership and question wording come from this term's form. */
class SimpleEvaluation(private val form: EvaluationForm) {
    data class Prompt(val title: String, val hint: String, val labels: List<String>)

    private enum class Kind { LECTURE, LAB, SPORT, PRACTICE }
    private val hasBooks = "教材" in form.groups
    private val kind = courseKind()
    private val outcome = if (!hasBooks) 4 else if (kind == Kind.LECTURE) 0 else 1

    private fun courseKind(): Kind {
        val text = form.criteria.filter { it.group != "教材" }.joinToString(" ") { it.title }
        return when {
            sports.containsMatchIn(text) -> Kind.SPORT
            lab.containsMatchIn(text) -> Kind.LAB
            practice.containsMatchIn(text) -> Kind.PRACTICE
            // A general questionnaire can still be attached to a specialist course.
            Regex("体育|体能|篮球|足球|排球|羽毛球|游泳|武术").containsMatchIn(form.course.title) -> Kind.SPORT
            Regex("实验|上机").containsMatchIn(form.course.title) -> Kind.LAB
            practice.containsMatchIn(form.course.title) -> Kind.PRACTICE
            else -> Kind.LECTURE
        }
    }

    private val quality = listOf("很差", "较差", "一般", "较好", "很好")
    private val clarity = listOf("很难懂", "较难懂", "一般", "清楚", "很清楚")
    private val amount = listOf("很少", "较少", "一般", "较多", "很多")
    private fun teaching(title: String, hint: String) = Prompt(title, hint, clarity)
    private fun feedback(title: String, hint: String) = Prompt(title, hint,
        listOf("没有", "较少", "一般", "有帮助", "很有用"))
    private fun expectations(title: String, hint: String) = Prompt(title, hint,
        listOf("太松", "偏松", "合适", "偏严", "太严"))

    val prompts: List<Prompt> = when (kind) {
        Kind.LECTURE -> listOf(
            if (hasBooks) Prompt("专业与收获", "专业内容和知识拓展带来的收获怎么样？", quality)
            else Prompt("学术水平", "不看讲课技巧，老师的专业功底如何？", listOf("很浅", "较浅", "一般", "扎实", "深厚")),
            teaching("教学水平", "老师讲解重点和难点时，你听得懂、跟得上吗？"),
            expectations("严格程度", "考勤和作业要求怎么样？合适时得分最高。"),
            feedback("交流与反馈", "老师尊重你的意见吗？答疑和作业反馈有用吗？"),
            Prompt("学习收获", "这门课让你学到了多少知识和学习方法？", amount)
        )
        Kind.LAB -> listOf(
            Prompt("准备与安全", "实验器材、材料准备和安全提醒做得怎么样？", quality),
            teaching(if (hasBooks) "操作与收获" else "原理与示范", "老师讲原理、示范步骤后，你知道怎么操作吗？"),
            expectations("实验要求", "出勤、预习和操作要求怎么样？合适时得分最高。"),
            feedback("纠错与反馈", "现场纠错、答疑和实验报告批改对你有帮助吗？"),
            Prompt("实验收获", "动手实验后，你对操作和原理的掌握提高了多少？", amount)
        )
        Kind.SPORT -> listOf(
            Prompt("场地与器材", "场地、器材和运动安全准备得怎么样？", quality),
            teaching(if (hasBooks) "示范与掌握" else "动作示范", "老师讲解和示范后，你能掌握动作要领吗？"),
            expectations("训练要求", "出勤、纪律和训练强度怎么样？合适时得分最高。"),
            feedback("指导与纠错", "老师能注意到你的动作问题，给出有用的纠正吗？"),
            Prompt("运动收获", "你的运动技能和体能提高了多少？", amount)
        )
        Kind.PRACTICE -> listOf(
            Prompt("实践准备", "任务安排、物资准备和安全保障做得怎么样？", quality),
            teaching(if (hasBooks) "指导与收获" else "实践指导", "老师示范和指导后，你知道怎么完成任务吗？"),
            expectations("实践要求", "出勤、任务量和考核要求怎么样？合适时得分最高。"),
            feedback("跟进与反馈", "现场指导、答疑和报告反馈能帮你解决问题吗？"),
            Prompt("实践收获", "独立完成实际任务的能力提高了多少？", amount)
        )
    }.let { questions ->
        if (!hasBooks) questions else questions.take(4) +
            Prompt("教材体验", "教材是否贴合课程，内容准确、编排清楚、便于学习？", quality)
    }

    // Keep teacher assessments independent of book quality, even where a textbook
    // criterion also mentions skills, professional knowledge or learning outcomes.
    private fun source(q: Criterion): Int? {
        val text = q.title.substringAfter(" · ")
        return when {
            q.group == "教材" -> 4
            interaction.containsMatchIn(text) -> 3
            preparation.containsMatchIn(text) -> 0
            organization.containsMatchIn(text) -> 1
            rules.containsMatchIn(text) -> 2
            learning.containsMatchIn(text) -> outcome
            explanation.containsMatchIn(text) -> 1
            expertise.containsMatchIn(text) -> 0
            else -> null
        }
    }

    private val sources = form.criteria.map(::source)
    fun basis(row: Int): String = sources[row]?.let { prompts[it].title } ?: "教学体验综合"

    /** 0=A .. 3=D. Only use known levels and never the last (failing) option. */
    fun grades(answers: List<Int>): List<String> {
        require(form.canSimplify && answers.size == prompts.size && answers.all { it in 0..4 })
        val scores = answers.toMutableList()
        scores[2] = 4 - 2 * abs(answers[2] - 2)
        val overall = scores.take(if (hasBooks) 4 else 5).average()
        val values = sources.map { source -> source?.let { scores[it].toDouble() } ?: overall }
        val ranks = values.map { value ->
            when {
                value >= 3.5 -> 0
                value >= 2.5 -> 1
                value >= 0.5 -> 2
                else -> 3
            }
        }.toMutableList()
        form.groups.values.forEach { rows ->
            // Break ties by field key, so a reordered questionnaire produces the same result.
            val order = rows.sortedWith(compareBy({ values[it] }, { form.criteria[it].key }))
            if (rows.size > 1 && rows.all { ranks[it] == ranks[order.first()] }) {
                if (ranks[order.first()] == 0) ranks[order.first()]++ else ranks[order.last()]--
            }
            // Bound the unweighted mean at C without using the school's unknown weights.
            var excess = rows.sumOf { ranks[it] } - 2 * rows.size
            for (i in order.asReversed()) {
                if (excess <= 0) break
                if (ranks[i] == 3) {
                    ranks[i]--
                    excess--
                }
            }
            if (rows.size > 1 && rows.all { ranks[it] == 2 }) {
                ranks[order.first()] = 3
                ranks[order.last()] = 1
            }
        }
        return form.criteria.mapIndexed { i, question -> question.choices[ranks[i]].value }
    }

    private companion object {
        val sports = Regex("动作要领|动作错误|运动技术|运动技能|训练强度|所学运动|场地和器材|动作表现")
        val lab = Regex("实验设备|实验材料|实验操作|实验报告|实验原理|实验安全|实验过程|实验步骤|上机操作")
        val practice = Regex("实习|实训|实操|见习|实践课|实践教学|野外实习|课程设计|毕业设计")
        val interaction = Regex("交流|答疑|解答|反馈|批改|平等|尊重|关心|互动|辅导|耐心|纠正|纠错|纠偏|点评|解决疑问")
        val preparation = Regex("场地|器材|设备|材料准备|安全教育|注意事项|安全保障|实践准备|准备充分")
        val organization = Regex("培养目标|考核方法|承上启下|按章节|明确.*目标|讲解.*要求")
        val rules = Regex("考勤|出勤|纪律|严格|准时|考核|学习要求|课后要求|调停课|课堂管理|预习|训练强度|任务量")
        val learning = Regex("收获|掌握|受益|提高|独立思考|学习方法|加深|获得|启发|学到|视野|分析解决|增强学习兴趣|学会|能力提升")
        val explanation = Regex("讲解|讲课|动作要领|示范|教法|条理|清晰|难点|重点|板书|课件|组织|时间|进度|演示|节奏|指导|归纳|教学方法|讲授方法")
        val expertise = Regex("专业|学科|学术|理论|知识|前沿|熟悉|备课|内容丰富|科研|拓展|准确|授课内容|教学内容")
    }
}
