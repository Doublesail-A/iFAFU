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

class CommentService @Inject constructor(
    private val zfHttpClient: ZFHttpClient,
) {

    suspend fun getCommentList(user: User): IFResponse<List<CommentItem>> {
        val mapper = CommentListMapperProvider.get(user.school)
        return zfHttpClient.ensureLogin(user) {
            val baseUrl = ZfUrlProvider.getUrl(ZFApiEnum.BASE, user)
            val commentListUrl = ZfUrlProvider.getUrl(ZFApiEnum.COMMENT, user)
            val refererUrl = ZfUrlProvider.getUrl(ZFApiEnum.MAIN, user)
            val response = zfHttpClient.get(commentListUrl, refererUrl)
            zfHttpClient.responseToHtml(response, checkLogin = true, checkAlert = false) { html ->
                mapper.map(html).apply {
                    // 将Url补充为完整地址
                    peekData {
                        it.map { item ->
                            item.commentFullUrl = if (item.formValue != null) commentListUrl else baseUrl + item.commentFullUrl
                        }
                    }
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
            zfHttpClient.responseToHtml(response, checkAlert = false) { html ->
                mapper.map(html)
            }
        }
    }
}