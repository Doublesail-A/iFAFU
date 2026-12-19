package cn.ifafu.ifafu.ui.comment

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.*
import cn.ifafu.ifafu.bean.bo.CommentItem
import cn.ifafu.ifafu.bean.bo.ZFApiEnum
import cn.ifafu.ifafu.bean.vo.Resource
import cn.ifafu.ifafu.constant.Constants
import cn.ifafu.ifafu.entity.User
import cn.ifafu.ifafu.repository.CommentRepository
import cn.ifafu.ifafu.service.common.ZfUrlProvider
import com.blankj.utilcode.util.SPUtils
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume

private fun <T> JSONArray.mapObjects(read: (JSONObject) -> T) =
    (0 until length()).map { read(getJSONObject(it)) }

internal fun JSONObject.toEvaluation(legacyCourses: List<Course>? = null, allDone: Boolean = false): EvaluationForm {
    val rows = getJSONArray("items").mapObjects { it }
    return EvaluationForm(
        legacyCourses ?: getJSONArray("courses").mapObjects { Course(it.getString("id"), it.getString("title")) },
        getString("current"),
        rows.map { row ->
            Criterion(row.getString("key"), row.getString("title"),
                row.getJSONArray("choices").mapObjects { Choice(it.getString("value"), it.getString("label")) })
        },
        rows.map { it.getString("value") }, if (isNull("note")) null else getString("note"),
        if (legacyCourses == null) getBoolean("ready") else allDone
    )
}

internal fun EvaluationForm.snapshot() = JSONObject().put("target", current)
    .put("beforeNote", note ?: JSONObject.NULL)
    .put("items", JSONArray(criteria.mapIndexed { i, q ->
        JSONObject().put("key", q.key).put("title", q.title).put("value", ratings[i])
            .put("choices", JSONArray(q.choices.map { JSONObject().put("label", it.label).put("value", it.value) }))
    }))

/** A private, non-interactive transport for the school's Web Forms postbacks. */
@SuppressLint("SetJavaScriptEnabled")
class EvaluationTransport internal constructor(
    private val web: WebView,
    private val index: String,
    private val main: String,
    private val repository: CommentRepository?,
    private val waiting: () -> Unit
) : EvaluationGateway {
    constructor(web: WebView, user: User, repository: CommentRepository, waiting: () -> Unit) :
        this(web, ZfUrlProvider.getUrl(ZFApiEnum.COMMENT, user), ZfUrlProvider.getUrl(ZFApiEnum.MAIN, user), repository, waiting) {
        check(user.school == User.FAFU && origin.authority == "jwgl.fafu.edu.cn" && account == user.account)
        val cookie = SPUtils.getInstance(Constants.SP_COOKIE).getString("cookie")
        if (cookie.isNotBlank()) CookieManager.getInstance().setCookie(index, cookie)
    }
    private val script = web.context.assets.open("evaluation.js").bufferedReader().use { it.readText() }
    private val origin = Uri.parse(index)
    private val account = origin.getQueryParameter("xh")
    private val legacyPath = origin.path?.substringBeforeLast('/') + "/xsjxpj2_2.aspx"
    private var entries = emptyList<CommentItem>()
    private val legacy get() = entries.isNotEmpty()
    private var expected = index
    private var loading: CompletableDeferred<Unit>? = null
    private var started = false
    private var command = ""
    private var alert = ""
    private var confirmed = false
    private var success = false
    private val saved = Regex("^(?:评价|评教|数据)?保存成功[！!。]*$")
    private val submitted = Regex("^(?:您|恭喜您)?(?:已|已经)?(?:评价数据提交成功|提交成功|评教成功|评价成功|完成评价|完成了评价|评价过|评价已提交|评教已提交)[！!。]*$")

    private fun trusted(url: String?): Boolean {
        if (url == null) return false
        val page = Uri.parse(url)
        val ref = Uri.parse(expected)
        return page.scheme == ref.scheme && page.authority == origin.authority && page.path == ref.path &&
            page.getQueryParameter("xh") == account &&
            (!legacy || listOf("zgh", "xkkh").all { page.getQueryParameter(it) == ref.getQueryParameter(it) })
    }

    init {
        web.settings.apply {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            cacheMode = WebSettings.LOAD_NO_CACHE
        }
        web.webViewClient = object : WebViewClient() {
            @Suppress("OVERRIDE_DEPRECATION")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
                if (trusted(url)) return false
                fail("登录状态已变化，请重新进入评教。")
                return true
            }
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                if (!trusted(url)) { fail("请重新登录教务系统。"); return }
                started = true
            }
            override fun onPageFinished(view: WebView, url: String) {
                if (started && url == view.url && trusted(url)) loading?.complete(Unit)
            }
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) fail("网络连接中断，请重新读取评教结果。")
            }
            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, error: WebResourceResponse) {
                if (request.isForMainFrame) fail("教务系统暂时无法访问，请稍后再试。")
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult): Boolean {
                val msg = message.trim()
                result.confirm()
                if (!trusted(url)) { fail("评教页面已变更。"); return true }
                when {
                    command == "submit" && started && submitted.matches(msg) -> {
                        success = true
                        loading?.complete(Unit)
                    }
                    command == "save" && legacy && started && submitted.matches(msg) -> loading?.complete(Unit)
                    command == "save" && saved.matches(msg) -> Unit
                    else -> fail(msg.take(140).ifEmpty { "教务系统未确认操作，请重新读取。" })
                }
                return true
            }
            override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult): Boolean {
                val allowed = when (command) {
                    "submit" -> "提交" in message || "完成评价" in message
                    "save" -> "保存" in message || (legacy && "提交" in message)
                    else -> false
                }
                if (allowed && !confirmed && trusted(url)) {
                    confirmed = true
                    result.confirm()
                } else {
                    result.cancel()
                    fail("教务系统要求额外确认，已停止操作。")
                }
                return true
            }
            override fun onJsPrompt(view: WebView, url: String, message: String,
                                    defaultValue: String?, result: JsPromptResult): Boolean {
                result.cancel()
                fail("教务系统要求额外输入，已停止操作。")
                return true
            }
        }
    }

    private fun fail(message: String) {
        alert = message
        loading?.completeExceptionally(IllegalStateException(message))
    }

    suspend fun open(items: List<CommentItem>): EvaluationForm {
        check(items.isNotEmpty()) { "暂无可评价的课程。" }
        if (items.first().formValue == null) {
            entries = items
            check(items.all { Uri.parse(it.commentFullUrl).path == legacyPath && trustedLegacy(it.commentFullUrl) })
            return openLegacy(items.firstOrNull { it.isDone != true } ?: items.first())
        }
        check(items.all { it.commentFullUrl == index } && trusted(index)) { "登录状态已变化，请重新进入。" }
        navigate("open") { web.loadUrl(index, mapOf("Referer" to main)) }
        val initial = js("read", JSONObject())
        val courseIds = initial.getJSONArray("courses").mapObjects { it.getString("id") }
        check(courseIds.isNotEmpty() && courseIds.toSet() == items.map { it.formValue }.toSet()) {
            "课程有变化，请重新读取。"
        }
        val form = if (initial.optString("current").isBlank()) {
            navigate("select") { js("select", JSONObject().put("target", courseIds.first())) }
            read()
        } else initial.toEvaluation()
        check(form.courses.map { it.id }.toSet() == courseIds.toSet()) { "课程有变化，请重新读取。" }
        return form
    }

    private fun trustedLegacy(url: String): Boolean {
        val page = Uri.parse(url)
        return page.scheme == Uri.parse(index).scheme && page.authority == origin.authority &&
            page.getQueryParameter("xh") == account && !page.getQueryParameter("xkkh").isNullOrEmpty()
    }

    private suspend fun openLegacy(entry: CommentItem): EvaluationForm {
        expected = entry.commentFullUrl
        navigate("open") { web.loadUrl(expected, mapOf("Referer" to index)) }
        return read()
    }

    private suspend fun read(): EvaluationForm {
        val result = js("read", JSONObject().put("target", expected))
        val courses = if (legacy) entries.map { Course(it.commentFullUrl, it.courseName + " · " + it.teacherName) } else null
        return result.toEvaluation(courses, entries.all { it.isDone == true })
    }

    override suspend fun select(form: EvaluationForm, target: String): EvaluationForm {
        if (legacy) return openLegacy(entries.first { it.commentFullUrl == target })
        navigate("select") { js("select", JSONObject().put("target", target)) }
        return read()
    }

    override suspend fun save(form: EvaluationForm, ratings: List<String>, note: String?): EvaluationForm {
        val data = form.snapshot().put("values", JSONArray(ratings)).put("note", note ?: JSONObject.NULL)
        var attempts = 0
        while (true) {
            var blocked = false
            navigate("save") {
                blocked = js("save", data).optBoolean("wait")
                if (blocked) loading?.complete(Unit) // timer active, no POST sent
            }
            if (!blocked) break
            check(++attempts <= 120) { "保存仍未开放，请稍后再试。" }
            waiting()
            delay(1000)
        }
        if (!legacy) return read()
        val result = checkNotNull(repository).getCommentList()
        check(result is Resource.Success) { "无法核对课程状态，请重新进入。" }
        check(result.data.map { it.commentFullUrl }.toSet() == entries.map { it.commentFullUrl }.toSet()) {
            "评教课程有变化，请重新读取。"
        }
        entries = result.data
        val savedEntry = entries.firstOrNull { it.commentFullUrl == form.current && it.isDone == true }
        check(savedEntry != null) { "教务系统未确认本门已保存。" }
        return openLegacy(savedEntry)
    }

    override suspend fun submit(form: EvaluationForm) {
        if (legacy) {
            check(entries.all { it.isDone == true } && checkNotNull(repository).commit(entries.map { it.commentFullUrl }.toSet()) is Resource.Success) { "未收到提交成功的确认。" }
            return
        }
        navigate("submit") { js("submit", form.snapshot()) }
        if (!success) {
            val result = evaluate("({message:(document.body.innerText || '').trim()})")
            check(submitted.matches(result.optString("message"))) { "未收到提交成功的确认，请重新读取，避免重复提交。" }
        }
    }

    private suspend fun navigate(action: String, dispatch: suspend () -> Unit) {
        check(loading == null)
        val pending = CompletableDeferred<Unit>()
        loading = pending
        started = false
        command = action
        confirmed = false
        success = false
        alert = ""
        try {
            withTimeout(35_000) {
                dispatch()
                pending.await()
                yield() // finish the WebView callback before reading or closing the document
                check(alert.isEmpty()) { alert }
            }
        } finally {
            loading = null
            command = ""
        }
    }

    private suspend fun js(action: String, data: JSONObject): JSONObject {
        check(trusted(web.url)) { "登录状态已变化，请重新进入。" }
        data.put("legacy", legacy)
        val result = evaluate("($script)('$action',$data)")
        check(!result.has("error")) { result.getString("error") }
        check(action == "read" || result.optBoolean("sent") || result.optBoolean("wait")) { "未能确认操作。" }
        return result
    }

    private suspend fun evaluate(expression: String): JSONObject = withTimeout(12_000) {
        val json = suspendCancellableCoroutine<String> { continuation ->
            web.evaluateJavascript(expression) { raw ->
                if (continuation.isActive) continuation.resume(raw ?: "null")
            }
        }
        check(alert.isEmpty()) { alert }
        JSONObject(json)
    }

    fun close() {
        loading?.cancel()
        web.stopLoading()
        web.webChromeClient = null
        web.webViewClient = WebViewClient()
        (web.parent as? android.view.ViewGroup)?.removeView(web)
        web.destroy()
    }
}
