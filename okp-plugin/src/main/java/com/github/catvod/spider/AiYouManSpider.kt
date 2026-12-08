package com.github.catvod.spider

import android.util.Log
import com.github.catvod.bean.ChapterData
import com.github.catvod.bean.ChapterList
import com.github.catvod.bean.CommicChapter
import com.github.catvod.bean.Result
import com.google.gson.JsonParser

/**
 * 爱优漫吧（m.iyouman.com，productname=aym）专用解析器。
 *
 * 站点是 JSON 接口，规则引擎那套 `@put/@get` + `{{$.x}}` 在这套数据上取不到值：
 *   GET /api/getcomicinfo_body/?comic_id={id}&productname=aym&platformname=wap
 *       → data.comic_name / data.cover_list[0] / data.comic_chapter[*]
 *          每章：chapter_name、chapter_id、chapter_newid
 *         （注意：数组是"最新在前"，这里反转成正序）
 *   GET /api/getchapterinfov2?product_id=4&productname=aym&platformname=wap
 *        &comic_id={id}&chapter_newid={newid}&isWebp=1&quality=low
 *       → data.current_chapter.chapter_img_list = [ 带 auth_key 的完整图片地址 ]（明文，不用解密）
 *
 * 和神漫画（kanman）是同一家的 v2 接口，只是 product_id/productname 不同。
 */
class AiYouManSpider : JsonRuleSpider() {

    override fun init(context: android.content.Context) {
        super.init(context)
        Log.i(TAG, "[build] AiYouManSpider v1 (aym v2 api)")
    }

    // ------------------------------------------------------------------ 详情

    override fun detailContent(ids: List<String>): String {
        val raw = ids.firstOrNull().orEmpty()
        val sep = raw.indexOf("@@")
        val key = if (sep > 0) raw.substring(0, sep) else ""
        val pageUrl = if (sep > 0) raw.substring(sep + 2) else raw
        val comicId = Regex("[?&]comic_id=(\\d+)").find(pageUrl)?.groupValues?.get(1)
            ?: Regex("/comic/(\\d+)").find(pageUrl)?.groupValues?.get(1)
        Log.i(TAG, "[detail] $pageUrl comic_id=$comicId")
        if (comicId == null) return Result.error("没取到 comic_id")

        return try {
            val body = net("$API/getcomicinfo_body/?comic_id=$comicId&productname=aym&platformname=wap")
                ?: return Result.error("详情接口失败")
            val data = JsonParser.parseString(body).asJsonObject.getAsJsonObject("data")
            val name = data.get("comic_name")?.asString.orEmpty()
            val covers = data.getAsJsonArray("cover_list")
            val cover = covers?.firstOrNull()?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
            val arr = data.getAsJsonArray("comic_chapter") ?: return Result.error("没有章节字段")

            val chapters = arr.map { it.asJsonObject }.mapNotNull { o ->
                val newId = o.get("chapter_newid")?.asString ?: return@mapNotNull null
                val title = o.get("chapter_name")?.asString ?: return@mapNotNull null
                title to newId
            }
            if (chapters.isEmpty()) return Result.error("未找到章节")
            // 站点是"最新在前"，反转成正序
            val ordered = chapters.reversed()
            Log.i(TAG, "[detail] $name 章节=${ordered.size} 首章=${ordered.first().first} 末章=${ordered.last().first}")

            val from = key.ifEmpty { FALLBACK_KEY }
            val list = ordered.map {
                CommicChapter(
                    chapterId = "$from@@${chapterUrl(comicId, it.second)}",
                    title = it.first,
                    from = from
                )
            }
            Result.get().msg("success").commicChapterData(
                ChapterList(
                    author = "",
                    chapterList = list,
                    comicId = comicId,
                    comicType = "",
                    cover = cover,
                    descs = "",
                    title = name,
                    updateTime = "",
                    from = from
                )
            ).string()
        } catch (t: Throwable) {
            Log.e(TAG, "[detail] 失败：${t.javaClass.simpleName} ${t.message}")
            Result.error("详情解析失败：${t.message}")
        }
    }

    // ------------------------------------------------------------------ 阅读

    override fun playerContent(flag: String, id: String, vipFlags: List<String>): String {
        val url = id.substringAfter("@@")
        Log.i(TAG, "[reader] $url")
        return try {
            val body = net(url) ?: return Result.error("章节接口失败")
            val data = JsonParser.parseString(body).asJsonObject.getAsJsonObject("data")
            val cur = data?.getAsJsonObject("current_chapter")
            val arr = cur?.getAsJsonArray("chapter_img_list")
            val images = arr?.mapNotNull { el ->
                if (!el.isJsonPrimitive) null else el.asString.trim().takeIf { it.startsWith("http") }
            } ?: emptyList()
            Log.i(TAG, "[reader] 图片=${images.size}")
            if (images.isEmpty()) return Result.error("未找到图片")
            Result.get().setCommicPageData(
                ChapterData(chapterId = id, code = 200, data = ArrayList(images), msg = "", count = images.size)
            ).msg("success").url("").parse(0)
                .header(mapOf("Referer" to "$SITE/", "User-Agent" to UA))
                .string()
        } catch (t: Throwable) {
            Log.e(TAG, "[reader] 失败：${t.javaClass.simpleName} ${t.message}")
            Result.error("取图失败：${t.message}")
        }
    }

    // ------------------------------------------------------------------ 内部

    private fun chapterUrl(comicId: String, newId: String): String =
        "$API/getchapterinfov2?product_id=4&productname=aym&platformname=wap" +
                "&comic_id=$comicId&chapter_newid=$newId&isWebp=1&quality=low"

    private fun net(url: String): String? = try {
        com.github.catvod.spider.legado.Net.get(
            url,
            mapOf("Referer" to "$SITE/", "User-Agent" to UA)
        )
    } catch (t: Throwable) {
        Log.e(TAG, "[net] $url -> ${t.message}")
        null
    }

    companion object {
        private const val TAG = "AiYouMan"
        private const val SITE = "https://m.iyouman.com"
        private const val API = "$SITE/api"
        private const val FALLBACK_KEY = "xs_r133"
        private const val UA =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 16_0 like Mac OS X) AppleWebKit/605.1.15 Mobile/15E148"
    }
}
