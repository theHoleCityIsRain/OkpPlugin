package com.github.catvod.spider

import com.github.catvod.crawler.CustomWebView
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.github.catvod.bean.ChapterData
import com.github.catvod.bean.ChapterList
import com.github.catvod.bean.CommicChapter
import com.github.catvod.bean.Result
import com.github.catvod.crawler.Spider
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Connection
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 多看漫画（duokanmh.com）
 *
 * 页面结构（已实测）：
 *   列表页：div.comic-item
 *     - 封面：.comic-cover[data-original]（懒加载，src 是占位图）
 *     - 链接：a.thumb-link[href] = /manhua/{id}
 *     - 名称：h4.title a
 *     - 状态：.comic-cover span.name（连载/完结）
 *   分类分页：/fenlei/area/{guoman|riman|hanman|oumei}/page/{n}
 *   详情页：h1.title、p.desc、ul.chapter-list li a[href=/manhua/{id}/{n}.html]
 *   章节页：正文 <img>（懒加载同样在 data-original）
 *   搜索：POST /search，表单字段 q
 */
class DuokanSpider : Spider() {

    private val base = "https://www.duokanmh.com"
    private val ua =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    private var context: Context? = null

    override fun init(context: Context) {
        super.init(context)
        this.context = context
    }

    override fun destroy() {
        super.destroy()
        context = null
    }

    /**
     * 每次新建一个 WebView。
     * 不能复用：com.github.catvod.crawler.CustomWebView 在 getCompleteHtml 回调里会 stop(false)，
     * 复用实例时上一轮的 onPageFinished 会立刻把新一轮的 latch 放掉，
     * 拿到的是空的 about:blank 文档（<html><head></head><body></body></html>）。
     */
    private fun createWebView(): CustomWebView? {
        val ctx = context ?: return null
        var wv: CustomWebView? = null
        val latch = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post {
            try {
                wv = CustomWebView.create(ctx, ua)
            } catch (e: Exception) {
                Log.e(TAG, "webview 构造失败：${e.message}")
            } finally {
                latch.countDown()
            }
        }
        latch.await(15, TimeUnit.SECONDS)
        return wv
    }

    private fun destroyWebView(wv: CustomWebView?) {
        if (wv == null) return
        Handler(Looper.getMainLooper()).post { runCatching { wv.destroy() } }
    }

    private fun doc(url: String): Document? = try {
        Jsoup.connect(url)
            .userAgent(ua)
            .referrer("$base/")
            .timeout(20000)
            .get()
    } catch (e: Exception) {
        Log.e(TAG, "请求失败 $url : ${e.message}")
        null
    }

    // ------------------------------------------------------------------ 首页

    override fun homeContent(filter: Boolean): String {
        val classes = JSONArray()
        fun add(id: String, name: String) {
            classes.put(JSONObject().apply {
                put("type_id", id)
                put("type_name", name)
            })
        }
        add("guoman", "🇨🇳 国产漫画")
        add("riman", "🇯🇵 日本漫画")
        add("hanman", "🇰🇷 韩国漫画")
        add("oumei", "🇺🇸 欧美漫画")
        add("lianzai", "🆕 最近更新")
        add("paihang", "🏆 排行榜")

        return JSONObject().apply {
            put("class", classes)
            put("list", JSONArray())
        }.toString()
    }

    // ------------------------------------------------------------------ 分类

    override fun categoryContent(
        tid: String,
        pg: String,
        filter: Boolean,
        extend: HashMap<String, String>
    ): String {
        val page = pg.toIntOrNull() ?: 1
        val root = when (tid) {
            "lianzai" -> "$base/lianzai"
            "paihang" -> "$base/paihang"
            else -> "$base/fenlei/area/$tid"
        }
        val url = if (page <= 1) root else "$root/page/$page"
        Log.i(TAG, "[category] $url")

        val data = doc(url)
        val list = JSONArray()
        if (data != null) {
            for (item in data.select("div.comic-item")) {
                val a = item.selectFirst("a.thumb-link") ?: item.selectFirst("h4.title a") ?: continue
                val href = a.attr("href")
                if (href.isEmpty()) continue
                val name = item.selectFirst("h4.title a")?.attr("title").orEmpty()
                    .ifEmpty { item.selectFirst("h4.title a")?.text().orEmpty() }
                val cover = item.selectFirst(".comic-cover")?.attr("data-original").orEmpty()
                val state = item.selectFirst(".comic-cover span.name")?.text().orEmpty()
                val author = item.selectFirst("p.text-actor")?.text().orEmpty()

                list.put(JSONObject().apply {
                    put("vod_id", href)
                    put("vod_name", name)
                    put("vod_tag", "manga")//标签漫画必选为manga
                    put("vod_pic", cover)
                    put("vod_remarks", listOf(state, author).filter { it.isNotEmpty() }.joinToString(" · "))
                })
            }
        }

        return JSONObject().apply {
            put("code", 200)
            put("msg", "success")
            put("list", list)
            put("page", page)
            put("pagecount", maxPage(data, page))
            put("limit", list.length())
            put("total", 0)
        }.toString()
    }

    /** 从分页链接里取最大页码，取不到就按"还有下一页"处理 */
    private fun maxPage(data: Document?, page: Int): Int {
        if (data == null) return page
        var max = page
        for (a in data.select("a[href*=\"/page/\"]")) {
            val n = Regex("/page/(\\d+)").find(a.attr("href"))?.groupValues?.get(1)?.toIntOrNull()
            if (n != null && n > max) max = n
        }
        if (max == page && data.select("a[href*=\"/page/${page + 1}\"]").isNotEmpty()) return page + 1
        return max
    }

    // ------------------------------------------------------------------ 详情

    override fun detailContent(ids: List<String>): String {
        val vodId = ids.firstOrNull().orEmpty()
        if (vodId.isEmpty()) return Result.error("参数为空")
        val url = if (vodId.startsWith("http")) vodId else base + vodId
        Log.i(TAG, "[detail] $url")

        val data = doc(url) ?: return Result.error("获取详情失败")

        val title = data.selectFirst("h1.title span")?.text().orEmpty()
            .ifEmpty { data.selectFirst("h1.title")?.text().orEmpty() }
        val desc = data.selectFirst("p.desc")?.text().orEmpty()

        val chapterList = ArrayList<CommicChapter>()
        for (a in data.select("ul.chapter-list li a")) {
            val href = a.attr("href")
            if (href.isEmpty()) continue
            chapterList.add(
                CommicChapter(
                    chapterId = href,
                    title = a.text().trim(),
                    from = FROM
                )
            )
        }
        Log.i(TAG, "[detail] $title 章节=${chapterList.size}")

        val chapterData = ChapterList(
            chapterList = chapterList,
            from = FROM,
            descs = desc
        )

        // 详情页本身不带列表字段，这里补一个基本信息，兼容壳子的"详情页展示封面/简介"
        return Result.get()
            .msg("success")
            .commicChapterData(chapterData)
            .string()
    }

    // ------------------------------------------------------------------ 搜索

    override fun searchContent(key: String, quick: Boolean): String = searchContent(key, quick, "1")

    override fun searchContent(key: String, quick: Boolean, pg: String): String {
        val page = pg.toIntOrNull() ?: 1
        val url = if (page <= 1) "$base/search" else "$base/search/page/$page"
        val list = JSONArray()
        try {
            val data = Jsoup.connect(url)
                .userAgent(ua)
                .referrer("$base/")
                .timeout(20000)
                .method(Connection.Method.POST)
                .data("q", key)
                .post()
            for (item in data.select("div.comic-item")) {
                val a = item.selectFirst("a.thumb-link") ?: item.selectFirst("h4.title a") ?: continue
                val href = a.attr("href")
                if (href.isEmpty()) continue
                list.put(JSONObject().apply {
                    put("vod_id", href)
                    put("vod_name", item.selectFirst("h4.title a")?.attr("title").orEmpty())
                    put("vod_pic", item.selectFirst(".comic-cover")?.attr("data-original").orEmpty())
                    put("vod_remarks", item.selectFirst(".comic-cover span.name")?.text().orEmpty())
                })
            }
        } catch (e: Exception) {
            Log.e(TAG, "[search] ${e.message}")
        }
        return JSONObject().apply {
            put("code", 200)
            put("msg", "success")
            put("list", list)
            put("page", page)
            put("pagecount", page)
            put("limit", list.length())
            put("total", 0)
        }.toString()
    }

    // ------------------------------------------------------------------ 阅读

    override fun playerContent(flag: String, id: String, vipFlags: List<String>): String {
        val url = if (id.startsWith("http")) id else base + id
        Log.i(TAG, "[reader]-- $url")
        try {
            // 章节页的图片由 cms-2.0.1.min.js 解密后注入 DOM（crypto-js AES），
            // 直接 Jsoup 抓源码只有壳子，必须用 WebView 跑完 JS 再取 DOM。
            var html = ""
            val web = createWebView()
            if (web != null) {
                try {
                    html = web.syncStart(
                        key = "duokan_chapter",
                        from = "duokan",
                        headers = hashMapOf(
                            "User-Agent" to ua,
                            "Referer" to "$base/"
                        ),
                        url = url
                    ).html
                    Log.i(TAG, "[reader] webview html=${html.length}")
//                    if (html.length < 500) {
                        Log.w(TAG, "[reader] 页面内容：${html.take(300)}")
//                    }
                } catch (e: Exception) {
                    Log.e(TAG, "[reader] webview 失败：${e.message}")
                } finally {
                    destroyWebView(web)
                }
            }
            val data = if (html.isNotEmpty()) Jsoup.parse(html, base) else doc(url)
                ?: return Result.error("章节打不开")

            val images = mutableListOf<String>()
            for (img in data.select("img")) {
                val src = img.attr("data-original").ifEmpty { img.attr("data-src") }
                    .ifEmpty { img.attr("src") }
                if (src.isEmpty()) continue
                if (src.contains("/static/")) continue
                if (src.startsWith("data:")) continue
                val full = if (src.startsWith("http")) src else base + src
                if (!images.contains(full)) images.add(full)
            }
            if (images.isEmpty()) return Result.error("未找到图片")

            val pageData = ChapterData(
                chapterId = id,
                code = 200,
                data = ArrayList(images),
                msg = "",
                count = images.size
            )
            Log.i(TAG, "[reader] 图片=${images.size}")
            return Result.get()
                .setCommicPageData(pageData)
                .msg("success")
                .url("")
                .parse(0)
                .header(mapOf("Referer" to "$base/", "User-Agent" to ua))
                .string()
        } catch (e: Exception) {
            return Result.error("获取图片失败：${e.message ?: "未知错误"}")
        }
    }

    companion object {
        private const val TAG = "DuokanSpider"
        private const val FROM = "Duokan"
    }
}
