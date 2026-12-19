package cn.ifafu.ifafu.ui.comment

import android.os.SystemClock
import cn.ifafu.ifafu.bean.bo.CommentItem
import cn.ifafu.ifafu.bean.bo.ZFApiEnum
import cn.ifafu.ifafu.bean.vo.Resource
import cn.ifafu.ifafu.entity.User
import cn.ifafu.ifafu.repository.CommentRepository
import cn.ifafu.ifafu.service.EvaluationStart
import cn.ifafu.ifafu.service.common.ZfUrlProvider
import kotlinx.coroutines.*
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.nio.charset.Charset

/** One authenticated HTTP client, from the initial GET through the final postback. */
class EvaluationTransport internal constructor(
    client: OkHttpClient,
    private val index: HttpUrl,
    private val repository: CommentRepository?,
    private val waiting: () -> Unit
) : EvaluationGateway {
    constructor(client: OkHttpClient, user: User, repository: CommentRepository, waiting: () -> Unit) :
        this(client, ZfUrlProvider.getUrl(ZFApiEnum.COMMENT, user).toHttpUrl(), repository, waiting) {
        check(user.school == User.FAFU && index.host == "jwgl.fafu.edu.cn" && index.queryParameter("xh") == user.account)
    }

    private val http = client.newBuilder().followRedirects(false).retryOnConnectionFailure(false).build()
    private var entries = emptyList<CommentItem>()
    private var active: EvaluationPage? = null
    private var saveAfter = 0L
    private val encoding = Charset.forName("GBK")

    suspend fun open(start: EvaluationStart): EvaluationForm {
        check(start.url.toHttpUrl() == index && start.items.isNotEmpty()) { "登录状态已变化，请重新进入。" }
        if (start.items.first().formValue == null) {
            entries = start.items
            return openLegacy(entries.firstOrNull { it.isDone != true } ?: entries.first())
        }
        val page = withContext(Dispatchers.Default) { EvaluationPage(index, start.html) }
        check(page.courses.map { it.id }.toSet() == start.items.map { it.formValue }.toSet()) {
            "课程列表有变化，请重新读取。"
        }
        if (page.current.isBlank()) {
            val target = page.courses.first().id
            val result = display(index, request(page.destination, index, page.changeCourse(target)))
            check(result.current == target) { "教务系统未切换到指定课程。" }
            return result
        }
        return activate(page)
    }

    private suspend fun activate(page: EvaluationPage): EvaluationForm {
        val form = withContext(Dispatchers.Default) { page.evaluation }
        saveAfter = SystemClock.elapsedRealtime() + page.waitSeconds * 1000L
        active = page
        return form
    }

    private suspend fun display(url: HttpUrl, html: String): EvaluationForm {
        val page = withContext(Dispatchers.Default) {
            val courses = entries.takeIf { it.isNotEmpty() }?.map {
                Course(it.commentFullUrl.toHttpUrl().toString(), it.courseName + " · " + it.teacherName)
            }
            EvaluationPage(url, html, courses, entries.all { it.isDone == true })
        }
        return activate(page)
    }

    private suspend fun openLegacy(entry: CommentItem): EvaluationForm {
        val url = entry.commentFullUrl.toHttpUrl()
        check(url.scheme == index.scheme && url.host == index.host && url.port == index.port &&
            url.encodedPath == index.encodedPath.substringBeforeLast('/') + "/xsjxpj2_2.aspx" &&
            url.queryParameter("xh") == index.queryParameter("xh") && !url.queryParameter("xkkh").isNullOrEmpty()) {
            "教师评价地址有变化，请重新读取。"
        }
        return display(url, request(url, index))
    }

    private fun checked(form: EvaluationForm): EvaluationPage {
        val page = active
        check(page != null && page.evaluation == form) { "表单已变化，请重新读取。" }
        return page
    }

    override suspend fun select(form: EvaluationForm, target: String): EvaluationForm {
        val page = checked(form)
        if (entries.isNotEmpty()) return openLegacy(entries.first { it.commentFullUrl.toHttpUrl().toString() == target })
        val html = request(page.destination, page.url, page.changeCourse(target))
        return display(page.destination, html)
    }

    override suspend fun save(form: EvaluationForm, ratings: List<String>, note: String?): EvaluationForm {
        val page = checked(form)
        val wait = saveAfter - SystemClock.elapsedRealtime()
        if (wait > 0L) {
            waiting()
            delay(wait)
        }
        val html = request(page.destination, page.url, page.save(ratings, note))
        val msg = EvaluationPage.responseMessage(html)
        if (entries.isEmpty()) {
            check(msg == null || msg.trimEnd('!', '！', '。').endsWith("保存成功")) { msg.orEmpty() }
            return display(page.destination, html)
        }
        check(msg == null || EvaluationPage.confirmed(html) || "保存成功" in msg) { msg.orEmpty() }
        val refreshed = checkNotNull(repository).openEvaluation()
        check(refreshed is Resource.Success) { "无法核对课程状态，请重新进入。" }
        val items = refreshed.data.items
        check(items.map { it.commentFullUrl }.toSet() == entries.map { it.commentFullUrl }.toSet()) {
            "课程列表有变化，请重新读取。"
        }
        entries = items
        val saved = entries.firstOrNull { it.commentFullUrl.toHttpUrl().toString() == form.current && it.isDone == true }
        check(saved != null) { "教务系统未确认本门已保存。" }
        return openLegacy(saved)
    }

    override suspend fun submit(form: EvaluationForm) {
        val page = checked(form)
        if (entries.isNotEmpty()) {
            val ids = entries.map { it.commentFullUrl }.toSet()
            check(entries.all { it.isDone == true } && checkNotNull(repository).commit(ids) is Resource.Success) {
                "未收到提交成功的确认。"
            }
        } else {
            val reply = request(page.destination, page.url, page.submit())
            check(EvaluationPage.confirmed(reply)) { "未收到提交成功的确认，请先重新读取。" }
        }
        active = null
    }

    private suspend fun request(url: HttpUrl, referer: HttpUrl, fields: Map<String, String>? = null): String {
        active = null
        return withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url).header("Referer", referer.toString())
            if (fields != null) {
                val post = FormBody.Builder(encoding)
                fields.forEach { (key, value) ->
                    val text = value.replace("\r\n", "\n").replace("\n", "\r\n")
                    check(encoding.newEncoder().canEncode(text)) { "教务系统不支持部分字符，请检查文字意见中的表情或特殊符号。" }
                    post.add(key, text)
                }
                request.post(post.build())
            }
            ensureActive()
            http.newCall(request.build()).execute().use { response ->
                check(!response.isRedirect && response.code != 401 && response.code != 403) {
                    "登录已过期，请重新读取评教表。"
                }
                check(response.isSuccessful) { "教务系统暂时不可用，请稍后再试。" }
                val body = response.body ?: error("教务系统未返回数据。")
                val html = String(body.bytes(), body.contentType()?.charset() ?: encoding)
                check(!html.contains("请重新登陆") && !html.contains("请登录")) { "登录已过期，请重新读取评教表。" }
                html
            }
        }
    }
}
