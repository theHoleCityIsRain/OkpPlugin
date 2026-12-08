package com.github.catvod.spider

import android.util.Log
import com.github.catvod.bean.Result
import com.github.catvod.spider.legado.Net
import com.google.gson.JsonParser
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup

/**
 * 西瓜卡通（cn.xgcartoon.com）专用解析器。
 *
 * 站点结构（2026-12 实测）：
 *  - 搜索 /search?q=关键词      → div.topic-list-box 列表
 *  - 分类 /classify?...        → 同上
 *  - 详情 /detail/{slug}       → 剧集链接 /user/page_direct?cartoon_id=..&chapter_id=XXXX
 *  - 播放：页面不直接给 m3u8，要请求
 *        GET /user/amp/content_pframe_url?chapter_id={cid}&level=middle&expires=3600
 *     返回 {"data":"https://pframe.xgcartoon.com/pframe/player.htm?vid={GUID}&..."}
 *     再用 Bunny Stream 的规则拼播放地址：
 *        https://xgct-video.bzcdn.net/{GUID}/playlist.m3u8   （HLS master，实测 200）
 *
 * 搜索/分类仍用 api.json 里的规则，这里只接管"详情 → 剧集"和"剧集 → m3u8"。
 */
class XgcartoonSpider : JsonRuleSpider() {

    override fun init(context: android.content.Context) {
        super.init(context)
        Log.i(TAG, "[build] XgcartoonSpider v1")
    }

    // ---------------------------------------------------------------- 详情

    override fun detailContent(ids: List<String>): String {
        val raw = ids.firstOrNull().orEmpty()
        val sep = raw.indexOf("@@")
        val pageUrl = if (sep >= 0) raw.substring(sep + 2) else raw
        Log.i(TAG, "[detail] $pageUrl")
        return try {
            val html = net(pageUrl) ?: return Result.error("详情页加载失败")
            val doc = Jsoup.parse(html, pageUrl)

            val title = doc.selectFirst("h1")?.text()?.trim()
                ?: doc.title().substringBefore(" - ").trim()
            val cover = doc.selectFirst("amp-img[src]")?.attr("src")
                ?: doc.selectFirst("meta[property=og:image]")?.attr("content").orEmpty()
            val intro = doc.selectFirst("meta[name=description]")?.attr("content").orEmpty()

            // 剧集：/user/page_direct?cartoon_id=..&chapter_id=XXXX
            val episodes = LinkedHashMap<String, Pair<String, Int>>() // cid -> (title, seq)
            doc.select("a[href*=page_direct]").forEach { a ->
                val href = a.attr("href")
                val cid = Regex("[?&]chapter_id=([^&]+)").find(href)?.groupValues?.get(1) ?: return@forEach
                val name = a.selectFirst("span.title")?.text()?.trim()
                    ?: a.text().trim()
                if (name.isBlank() || name.contains("上一集") || name.contains("下一集")) return@forEach
                val seq = a.selectFirst("span.sequence")?.text()?.trim()?.toIntOrNull()
                    ?: Regex("(\\d+)").find(name)?.groupValues?.get(1)?.toIntOrNull()
                    ?: episodes.size
                episodes.putIfAbsent(cid, name to seq)
            }
            if (episodes.isEmpty()) return Result.error("没有解析到剧集")
            Log.i(TAG, "[detail] $title 剧集=${episodes.size} 首集=${episodes.values.first().first}")

            val sorted = episodes.entries.sortedBy { it.value.second }
            // 注意：这里放的是**整条接口地址**，不是裸 chapter_id。
            // 宿主如果按"播放地址"做去重/缓存，裸 id 可能被当成同一个 key；
            // 整条 URL 里带 chapter_id，天然一集一个，不会串集。
            val playUrl = sorted.joinToString("#") { (cid, v) -> "${v.first}\$${apiUrlOf(cid)}" }

            val vod = JSONObject().apply {
                put("vod_id", raw)
                put("vod_name", title)
                put("vod_pic", cover)
                put("vod_content", intro)
                put("vod_play_from", "xgcartoon")
                put("vod_play_url", playUrl)
            }
            JSONObject().put("list", JSONArray().put(vod)).toString()
        } catch (t: Throwable) {
            Log.e(TAG, "[detail] 失败: ${t.javaClass.simpleName} ${t.message}")
            Result.error("详情解析失败：${t.message}")
        }
    }

    // ---------------------------------------------------------------- 播放

    override fun playerContent(flag: String, id: String, vipFlags: List<String>): String {
        val raw = id.substringAfter("@@").trim()
        val api = if (raw.contains("chapter_id=")) raw else apiUrlOf(raw)
        val cid = Regex("[?&]chapter_id=([^&]+)").find(api)?.groupValues?.get(1).orEmpty()
        Log.i(TAG, "[reader] chapter_id=$cid api=$api")
        return try {
            val body = net(api, referer = "$SITE/") ?: return Result.error("播放接口失败")
            val data = JsonParser.parseString(body).asJsonObject.get("data")?.asString.orEmpty()
            val vid = Regex("[?&]vid=([^&]+)").find(data)?.groupValues?.get(1)
                ?: return Result.error("没有拿到 vid")
            val m3u8 = "https://xgct-video.bzcdn.net/$vid/playlist.m3u8"
            Log.i(TAG, "[reader] vid=$vid -> $m3u8")
            // 用浏览器 UA 请求：有些 CDN 节点只放行浏览器 UA，
            // ExoPlayer 默认 UA 会被 301/拒绝。
            Result.get().url(m3u8).parse(0)
                .header(mapOf("User-Agent" to UA))
                .string()
        } catch (t: Throwable) {
            Log.e(TAG, "[reader] 失败: ${t.javaClass.simpleName} ${t.message}")
            Result.error("取播放地址失败：${t.message}")
        }
    }

    // ---------------------------------------------------------------- 内部

    /** 每一集的取流接口地址（含 chapter_id，天然唯一） */
    private fun apiUrlOf(cid: String): String =
        "$SITE/user/amp/content_pframe_url?chapter_id=$cid&level=middle&expires=3600"

    private fun net(url: String, referer: String = SITE + "/"): String? = try {
        Net.get(url, mapOf("Referer" to referer, "User-Agent" to UA))
    } catch (t: Throwable) {
        Log.e(TAG, "[net] $url -> ${t.message}")
        null
    }

    companion object {
        private const val TAG = "Xgcartoon"
        private const val SITE = "https://cn.xgcartoon.com"
        private const val UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"
    }
}
