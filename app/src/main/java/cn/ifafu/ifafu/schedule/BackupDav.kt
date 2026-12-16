package cn.ifafu.ifafu.schedule

import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

/** No shared school cookies, HTTP redirects, or remote-provided download URLs. */
class BackupDav(directory: String, user: String, password: String) {
    private val root = directory.trim().trimEnd('/').plus("/").toHttpUrl().also {
        require(it.isHttps && it.username.isEmpty() && it.password.isEmpty() && it.query == null && it.fragment == null)
        require(user.isNotBlank() && ':' !in user && password.isNotEmpty())
    }
    private val auth = Credentials.basic(user.trim(), password, Charsets.UTF_8)
    private fun request(file: String? = null): Request.Builder {
        require(file == null || filename.matches(file))
        return Request.Builder().url(if (file == null) root else root.newBuilder().addPathSegment(file).build())
            .header("Authorization", auth)
    }

    private fun run(builder: Request.Builder, read: Boolean): String =
        client.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException(when (response.code) {
                401, 403 -> "请检查 WebDAV 用户名、应用密码和读写权限"
                404, 409 -> "目录或备份不存在，请先在 WebDAV 创建目录"
                in 300..399 -> "请填写重定向后的 HTTPS 目录地址"
                else -> "WebDAV 请求失败（HTTP " + response.code + "）"
            })
            if (read) BackupJson.read(response.body?.byteStream() ?: throw IOException()) else ""
        }

    fun upload(json: String): String {
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT))
        val name = "ifafu-" + stamp + "-" + UUID.randomUUID().toString().take(8) + ".json"
        run(request(name).header("If-None-Match", "*").put(json.toRequestBody("application/json; charset=utf-8".toMediaType())), false)
        return name
    }

    fun list(): List<String> {
        val body = """<?xml version="1.0"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>"""
        return parseList(run(request().header("Depth", "1").method("PROPFIND",
            body.toRequestBody("application/xml; charset=utf-8".toMediaType())), true))
    }

    fun download(name: String) = run(request(name).get(), true)

    companion object {
        private val client by lazy { OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .callTimeout(45, TimeUnit.SECONDS).build() }
        private val filename = Regex("ifafu-[0-9]{8}-[0-9]{6}-[a-f0-9]{8}[.]json")
        fun parseList(xml: String): List<String> {
            val elements = Jsoup.parse(xml, "", Parser.xmlParser()).getAllElements().toList()
            require(elements.any { it.tagName().substringAfterLast(':') == "multistatus" })
            return elements.filter { it.tagName().substringAfterLast(':') == "href" }
                .map { it.text().substringAfterLast('/') }.filter { filename.matches(it) }.distinct().sortedDescending()
        }
    }
}
