package cn.ifafu.ifafu.schedule

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import cn.ifafu.ifafu.service.EvaluationStart
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.ifafu.ifafu.bean.bo.CommentItem
import cn.ifafu.ifafu.ui.comment.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.net.URLDecoder
import kotlin.concurrent.thread

/** Isolated Web Forms simulation. Binds to loopback on the test device only. */
@RunWith(AndroidJUnit4::class)
class EvaluationPostbackTest {
    private val saved = linkedMapOf<String, List<String>>()
    private var submits = 0
    private var token = 0
    private val ids = listOf("math", "biology", "chemistry")
    private val labels = listOf("优秀", "良好", "中等", "合格", "不合格")

    private fun keys(id: String): List<String> {
        val teachers = if (id == "math") 17 else 12
        return List(teachers) { "DataGrid1:_ctl" + (it + 2) + ":JS1" } +
            if (id == "biology") List(3) { "book:_ctl" + (it + 2) + ":score" } else emptyList()
    }

    private fun reply(params: Map<String, String>): String {
        val id = params["pjkc"] ?: ids.first()
        if (params.isNotEmpty()) {
            check(params["__VIEWSTATE"] == token.toString())
            check(params["pjxx"] == "文字意见")
        }
        if ("Button2" in params) {
            check(saved.size == ids.size)
            submits++
            return "<html><body><script>alert('完成评价！')</script></body></html>"
        }
        val saving = "Button1" in params
        if (saving) {
            check(id !in saved)
            val values = keys(id).map { params.getValue(it) }
            if (values.any { it.isBlank() }) return "<script>alert('当前<评教材>的指标，请全部评完！')</script>"
            val sections = if (id == "biology") listOf(values.take(12), values.drop(12)) else listOf(values)
            if (sections.any { it.distinct().size < 2 }) {
                return "<script>alert('当前<评教材>的评分全部相同，请重新评价！')</script>"
            }
            saved[id] = values
        }
        token++
        val active = if (saving) ids[(ids.indexOf(id) + 1) % ids.size] else id
        val options = ids.joinToString("") { option ->
            val selected = if (option == active) " selected" else ""
            "<option value='$option'$selected>$option</option>"
        }
        fun row(i: Int): String {
            val choices = labels.joinToString("") { value ->
                val selected = if (saved[active]?.get(i) == value) " selected" else ""
                "<option value='$value'$selected>$value</option>"
            }
            return "<tr><td>问题 $i</td><td><select name='" + keys(active)[i] +
                "'><option value=''></option>$choices</select></td></tr>"
        }
        val indices = keys(active).indices
        val rows = indices.filter { keys(active)[it].startsWith("DataGrid1:") }.joinToString("") { row(it) }
        val books = if (active == "biology") "<h2>评教材</h2><table id='books'>" +
            indices.toList().takeLast(3).joinToString("") { row(it) } + "</table>" else ""
        val enabled = if (saved.size == ids.size) "" else " disabled"
        val msg = if (saving) "<script>alert('保存成功！')</script>" else ""
        return """<!DOCTYPE html><html><body>$msg<form method="post" action="/course?xh=test">
            <input type="hidden" name="__VIEWSTATE" value="$token">
            <select name="pjkc" onchange="this.form.submit()">$options</select>
            <table id="DataGrid1">$rows</table>$books<textarea name="pjxx">文字意见</textarea>
            <input type="submit" name="Button1" value=" 保 存 ">
            <input type="submit" name="Button2" value="提交" onclick="return confirm('确定提交？')"$enabled>
            </form></body></html>"""
    }

    @Test(timeout = 60000) fun automaticPostsFreshStateAfterRedirectAndCompletesOnlyOnce() {
        val initial = reply(emptyMap())
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val url = "http://127.0.0.1:" + server.localPort + "/course?xh=test"
        var failure: Throwable? = null
        val worker = thread(isDaemon = true) {
            try {
                while (!server.isClosed) server.accept().use { socket ->
                    socket.soTimeout = 6000
                    val reader = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
                    val line = reader.readLine() ?: return@use
                    var count = 0
                    while (true) {
                        val header = reader.readLine() ?: return@use
                        if (header.isEmpty()) break
                        if (header.startsWith("Content-Length:", true)) count = header.substringAfter(':').trim().toInt()
                    }
                    val input = CharArray(count) { reader.read().toChar() }.concatToString()
                    val params = input.split('&').filter { '=' in it }.associate {
                        URLDecoder.decode(it.substringBefore('='), "GBK") to URLDecoder.decode(it.substringAfter('='), "GBK")
                    }
                    check(line.startsWith("POST /course?"))
                    if ("Button1" !in params && "Button2" !in params) check(params["__EVENTTARGET"] == "pjkc")
                    val content = reply(params)
                    val body = content.toByteArray()
                    val headers = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n" +
                        "Content-Length: " + body.size + "\r\nConnection: close\r\n\r\n"
                    socket.getOutputStream().apply { write(headers.toByteArray()); write(body); flush() }
                }
            } catch (e: Throwable) {
                if (!server.isClosed || e !is SocketException) failure = e
            }
        }
        try {
            runBlocking(Dispatchers.Main) {
                val gateway = EvaluationTransport(OkHttpClient(), url.toHttpUrl(), null) {}
                val items = ids.map { CommentItem(it, commentFullUrl = url, formValue = it) }
                val f = gateway.open(EvaluationStart(url, initial, items))
                assertEquals(1, token)
                EvaluationSession(gateway).automatic(f) { _, _ -> }
            }
        } finally {
            server.close()
            worker.join(1000)
            failure?.let { throw it }
        }
        assertEquals(1, submits)
        assertEquals(ids, saved.keys.toList())
        assertEquals(listOf(17, 15, 12), saved.values.map { it.size })
        saved.forEach { (id, grades) ->
            val sections = if (id == "biology") listOf(grades.take(12), grades.drop(12)) else listOf(grades)
            sections.forEach { group ->
                assertEquals(group.size - 1, group.count { it == "优秀" })
                assertEquals(1, group.count { it == "良好" })
            }
        }
    }
}
