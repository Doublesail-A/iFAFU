package cn.ifafu.ifafu.service

import cn.ifafu.ifafu.bean.bo.CommentItem
import cn.ifafu.ifafu.bean.bo.ZFApiEnum
import cn.ifafu.ifafu.bean.dto.IFResponse
import cn.ifafu.ifafu.entity.User
import cn.ifafu.ifafu.service.common.ZFHttpClient
import cn.ifafu.ifafu.service.common.ZfUrlProvider
import cn.ifafu.ifafu.service.mapper.CommentCommitMapperProvider
import cn.ifafu.ifafu.service.mapper.CommentListMapperProvider
import javax.inject.Inject

class EvaluationStart(val url: String, val html: String, val items: List<CommentItem>)

class CommentService @Inject constructor(
    private val zfHttpClient: ZFHttpClient,
) {

    suspend fun openEvaluation(user: User): IFResponse<EvaluationStart> {
        val mapper = CommentListMapperProvider.get(user.school)
        return zfHttpClient.ensureLogin(user) {
            val baseUrl = ZfUrlProvider.getUrl(ZFApiEnum.BASE, user)
            val commentListUrl = ZfUrlProvider.getUrl(ZFApiEnum.COMMENT, user)
            val refererUrl = ZfUrlProvider.getUrl(ZFApiEnum.MAIN, user)
            zfHttpClient.get(commentListUrl, refererUrl).use { response ->
                if (response.code == 401 || response.code == 403) return@use IFResponse.noAuth()
                if (!response.isSuccessful) return@use IFResponse.failure("暂时无法读取评教表，请稍后重试。")
                zfHttpClient.responseToHtml(response, checkLogin = true, checkAlert = false) { html ->
                    val mapped = mapper.map(html)
                    val items = mapped.data ?: return@responseToHtml IFResponse.failure(mapped.code, mapped.message)
                    items.forEach { item ->
                        item.commentFullUrl = if (item.formValue != null) commentListUrl else baseUrl + item.commentFullUrl
                    }
                    IFResponse.success(EvaluationStart(commentListUrl, html, items))
                }
            }
        }
    }

    suspend fun commit(user: User, expected: Set<String>): IFResponse<Unit> {
        val mapper = CommentCommitMapperProvider.get(user.school)
        val commentListUrl = ZfUrlProvider.getUrl(ZFApiEnum.COMMENT, user)
        val refererUrl = ZfUrlProvider.getUrl(ZFApiEnum.MAIN, user)
        return zfHttpClient.needParams(commentListUrl, refererUrl, true) { html, hiddenParams ->
            val list = CommentListMapperProvider.get(user.school).map(html).data
            val base = ZfUrlProvider.getUrl(ZFApiEnum.BASE, user)
            val button = org.jsoup.Jsoup.parse(html).selectFirst("form input[name=btn_tj]:not([disabled])")
            if (list.isNullOrEmpty() || button == null || list.any { it.isDone != true } ||
                list.map { base + it.commentFullUrl }.toSet() != expected) {
                return@needParams IFResponse.failure("请重新核对全部课程的保存状态。")
            }
            val param = hiddenParams.toMutableMap()
            param["btn_tj"] = button.attr("value")
            val response = zfHttpClient.post(
                url = commentListUrl,
                referer = commentListUrl,
                map = param
            )
            zfHttpClient.responseToHtml(response, checkAlert = false) { reply ->
                mapper.map(reply)
            }
        }
    }
}