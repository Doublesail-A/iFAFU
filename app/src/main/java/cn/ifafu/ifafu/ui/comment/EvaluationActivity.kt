package cn.ifafu.ifafu.ui.comment

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.webkit.*
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import cn.ifafu.ifafu.bean.bo.ZFApiEnum
import cn.ifafu.ifafu.constant.Constants
import cn.ifafu.ifafu.databinding.EvaluationActivityBinding
import cn.ifafu.ifafu.repository.UserRepository
import cn.ifafu.ifafu.service.common.ZfUrlProvider
import cn.ifafu.ifafu.ui.common.BaseActivity
import com.blankj.utilcode.util.SPUtils
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject

/** ASP.NET owns the form and final submit. Each save must be read back before the next. */
@AndroidEntryPoint
class EvaluationActivity : BaseActivity() {
    @Inject lateinit var users: UserRepository
    private lateinit var binding: EvaluationActivityBinding
    private var pageUrl = ""
    private var generation = 0
    private var pageId = 0
    private val script by lazy { assets.open("evaluation.js").bufferedReader().use { it.readText() } }
    private val pending = ArrayDeque<String>()
    private var template: JSONObject? = null
    private var verifying = false
    private var requested: String? = null
    private var saved = 0
    private var skipped = 0
    private var waiting = 0
    private var timeout: Runnable? = null
    private val running get() = template != null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = EvaluationActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setLightUiBar()
        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.action.setOnClickListener {
            if (running) stop("已停止，请在下拉列表中核对已保存的课程。")
            else evaluate("read") { state -> confirm(state) }
        }
        with(binding.page.settings) {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
        }
        binding.page.webChromeClient = object : WebChromeClient() {
            override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult): Boolean {
                if (running && message.trim().trimEnd('！', '!', '。') == "保存成功") {
                    result.confirm()
                    return true
                }
                if (running) stop("教务系统有提示，已暂停批量操作。")
                return false
            }
            override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult): Boolean {
                if (running) stop("请先处理教务系统的确认提示。")
                return false
            }
        }
        binding.page.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                pageId++
                binding.progress.isVisible = true
                if (!running) binding.action.isEnabled = false
            }
            override fun onPageFinished(view: WebView, url: String) {
                if (url != view.url) return
                binding.progress.isVisible = false
                if (!trusted(url)) {
                    stop("登录状态已变更，请返回并重新进入评教。")
                    binding.action.isEnabled = false
                    return
                }
                evaluate("read") { state ->
                    if (running) advance(state)
                    else {
                        binding.action.isEnabled = !state.optBoolean("ready")
                        binding.status.text = if (state.optBoolean("ready")) "请核对各门评分，再在上方教务页面提交。"
                            else "先在上方填好一门课的各项评分，再将评分应用到其他空白课程。文字意见仅限本门。"
                    }
                }
            }
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) stop("加载失败，请检查网络后重新进入评教。")
            }
        }
        lifecycleScope.launch {
            val user = users.getUser() ?: run { finish(); return@launch }
            pageUrl = ZfUrlProvider.getUrl(ZFApiEnum.COMMENT, user)
            if (pageUrl != intent.getStringExtra("page") || !trusted(pageUrl)) {
                showToast("登录状态已变更，请重新进入评教")
                finish()
                return@launch
            }
            val cookie = SPUtils.getInstance(Constants.SP_COOKIE).getString("cookie")
            if (cookie.isNotBlank()) CookieManager.getInstance().setCookie(pageUrl, cookie)
            binding.page.loadUrl(pageUrl, mapOf("Referer" to ZfUrlProvider.getUrl(ZFApiEnum.MAIN, user)))
        }
    }

    private fun trusted(url: String?): Boolean {
        if (url == null || pageUrl.isEmpty()) return false
        val page = Uri.parse(url)
        val expected = Uri.parse(pageUrl)
        return page.scheme == expected.scheme && page.authority == "jwgl.fafu.edu.cn" &&
            page.path == expected.path && page.getQueryParameter("xh") == expected.getQueryParameter("xh")
    }

    private fun evaluate(command: String, payload: JSONObject = JSONObject(), done: (JSONObject) -> Unit) {
        val runId = generation
        val current = pageId
        if (!trusted(binding.page.url)) { stop("请重新进入评教页面"); return }
        binding.page.evaluateJavascript("($script)('$command',$payload)") { raw ->
            if (runId != generation || current != pageId || isDestroyed || isFinishing) return@evaluateJavascript
            val state = runCatching { JSONObject(raw) }.getOrNull()
            when {
                state == null -> stop("未能读取教务页面，请手动核对。")
                state.has("error") -> stop(state.getString("error"))
                else -> done(state)
            }
        }
    }

    private fun confirm(state: JSONObject) {
        val ratings = state.getJSONArray("values").strings()
        val courses = state.getJSONArray("courses").strings().distinct()
        val current = state.getString("current")
        if (ratings.isEmpty() || ratings.any { it.isBlank() } || current !in courses) {
            showToast("请先完整填写当前课程的每项评分")
            return
        }
        MaterialAlertDialogBuilder(this).setTitle("按本页评分逐门保存？")
            .setMessage("共 " + courses.size + " 门。将保存当前课程，再依次填写其他空白课程。已有评分的课程会跳过。请确认这组评分符合你的实际体验。最终提交由你在教务页面完成。")
            .setNegativeButton("取消", null).setPositiveButton("逐门保存") { _, _ ->
                generation++
                saved = 0
                skipped = 0
                pending.clear()
                pending.addLast(current)
                pending.addAll(courses - current)
                template = state
                binding.action.text = "停止"
                binding.page.setOnTouchListener { _, _ -> true }
                advance(state)
            }.show()
    }

    private fun advance(state: JSONObject) {
        cancelTimeout()
        val selected = state.getString("current")
        if (requested != null && selected != requested) {
            stop("教务系统未切换到指定课程，请手动核对。")
            return
        }
        requested = null
        val source = template ?: return
        if (pending.isEmpty()) return complete()
        val target = pending.first()
        if (selected != target) {
            requested = target
            post("select", JSONObject().put("target", target))
            return
        }
        val ratings = state.getJSONArray("values").strings()
        if (verifying) {
            if (ratings != source.getJSONArray("values").strings() ||
                state.getJSONArray("fields").strings() != source.getJSONArray("fields").strings()) {
                stop("未确认本门评分已保存，请在教务页面核对。")
                return
            }
            verifying = false
            saved++
        } else if (saved > 0 && ratings.any { it.isNotBlank() }) {
            skipped++
        } else {
            val payload = JSONObject().put("target", target).put("fields", source.getJSONArray("fields"))
                .put("values", source.getJSONArray("values"))
            verifying = true
            post("save", payload)
            return
        }
        waiting = 0
        pending.removeFirst()
        if (pending.isEmpty()) complete() else advance(state)
    }

    private fun post(command: String, payload: JSONObject) {
        binding.status.text = "已核对 " + saved + " 门，跳过 " + skipped + " 门，剩余 " + pending.size + " 门"
        arm(30_000L) { stop("教务响应超时，已停止。请先检查保存结果。") }
        evaluate(command, payload) { response ->
            if (response.optBoolean("wait")) {
                if (++waiting > 120) { stop("保存按钮暂不可用，请在教务页面核对。"); return@evaluate }
                binding.status.text = "等待教务系统开放保存…"
                arm(1000L) { post(command, payload) }
            }
        }
    }

    private fun complete() {
        stop("已核对保存 " + saved + " 门，跳过 " + skipped + " 门。请在上方核对并手动提交。")
        binding.action.isEnabled = skipped > 0
    }
    private fun cancelTimeout() {
        timeout?.let { binding.page.removeCallbacks(it) }
        timeout = null
    }
    private fun arm(ms: Long, action: () -> Unit) {
        cancelTimeout()
        timeout = Runnable(action).also { binding.page.postDelayed(it, ms) }
    }
    private fun stop(message: String) {
        generation++
        cancelTimeout()
        template = null
        verifying = false
        requested = null
        waiting = 0
        binding.page.setOnTouchListener(null)
        binding.progress.isVisible = false
        binding.status.text = message
        binding.action.text = "用本页评分一键评教"
    }

    override fun onStop() {
        if (running) stop("已停止，请核对当前保存进度。")
        super.onStop()
    }

    override fun onDestroy() {
        generation++
        cancelTimeout()
        binding.page.stopLoading()
        binding.page.webViewClient = WebViewClient()
        binding.page.webChromeClient = null
        (binding.page.parent as? android.view.ViewGroup)?.removeView(binding.page)
        binding.page.destroy()
        super.onDestroy()
    }

    private fun JSONArray.strings() = (0 until length()).map { getString(it) }
}
