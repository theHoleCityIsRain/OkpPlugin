package com.github.catvod.spider

import android.util.Log
import com.github.catvod.bean.ChapterData
import com.github.catvod.bean.ChapterList
import com.github.catvod.bean.CommicChapter
import com.github.catvod.bean.Result
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 美图网（meitulu.me）专用解析器 —— 图集站，不是「多话漫画」。
 *
 * 站点结构（已实测 /item/3037.html）：
 *   h5                                 → 套图标题
 *   img[src="/p/3037-xxxx.jpg"]        → 图集里的图（相对路径，拼域名即完整地址）
 *   a.page-link[href="3037_18.html"]   → 分页，实际是同一套图的第 18 页，最大页码 18
 *
 * 通用规则引擎处理不了它：详情页没有「章节」，ruleChapter 规则抓不到东西 → 章节=0。
 * 所以这里把「一个图集」当成一章：
 *   detailContent  → 1 个 CommicChapter（chapterId = key@@详情页 URL）
 *   playerContent  → 把 1..N 页的图全抓下来，一次返回
 */
class MeituwangSpider : JsonRuleSpider() {

    override fun init(context: android.content.Context) {
        super.init(context)
        Log.i(TAG, "[build] MeituwangSpider v1 (图集当单章)")
    }

    // ------------------------------------------------------------------ 详情

    override fun detailContent(ids: List<String>): String {
        val raw = ids.firstOrNull().orEmpty()
        val sep = raw.indexOf("@@")
        val key = if (sep > 0) raw.substring(0, sep) else ""
        val pageUrl = if (sep > 0) raw.substring(sep + 2) else raw
        Log.i(TAG, "[detail] $pageUrl")
        return try {
            val html = net(pageUrl) ?: return Result.error("详情页打不开")
            val doc = Jsoup.parse(html, BASE)

            val title = doc.selectFirst("h5")?.text()?.trim().orEmpty()
                .ifEmpty { doc.title().substringBeforeLast("美图录").trim() }
            val tags = doc.select("a[href^=\"/t/\"]").map { it.text().trim() }
                .filter { it.isNotEmpty() }.distinct().joinToString(" · ")
            val imgs = collectImages(doc)
            val pages = maxPage(html)
            val cover = imgs.firstOrNull().orEmpty()
            val from = key.ifEmpty { FALLBACK_KEY }

            Log.i(TAG, "[detail] $title 页数=$pages 首页图=${imgs.size} from=$from")

            val chapterList = ChapterList(
                author = tags,
                chapterList = listOf(
                    CommicChapter(chapterId = raw, title = "全部 $pages 页", from = from)
                ),
                comicId = pageUrl,
                comicType = "",
                cover = cover,
                descs = if (tags.isEmpty()) title else "标签：$tags",
                title = title,
                updateTime = "",
                from = from
            )
            Result.get().msg("success").commicChapterData(chapterList).string()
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
            val first = net(url) ?: return Result.error("第一页打不开")
            val pages = maxPage(first)
            val all = LinkedHashSet<String>()
            all.addAll(collectImages(Jsoup.parse(first, BASE)))
            Log.i(TAG, "[reader] 第1页 +=${all.size} 总页数=$pages")

            if (pages > 1) {
                val pool = Executors.newFixedThreadPool(4)
                try {
                    val futures = (2..pages).map { p ->
                        pool.submit<Pair<Int, List<String>>>
                        { p to runCatching { val h = net(pageUrl(url, p)) ?: "" ; collectImages(Jsoup.parse(h, BASE)) }.getOrDefault(emptyList()) }
                    }
                    for (f in futures) {
                        val (p, list) = try { f.get(25, TimeUnit.SECONDS) } catch (t: Throwable) {
                            Log.w(TAG, "[reader] 分页取图失败：${t.message}")
                            continue
                        }
                        Log.i(TAG, "[reader] 第${p}页 +=${list.size}")
                        all.addAll(list)
                    }
                } finally {
                    pool.shutdownNow()
                }
            }
            val images = all.filter { it.startsWith("http") }
            Log.i(TAG, "[reader] 图片=${images.size} 页数=$pages")
            if (images.isEmpty()) return Result.error("未找到图片")
            Result.get().setCommicPageData(
                ChapterData(chapterId = id, code = 200, data = ArrayList(images), msg = "", count = images.size)
            ).msg("success").url("").parse(0)
                .header(mapOf("Referer" to BASE, "User-Agent" to UA))
                .string()
        } catch (t: Throwable) {
            Log.e(TAG, "[reader] 失败：${t.javaClass.simpleName} ${t.message}")
            Result.error("取图失败：${t.message}")
        }
    }

    // ------------------------------------------------------------------ 内部

    /** 只要 /p/ 下的图，过滤 logo、图标 */
    private fun collectImages(doc: Document): List<String> =
        doc.select("img").mapNotNull { el ->
            val src = el.attr("src").ifEmpty { el.attr("data-original") }.ifEmpty { el.attr("data-src") }.trim()
            if (!src.contains("/p/")) return@mapNotNull null
            when {
                src.startsWith("http") -> src
                src.startsWith("//") -> "https:$src"
                src.startsWith("/") -> BASE.trimEnd('/') + src
                else -> BASE + src
            }
        }.distinct()

    /** 分页最大页码，如 3037_18.html → 18 */
    private fun maxPage(html: String): Int =
        Regex("href=\"\\d+_(\\d+)\\.html\"").findAll(html)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .maxOrNull() ?: 1

    /** /item/3037.html + 3 → /item/3037_3.html */
    private fun pageUrl(first: String, page: Int): String {
        val dir = first.substringBeforeLast('/', "")
        val name = first.substringAfterLast('/')          // 3037.html
        val stem = name.substringBeforeLast('.', name)    // 3037
        return "$dir/${stem}_$page.html"
    }

    private fun net(url: String): String? = try {
        com.github.catvod.spider.legado.Net.get(
            url,
            mapOf("Referer" to BASE, "User-Agent" to UA)
        )
    } catch (t: Throwable) {
        Log.e(TAG, "[net] $url -> ${t.message}")
        null
    }

    companion object {
        private const val TAG = "Meituwang"
        private const val BASE = "https://meitulu.me/"
        private const val FALLBACK_KEY = "xs_r722"
        private const val UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    }
}
