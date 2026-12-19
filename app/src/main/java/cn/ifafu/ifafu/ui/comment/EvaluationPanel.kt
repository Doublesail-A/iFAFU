package cn.ifafu.ifafu.ui.comment

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import cn.ifafu.ifafu.databinding.EvaluationActivityBinding
import com.google.android.material.R.attr
import com.google.android.material.color.MaterialColors
import com.google.android.material.textview.MaterialTextView
import kotlin.math.roundToInt

class EvaluationDraft(val form: EvaluationForm) {
    val simple = MutableList(form.simplified.prompts.size) { -1 }
    val manual = form.ratings.toMutableList()
    var note = form.note
    var savedSimple: List<Int>? = null
    var manualEdited = false

    fun answer(index: Int, value: Int) {
        simple[index] = value
        if (!manualEdited) grades(EvaluationMode.SIMPLE)?.let(::applyGenerated)
    }

    fun applyGenerated(grades: List<String>) {
        manual.indices.forEach { manual[it] = grades[it] }
        manualEdited = false
    }
    val edited get() = note != form.note || manual != form.ratings ||
        (simple.any { it >= 0 } && simple != savedSimple)

    fun grades(mode: EvaluationMode): List<String>? = when (mode) {
        EvaluationMode.SIMPLE -> if (form.canSimplify && -1 !in simple) EvaluationScoring.simple(form, simple) else null
        EvaluationMode.MANUAL -> manual.takeIf { !it.contains("") }?.toList()
        EvaluationMode.AUTO -> null
    }
}

/** All questions, choices and notes are native controls. */
class EvaluationPanel(private val b: EvaluationActivityBinding) {
    private val context = b.root.context
    private fun dp(size: Int) = (size * context.resources.displayMetrics.density).roundToInt()
    private fun color(id: Int) = MaterialColors.getColor(b.root, id)
    private fun shape(id: Int, radius: Int) = GradientDrawable().apply {
        setColor(color(id))
        cornerRadius = dp(radius).toFloat()
    }
    private fun label(message: String, size: Int, tone: Int = attr.colorOnSurface) =
        MaterialTextView(context).apply {
            text = message
            textSize = size.toFloat()
            setTextColor(color(tone))
            includeFontPadding = false
        }

    private lateinit var draft: EvaluationDraft
    private val form get() = draft.form
    var mode = EvaluationMode.SIMPLE
        private set
    var onMode: (EvaluationMode) -> Unit = {}
    private var updating = false

    init {
        b.note.doAfterTextChanged {
            if (!updating && ::draft.isInitialized && form.note != null) {
                draft.note = it.toString()
                updateFooter()
            }
        }
    }

    fun render(value: EvaluationDraft, selected: EvaluationMode) = with(b) {
        draft = value
        mode = selected
        state.isVisible = false
        content.isVisible = true
        val auto = mode == EvaluationMode.AUTO
        val simple = mode == EvaluationMode.SIMPLE
        title.text = if (auto) "全部课程" else form.course.title
        position.text = if (auto) form.courses.size.toString() + " 门" else
            (form.courses.indexOf(form.course) + 1).toString() + " / " + form.courses.size
        dropdown.isVisible = !auto && form.courses.size > 1
        course.isClickable = dropdown.isVisible
        course.isFocusable = dropdown.isVisible
        course.contentDescription = if (dropdown.isVisible) "切换课程，" + title.text + "，" + position.text else null

        modes.removeAllViews()
        modes.background = shape(attr.colorSurfaceContainer, 28)
        choices(modes, EvaluationMode.values().map { it.title }, selected.ordinal, "评教方式", tab = true) {
            if (it != mode.ordinal) onMode(EvaluationMode.values()[it])
        }
        updating = true
        noteBox.isVisible = !auto && form.note != null
        note.setText(value.note)
        note.clearFocus()
        updating = false
        questions.removeAllViews()
        val uniform = form.criteria.map { it.choices.map(Choice::label) }.distinct().size == 1
        legend.isVisible = mode == EvaluationMode.MANUAL && uniform
        if (legend.isVisible) legend.text = form.criteria.first().choices.mapIndexed { index, c ->
            ('A' + index) + " " + c.label
        }.joinToString("    ")
        when {
            auto -> autoSummary()
            simple && !form.canSimplify -> message("本门课的评分选项有变化，请切换到手动评教逐项填写。")
            simple -> simpleQuestions()
            else -> manualQuestions(uniform)
        }
        finishAll.isVisible = form.ready && !auto
        completion.isVisible = !auto
        action.text = when {
            auto -> "一键评教并提交"
            form.ready || form.courses.size == 1 -> "保存本门"
            else -> "保存并继续"
        }
        updateFooter()
        scroll.scrollTo(0, 0)
    }

    private fun updateFooter() = with(b) {
        val simple = mode == EvaluationMode.SIMPLE
        val auto = mode == EvaluationMode.AUTO
        val total = if (simple) draft.simple.size else form.criteria.size
        val done = if (simple) draft.simple.count { it >= 0 } else draft.manual.count { it.isNotBlank() }
        completion.max = total
        completion.progress = done
        answered.text = when {
            auto -> "共 " + form.courses.size + " 门"
            form.complete && !draft.edited -> "已保存"
            else -> "已答 " + done + " / " + total
        }
        preview.isVisible = simple && form.canSimplify
        preview.isEnabled = done == total || form.complete
        action.isEnabled = if (auto) form.canGenerate || form.complete else draft.grades(mode) != null
    }

    private fun simpleQuestions() {
        form.simplified.prompts.forEachIndexed { index, prompt ->
            val box = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(4), dp(8), dp(4), dp(4))
                addView(label(prompt.title, 16).apply { paint.isFakeBoldText = true })
                addView(label(prompt.hint, 13, attr.colorOnSurfaceVariant).apply {
                    setPadding(0, dp(3), 0, dp(4))
                })
            }
            val row = LinearLayout(context)
            choices(row, prompt.labels, draft.simple[index], prompt.title) {
                draft.answer(index, it)
                updateFooter()
            }
            box.addView(row, MATCH_PARENT, WRAP_CONTENT)
            b.questions.addView(box)
            divider()
        }
        message("评分范围 A～D，各组平均等级不低于 C。可预览每道题的评分，或转为手动调整。")
    }

    private fun manualQuestions(uniform: Boolean) {
        form.criteria.forEachIndexed { index, q ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
            }
            val question = label(q.title, 14)
            question.setPadding(dp(2), dp(4), dp(6), dp(4))
            row.addView(question, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            val options = LinearLayout(context)
            val labels = q.choices.mapIndexed { i, c -> if (uniform) ('A' + i).toString() else c.label }
            choices(options, labels, q.choices.indexOfFirst { it.value == draft.manual[index] },
                q.title, descriptions = q.choices.map { it.label }) {
                draft.manual[index] = q.choices[it].value
                draft.manualEdited = true
                updateFooter()
            }
            val maxWidth = (context.resources.configuration.screenWidthDp - 32).coerceAtLeast(1) * 0.57f
            row.addView(options, dp(minOf(48 * labels.size, maxWidth.toInt())), WRAP_CONTENT)
            b.questions.addView(row, MATCH_PARENT, WRAP_CONTENT)
            divider()
        }
    }

    private fun autoSummary() {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(attr.colorPrimaryContainer, 22)
            setPadding(dp(20), dp(18), dp(20), dp(18))
            addView(label("每组随机一项 B，其余 A", 17, attr.colorOnPrimaryContainer))
            addView(label("教师和教材分别评分。默认保留已保存的评分和文字意见，未保存的草稿将舍弃。逐门核对后自动提交，提交后无法修改。",
                14, attr.colorOnPrimaryContainer).apply { setPadding(0, dp(8), 0, 0) })
        }
        b.questions.addView(box, MATCH_PARENT, WRAP_CONTENT)
        if (!form.canGenerate) message("本门课的评分选项有变化，请切换到手动评教。")
        form.courses.forEachIndexed { i, course ->
            b.questions.addView(label((i + 1).toString() + "    " + course.title, 15).apply {
                setPadding(dp(8), dp(14), dp(8), dp(14))
            })
            divider()
        }
    }

    private fun message(text: String) {
        b.questions.addView(label(text, 13, attr.colorOnSurfaceVariant).apply {
            setPadding(dp(4), dp(12), dp(4), dp(6))
        })
    }

    private fun divider() {
        b.questions.addView(View(context).apply {
            setBackgroundColor(color(attr.colorOutlineVariant))
            alpha = .48f
        }, MATCH_PARENT, maxOf(1, dp(1) / 2))
    }

    private fun choices(row: LinearLayout, labels: List<String>, current: Int, question: String,
                        tab: Boolean = false, descriptions: List<String> = labels, choose: (Int) -> Unit) {
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        fun update(selected: Int) {
            for (i in 0 until row.childCount) {
                val cell = row.getChildAt(i) as TextView
                val active = selected == i
                cell.isSelected = active
                val fill = if (active) attr.colorPrimary else attr.colorSurfaceContainer
                cell.setTextColor(color(if (active) attr.colorOnPrimary else attr.colorOnSurfaceVariant))
                val inset = if (tab) 3 else 2
                cell.background = RippleDrawable(ColorStateList.valueOf(Color.argb(35, 127, 127, 127)),
                    InsetDrawable(shape(fill, if (tab) 24 else 14), dp(inset), dp(if (tab) 4 else 6),
                        dp(inset), dp(if (tab) 4 else 6)), null)
            }
        }
        labels.forEachIndexed { index, value ->
            val cell = label(value, if (tab || value.length < 3) 14 else 13).apply {
                gravity = Gravity.CENTER
                minHeight = dp(48)
                setPadding(dp(3), dp(8), dp(3), dp(8))
                contentDescription = question + "，" + descriptions[index]
                isFocusable = true
                setOnClickListener {
                    update(index)
                    choose(index)
                }
            }
            row.addView(cell, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        update(current)
    }
}
