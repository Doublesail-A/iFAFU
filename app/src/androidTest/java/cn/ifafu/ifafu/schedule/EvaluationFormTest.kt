package cn.ifafu.ifafu.schedule

import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class EvaluationFormTest {
    @Test fun realWebViewUsesOnlySaveAndRespectsPageValidation() {
        val ins = InstrumentationRegistry.getInstrumentation()
        val ctx = ins.targetContext
        val ready = CountDownLatch(1)
        val script = ctx.assets.open("evaluation.js").bufferedReader().use { it.readText() }
        lateinit var web: WebView
        val html = """<html><head><meta charset="utf-8"></head><body>
            <form onsubmit="return false"><select name="pjkc" onchange="window.selected=this.value">
            <option value="a">A</option><option value="b">B</option></select>
            <table id="DataGrid1"><tr><td>课程组织</td><td>
            <select name="DataGrid1:_ctl2:JS1"><option value=""></option>
            <option value="优秀">优秀</option><option value="良好">良好</option></select></td></tr></table>
            <textarea name="pjxx">保留意见</textarea>
            <input type="submit" name="Button1" value=" 保  存 " onclick="window.saved=true;return false">
            <input type="submit" name="Button2" value="提交" onclick="window.finalized=true;return false" disabled>
            </form></body></html>"""
        ins.runOnMainSync {
            web = WebView(ctx)
            web.settings.javaScriptEnabled = true
            web.settings.blockNetworkLoads = true
            web.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) { ready.countDown() }
            }
            web.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
        }
        fun js(expression: String): JSONObject {
            val done = CountDownLatch(1)
            var answer = ""
            ins.runOnMainSync { web.evaluateJavascript(expression) { answer = it; done.countDown() } }
            assertTrue(done.await(5, TimeUnit.SECONDS))
            return JSONObject(answer)
        }
        try {
            assertTrue(ready.await(12, TimeUnit.SECONDS))
            val template = js("($script)('read',{})")
            assertEquals(2, template.getJSONArray("courses").length())
            template.put("target", "a")
            template.getJSONArray("values").put(0, "良好")
            val save = "($script)('save',$template)"
            assertTrue(js("document.forms[0].Button1.disabled=true; $save").getBoolean("wait"))
            assertTrue(js("document.forms[0].Button1.disabled=false; $save").getBoolean("sent"))
            val result = js("({saved:!!window.saved,finalized:!!window.finalized,notes:document.forms[0].pjxx.value})")
            assertTrue(result.getBoolean("saved"))
            assertFalse(result.getBoolean("finalized"))
            assertEquals("保留意见", result.getString("notes"))
            assertEquals("良好", js("($script)('read',{})").getJSONArray("values").getString(0))
            assertTrue(js("document.querySelector('#DataGrid1 select').value='优秀'; $save").has("error"))
            assertTrue(js("($script)('select',{target:'b'})").getBoolean("sent"))
            assertEquals("b", js("({course:window.selected})").getString("course"))
            assertTrue(js(save).has("error"))
        } finally { ins.runOnMainSync { web.destroy() } }
    }
}
