package cn.ifafu.ifafu.ui.comment

import android.os.Bundle
import android.webkit.WebView
import androidx.activity.addCallback
import androidx.activity.viewModels
import androidx.core.view.isVisible
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import cn.ifafu.ifafu.bean.vo.Resource
import cn.ifafu.ifafu.databinding.EvaluationActivityBinding
import cn.ifafu.ifafu.repository.CommentRepository
import cn.ifafu.ifafu.repository.UserRepository
import cn.ifafu.ifafu.ui.common.BaseActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.*
import javax.inject.Inject

class EvaluationDrafts : ViewModel() {
    var mode = EvaluationMode.SIMPLE
    var courseId: String? = null
    val courses = mutableMapOf<String, EvaluationDraft>()

    fun draft(form: EvaluationForm): EvaluationDraft {
        val old = courses[form.current]
        if (old != null && old.form == form) return old
        return EvaluationDraft(form).also { next ->
            if (old != null && old.form.copy(ready = form.ready, courses = form.courses) == form) {
                next.simple.indices.forEach { next.simple[it] = old.simple[it] }
                next.manual.indices.forEach { next.manual[it] = old.manual[it] }
                next.note = old.note
                next.manualEdited = old.manualEdited
                next.savedSimple = old.savedSimple
            }
            courses[form.current] = next
        }
    }
}

@AndroidEntryPoint
class EvaluationActivity : BaseActivity() {
    @Inject lateinit var users: UserRepository
    @Inject lateinit var repository: CommentRepository
    private lateinit var binding: EvaluationActivityBinding
    private lateinit var panel: EvaluationPanel
    private val drafts by viewModels<EvaluationDrafts>()
    private lateinit var draft: EvaluationDraft
    private var transport: EvaluationTransport? = null
    private lateinit var session: EvaluationSession
    private var task: Job? = null
    private var writing = false
    private var finalizing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = EvaluationActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setLightUiBar()
        panel = EvaluationPanel(binding)
        panel.onMode = { mode ->
            drafts.mode = mode
            panel.render(draft, mode)
        }
        binding.toolbar.setNavigationOnClickListener { leave() }
        onBackPressedDispatcher.addCallback(this) { leave() }
        binding.course.setOnClickListener { pickCourse() }
        binding.action.setOnClickListener {
            if (panel.mode == EvaluationMode.AUTO) confirmAuto() else save()
        }
        binding.preview.setOnClickListener { preview() }
        binding.finishAll.setOnClickListener { confirmSubmit() }
        open()
    }

    private fun open() {
        runOperation("正在读取课程…") {
            val response = repository.getCommentList()
            if (response !is Resource.Success) {
                error((response as? Resource.Failure)?.message ?: "暂时无法读取评教表。")
            }
            val user = users.getUser() ?: error("请先登录。")
            // Never attach the school's document to the view hierarchy.
            val channel = EvaluationTransport(WebView(this@EvaluationActivity), user, repository) {
                binding.status.text = "正在等待教务系统开放保存…"
            }
            transport = channel
            session = EvaluationSession(channel)
            val first = channel.open(response.data)
            val target = drafts.courseId?.takeIf { id -> first.courses.any { it.id == id } }
            display(if (target != null) session.select(first, target) else first)
        }
    }

    private fun display(form: EvaluationForm) {
        drafts.courseId = form.current
        draft = drafts.draft(form)
        panel.render(draft, drafts.mode)
    }

    private fun pickCourse() {
        val form = draft.form
        val options = form.courses.map { c ->
            val d = drafts.courses[c.id]
            c.title + when {
                d?.edited == true -> "  ·  草稿"
                d?.form?.complete == true -> "  ·  已保存"
                else -> ""
            }
        }.toTypedArray()
        MaterialAlertDialogBuilder(this).setTitle("切换课程")
            .setSingleChoiceItems(options, form.courses.indexOf(form.course)) { dialog, index ->
                dialog.dismiss()
                val id = form.courses[index].id
                if (form.current != id) runOperation("正在切换课程…") { display(session.select(form, id)) }
            }.setNegativeButton("取消", null).show()
    }

    private fun preview() {
        val form = draft.form
        val generated = draft.grades(EvaluationMode.SIMPLE)
        val ratings = generated ?: form.ratings
        val lines = form.criteria.mapIndexed { i, row ->
            val index = row.choices.indexOfFirst { it.value == ratings[i] }
            val grade = if (index >= 0) ('A' + index) + " · " + row.choices[index].label else "未评"
            (i + 1).toString() + ". " + row.title + "\n" + grade
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(if (generated != null) "本门评分预览" else "教务系统已保存的评分")
            .setMessage(lines.joinToString("\n\n")).setPositiveButton("关闭", null)
            .apply {
                if (generated != null) setNeutralButton("转为手动调整") { _, _ ->
                    draft.applyGenerated(generated)
                    drafts.mode = EvaluationMode.MANUAL
                    panel.render(draft, drafts.mode)
                }
            }.show()
    }

    private fun save() {
        val form = draft.form
        val ratings = draft.grades(panel.mode) ?: return
        if (form.criteria.indices.all { form.criteria[it].choices.first().value == ratings[it] }) {
            showToast("教务系统不接受全 A，请核对评分")
            return
        }
        if (panel.mode == EvaluationMode.SIMPLE && draft.manualEdited && draft.manual != ratings) {
            MaterialAlertDialogBuilder(this).setTitle("使用简易评分？")
                .setMessage("这门课还有手动修改过的选项。保存简易评分会替换这些选择。")
                .setNegativeButton("取消", null).setPositiveButton("使用简易评分") { _, _ -> saveRatings(form, ratings) }.show()
        } else saveRatings(form, ratings)
    }

    private fun saveRatings(form: EvaluationForm, ratings: List<String>) {
        runOperation("正在保存「" + form.course.title + "」…", write = true) {
            val saved = session.save(form, ratings, draft.note)
            val copy = EvaluationDraft(saved)
            if (panel.mode == EvaluationMode.SIMPLE) {
                copy.savedSimple = draft.simple.toList()
                draft.simple.indices.forEach { copy.simple[it] = draft.simple[it] }
            }
            drafts.courses[saved.current] = copy
            if (saved.ready) {
                display(saved)
                showToast("已保存，可在右上角提交全部课程")
            } else {
                val options = saved.courses
                val index = options.indexOf(saved.course)
                val next = (options.drop(index + 1) + options.take(index)).firstOrNull {
                    drafts.courses[it.id]?.form?.complete != true || drafts.courses[it.id]?.edited == true
                }
                display(if (next != null) session.select(saved, next.id) else saved)
                showToast("本门评分已保存")
            }
        }
    }

    private fun confirmAuto() {
        val form = draft.form
        MaterialAlertDialogBuilder(this).setTitle("一键评教并提交？")
            .setMessage("将替换全部 " + form.courses.size + " 门课的评分，每门随机一项 B，其余 A。保留已保存的文字意见，未保存的草稿将舍弃。提交后无法修改。")
            .setNegativeButton("取消", null).setPositiveButton("开始并提交") { _, _ ->
                runOperation("正在准备评教…", write = true, auto = true) {
                    drafts.courses.clear()
                    session.automatic(form) { count, course ->
                        finalizing = course == null
                        binding.stateAction.isVisible = !finalizing
                        binding.status.text = if (course == null) "已核对全部课程，正在提交…" else
                            course.title + "\n已核对 " + count + " / " + form.courses.size + " 门"
                    }
                    complete()
                }
            }.show()
    }

    private fun confirmSubmit() {
        val pending = drafts.courses.values.filter { it.edited }
        if (pending.isNotEmpty()) {
            MaterialAlertDialogBuilder(this).setTitle("还有未保存的选择")
                .setMessage("以下课程仍有草稿。提交时只会使用教务系统已保存的评分。\n\n" +
                    pending.joinToString("\n") { it.form.course.title })
                .setNegativeButton("返回检查", null).setPositiveButton("仅提交已保存的评分") { _, _ -> submit() }.show()
        } else {
            MaterialAlertDialogBuilder(this).setTitle("提交全部课程？")
                .setMessage("共 " + draft.form.courses.size + " 门课，提交后无法更改。")
                .setNegativeButton("取消", null).setPositiveButton("确认提交") { _, _ -> submit() }.show()
        }
    }

    private fun submit() {
        runOperation("正在提交全部课程…", write = true) {
            finalizing = true
            session.submit(draft.form)
            complete()
        }
    }

    private fun complete() {
        drafts.courses.clear()
        state("全部课程已提交", "完成") { finish() }
        disconnect()
    }

    private fun runOperation(message: String, write: Boolean = false, auto: Boolean = false, block: suspend () -> Unit) {
        if (task?.isActive == true) return
        writing = write
        state(message, if (auto) "停止" else null, busy = true) { interrupt() }
        task = lifecycleScope.launch {
            try {
                block()
            } catch (e: TimeoutCancellationException) {
                failure("教务系统响应超时，请重新读取并核对。")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val reason = (e as? IllegalStateException)?.message?.takeUnless { it == "Check failed." }
                failure(reason ?: "未能读取评教结果，请检查网络或重新登录。")
            } finally {
                writing = false
                finalizing = false
            }
        }
    }

    private fun state(message: String, button: String?, busy: Boolean = false, click: () -> Unit) = with(binding) {
        content.isVisible = false
        finishAll.isVisible = false
        state.isVisible = true
        status.text = message
        spinner.isVisible = busy
        stateAction.isVisible = button != null
        stateAction.text = button
        stateAction.setOnClickListener { click() }
    }

    private fun failure(reason: String) {
        disconnect()
        val message = if (finalizing) "未能确认提交结果，请先重新读取。\n" + reason else reason
        state(message, "重新读取") { open() }
    }

    private fun interrupt() {
        task?.cancel()
        failure("已停止。已发出的请求可能已保存，请重新读取。")
    }

    private fun disconnect() {
        transport?.close()
        transport = null
    }

    private fun leave() {
        when {
            finalizing -> showToast("正在等待提交结果")
            writing -> interrupt()
            drafts.courses.values.any { it.edited } ->
                MaterialAlertDialogBuilder(this).setTitle("放弃未保存的选择？")
                    .setMessage("离开后，已保存到教务系统的评分仍会保留。")
                    .setNegativeButton("继续填写", null).setPositiveButton("放弃并退出") { _, _ -> finish() }.show()
            else -> finish()
        }
    }

    override fun onStop() {
        if (writing && !finalizing) interrupt()
        super.onStop()
    }

    override fun onDestroy() {
        task?.cancel()
        disconnect()
        super.onDestroy()
    }
}
