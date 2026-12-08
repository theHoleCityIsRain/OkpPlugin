package com.github.catvod.spider

import android.util.Log
import com.github.catvod.bean.ChapterData
import com.github.catvod.bean.Result
import com.google.gson.JsonParser

/**
 * 神漫画（m.taomanhua.com / m.kanman.com）专用解析器。
 *
 * 图片来自章节接口（v2，返回的是带 auth_key 的完整地址）：
 *   /api/getchapterinfov2?product_id=1&productname=kmh&platformname=wap
 *        &comic_id=112546&chapter_newid=di6hua-1701767220&isWebp=1&quality=low
 *   → data.current_chapter.chapter_img_list = [ "https://...jpg-kmh.low.webp?auth_key=..." ]
 *
 * 旧的 /api/getcomicinfo_body 只给 rule 模板 + 一个已失效的 CDN 域名，不作为主路径。
 */
class TaomanhuaSpider : JsonRuleSpider() {

    /** 规则给的章节是"最新在前"，播放列表反转成正序 */
    override fun detailContent(ids: List<String>): String {
        val json = super.detailContent(ids)
        return try {
            val o = org.json.JSONObject(json)
            val list = o.optJSONArray("list") ?: return json
            for (i in 0 until list.length()) {
                val vod = list.optJSONObject(i) ?: continue
                val playUrl = vod.optString("vod_play_url")
                if (playUrl.contains("#")) {
                    vod.put("vod_play_url", playUrl.split("#").reversed().joinToString("#"))
                }
            }
            o.toString()
        } catch (t: Throwable) {
            Log.e(TAG, "[detail] 反转章节失败：${t.message}")
            json
        }
    }

    override fun playerContent(flag: String, id: String, vipFlags: List<String>): String {
        val (_, href) = unpack(id)
        val imgs = try {
            images(href)
        } catch (t: Throwable) {
            Log.e(TAG, "[taomanhua] 取图失败：${t.javaClass.simpleName} ${t.message}")
            emptyList()
        }
        Log.i(TAG, "[taomanhua] 图片=${imgs.size} <- $href")
        if (imgs.isEmpty()) return super.playerContent(flag, id, vipFlags)
        return Result.get().setCommicPageData(
            ChapterData(chapterId = id, code = 200, data = ArrayList(imgs), msg = "", count = imgs.size)
        ).msg("success").url("").parse(0)
            .header(mapOf("Referer" to API_HOST + "/", "User-Agent" to UA_STR))
            .string()
    }

    // ---------- 取图 ----------

    private fun images(url: String): List<String> {
        // 1) 已经是 v2 接口：直接解析
        if (url.contains("getchapterinfov2")) return parseV2(fetch(url) ?: return emptyList())

        // 2) 从旧接口地址里抠 comic_id / chapter_id，转调 v2
        val comicId = Regex("[?&]comic_id=(\\d+)").find(url)?.groupValues?.get(1)
        val chapter = Regex("chapter_id=\\[([^\\]]+)]").find(url)?.groupValues?.get(1)
            ?: Regex("[?&]chapter_newid=([^&]+)").find(url)?.groupValues?.get(1)
        if (comicId != null && chapter != null) {
            val v2 = "$API_HOST/api/getchapterinfov2?product_id=1&productname=kmh&platformname=wap" +
                    "&comic_id=$comicId&chapter_newid=$chapter&isWebp=1&quality=low"
            Log.i(TAG, "[taomanhua] 转调 v2: $v2")
            parseV2(fetch(v2) ?: return emptyList()).let { if (it.isNotEmpty()) return it }
        }

        // 3) 兜底：章节页 HTML 里可能内联了 chapter_img_list
        val html = fetch(url) ?: return emptyList()
        parseInline(html).let { if (it.isNotEmpty()) return it }

        // 4) 页面里找 chapter_newid 再调 v2
        val newid = Regex("chapter_newid\\s*[:=]\\s*[\"']([^\"']+)").find(html)?.groupValues?.get(1)
        val cid2 = Regex("comic_id\\s*[:=]\\s*[\"']?(\\d+)").find(html)?.groupValues?.get(1)
        if (newid != null && cid2 != null) {
            val v2 = "$API_HOST/api/getchapterinfov2?product_id=1&productname=kmh&platformname=wap" +
                    "&comic_id=$cid2&chapter_newid=$newid&isWebp=1&quality=low"
            return parseV2(fetch(v2) ?: return emptyList())
        }
        return emptyList()
    }

    private fun parseV2(body: String): List<String> = try {
        val data = JsonParser.parseString(body).asJsonObject.getAsJsonObject("data")
        val cur = data.getAsJsonObject("current_chapter")
        cur.getAsJsonArray("chapter_img_list").mapNotNull { el ->
            if (el.isJsonPrimitive) el.asString.trim() else null
        }.filter { it.isNotEmpty() }
    } catch (t: Throwable) {
        Log.e(TAG, "[taomanhua] v2 解析失败：${t.message}")
        emptyList()
    }

    private fun parseInline(html: String): List<String> {
        val m = Regex("chapter_img_list\\s*:\\s*\\[(.*?)]", RegexOption.DOT_MATCHES_ALL).find(html)
            ?: return emptyList()
        return parseV2("""{"data":{"current_chapter":{"chapter_img_list":[${m.groupValues[1]}]}}}""")
    }

    private fun fetch(url: String): String? = try {
        com.github.catvod.spider.legado.Net.get(
            url,
            mapOf("Referer" to API_HOST + "/", "User-Agent" to UA_STR)
        )
    } catch (t: Throwable) {
        Log.e(TAG, "[taomanhua] fetch 失败 $url -> ${t.message}")
        null
    }

    companion object {
        private const val API_HOST = "https://m.kanman.com"
        private const val UA_STR =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 16_0 like Mac OS X) AppleWebKit/605.1.15 Mobile/15E148"
        private const val TAG = "Taomanhua"
    }
}
