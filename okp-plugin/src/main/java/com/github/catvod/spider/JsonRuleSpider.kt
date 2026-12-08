package com.github.catvod.spider

import com.github.catvod.crawler.CustomWebView
import android.content.Context
import android.util.Log
import com.github.catvod.bean.ChapterData
import com.github.catvod.bean.ChapterList
import com.github.catvod.bean.CommicChapter
import com.github.catvod.bean.Result
import com.github.catvod.bean.novel.common.NovelChapter
import com.github.catvod.bean.novel.common.NovelChpterList
import com.github.catvod.bean.novel.common.NovelContent
import com.github.catvod.crawler.Spider
import com.google.gson.Gson
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.UnsupportedEncodingException
import java.net.URLEncoder

/**
 * 规则驱动解析器：一个类吃所有「静态 HTML」站点。
 * 站点不再写代码：每个 api.json 站点的 ext 直接内嵌整份规则。
 */
open class JsonRuleSpider : Spider() {

    private val gson = Gson()
    protected var context: Context? = null
    protected var sites: List<SiteRule> = emptyList()
    // 当前站点根地址，给 JS 规则用
    protected var curBase: String = ""
    /** 最近一次响应原文：JS 规则的 result 必须是字符串 */
    private var lastBody: String = ""
    /** 当前条目的章节顺序与总数：Legado 的 JS 规则常引用 chapter.index / book.totalChapterNum */
    private var chapterIndexMap: Map<String, Int> = emptyMap()
    private var chapterTotal: Int = 0
    /** 阅读规则里的 @put/@get 变量（每个 spider 实例只服务一个站） */
    private val puts = mutableMapOf<String, String>()

    override fun init(context: Context) {
        super.init(context)
        Log.i(TAG, "[init]JsonRuleSpider")
        this.context = context
        // 规则只来自 ext，不再读文件
    }

    /**
     * 站点配置里的 ext 会走到这里：
     * { "api": "csp_JsonRuleSpider", "ext": "demo-manga" }
     * 同一个 spider 可以挂多个站点，靠 ext 选其中一个。
     */
    override fun init(context: Context, extend: String) {
        super.init(context, extend)
        this.context = context
        val raw = extend.trim()
        if (raw.isEmpty()) {
            Log.e(TAG, "[init] ext 为空：请把站点规则写进 api.json 的 ext")
            return
        }
        if (!raw.startsWith("{") && !raw.startsWith("[")) {
            Log.e(TAG, "[init] ext 不是规则对象（${raw.take(40)}）：本版本只支持内嵌规则")
            return
        }
        val inline = parseLegado(raw).ifEmpty { parseInline(raw) }
        if (inline.isEmpty()) {
            Log.e(TAG, "[init] ext 解析失败")
            return
        }
        Log.i(TAG, "[build] 2026-12-03-engine-v3")
        sites = inline
        com.script.jsLibSource = sites.firstOrNull()?.jsLib.orEmpty()
        Log.i(TAG, "[init] 加载站点 ${sites.map { it.key }} jsLib=${com.script.jsLibSource.length}")
    }

    /**
     * 解析阅读的 exploreUrl（发现页分类），两种写法都支持：
     *   1) 每行 "标题::路径"
     *   2) JSON 数组 [{'title':'..','url':'..','style':{..}}]（单引号、裸 key）
     */
    private fun parseExplore(raw: String): List<ExploreCat> {
        if (raw.isBlank()) return emptyList()
        val out = mutableListOf<ExploreCat>()
        val t = raw.trim()
        if (t.startsWith("[")) {
            var s = t
            s = Regex(",\\s*'?style'?\\s*:\\s*\\{[^}]*\\}").replace(s, "")
            s = s.replace('\'', '"')
            s = Regex("([{,])\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*:").replace(s, "$1\"$2\":")
            try {
                val arr = JSONArray(s)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val title = o.optString("title")
                    val url = o.optString("url")
                    if (title.isNotEmpty() && url.isNotEmpty() && !url.contains("&&")) {
                        out.add(ExploreCat(title, url))
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "[explore] JSON 解析失败：${e.message}")
            }
        } else {
            for (line in t.split("\n")) {
                val ln = line.trim()
                val i = ln.indexOf("::")
                if (i <= 0) continue
                val title = ln.substring(0, i).trim()
                val url = ln.substring(i + 2).trim()
                if (title.isNotEmpty() && url.isNotEmpty() && !url.contains("&&")) {
                    out.add(ExploreCat(title, url))
                }
            }
        }
        Log.i(TAG, "[explore] 分类 ${out.size} 个")
        return out
    }

    /**
     * 把「开源阅读」书源(bookSource) 转成我们的规则模型。
     * 只映射静态选择器，${} JS 规则会被整体跳过（这类源转换后必然不可用）。
     */
    private fun parseLegado(raw: String): List<SiteRule> = try {
        val arr = if (raw.startsWith("[")) JSONArray(raw) else JSONArray().put(JSONObject(raw))
        val out = mutableListOf<SiteRule>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (!o.has("bookSourceUrl")) continue
            val name = o.optString("bookSourceName")
            val url = o.optString("bookSourceUrl")
            val type = o.optInt("bookSourceType", 0)
            val search = o.optString("searchUrl")
            val rs = o.optJSONObject("ruleSearch") ?: JSONObject()
            val bi = o.optJSONObject("ruleBookInfo") ?: JSONObject()
            val toc = o.optJSONObject("ruleToc") ?: JSONObject()
            val ct = o.optJSONObject("ruleContent") ?: JSONObject()

            val site = SiteRule(
                key = "legado-" + (name.ifEmpty { url }),
                name = name.ifEmpty { url },
                tag = if (type == 2) "manga" else "novel",
                url = url,
                search = search,
                category = "",                     // 阅读的"发现"规则不兼容，先只用搜索
                ruleCategory = run {
                    val ex = o.optJSONObject("ruleExplore") ?: rs
                    RuleCategory(
                        list = ex.optString("bookList"),
                        name = ex.optString("name"),
                        href = ex.optString("bookUrl"),
                        cover = ex.optString("coverUrl"),
                        remark = ex.optString("author")
                    )
                },
                ruleSearch = RuleCategory(
                    list = rs.optString("bookList"),
                    name = rs.optString("name"),
                    href = rs.optString("bookUrl"),
                    cover = rs.optString("coverUrl"),
                    remark = rs.optString("author")
                ),
                ruleDetail = RuleDetail(
                    name = bi.optString("name"),
                    intro = bi.optString("intro"),
                    cover = bi.optString("coverUrl")
                ),
                ruleChapter = RuleChapter(
                    list = toc.optString("chapterList"),
                    name = toc.optString("chapterName"),
                    href = toc.optString("chapterUrl"),
                    encodedVar = toc.optString("encodedVar")
                ),
                ruleContent = RuleContent(
                    type = if (type == 2) "images" else "text",
                    src = ct.optString("content"),
                    body = ct.optString("content")
                ),
                explore = parseExplore(o.optString("exploreUrl")),
                jsLib = o.optString("jsLib"),
                render = o.optBoolean("render", false)
            )
            if (hasJsRule(site)) {
                Log.w(TAG, "[legado] ${site.name} 含 ${'$'}{} JS 规则，转换后可能不可用")
            }
            out.add(site)
        }
        out
    } catch (e: Exception) {
        emptyList()
    }

    private fun hasJsRule(s: SiteRule): Boolean =
        listOf(
            s.ruleCategory.list, s.ruleCategory.href, s.ruleCategory.name,
            s.ruleChapter.list, s.ruleChapter.href, s.ruleChapter.name,
            s.ruleContent.body, s.ruleContent.src, s.search
        ).any { it.contains("\${") || it.startsWith("@js:") }

    /** ext 直接携带规则：支持单个对象或数组 */
    private fun parseInline(raw: String): List<SiteRule> = try {
        if (raw.startsWith("[")) {
            gson.fromJson(raw, Array<SiteRule>::class.java)?.toList() ?: emptyList()
        } else {
            listOf(gson.fromJson(raw, SiteRule::class.java))
        }
    } catch (e: Exception) {
        Log.e(TAG, "[init] ext 内联规则解析失败：${e.message}")
        emptyList()
    }

    // ---------------------------------------------------------------- 规则模型

    data class RuleCategory(
        var list: String = "",
        var name: String = "",
        var href: String = "",
        var cover: String = "",
        var remark: String = ""
    )

    data class RuleDetail(var name: String = "", var intro: String = "", var cover: String = "")

    data class RuleChapter(
        var list: String = "",
        var name: String = "",
        var href: String = "",
        /** 章节 HTML 被塞进 JS 变量时填变量名（如 chapterListHtml），会先解码再解析 */
        var encodedVar: String = ""
    )

    data class RuleContent(var type: String = "images", var src: String = "", var body: String = "")

    data class ExploreCat(var title: String = "", var url: String = "")

    data class SiteRule(
        var key: String = "",
        var name: String = "",
        var tag: String = "video",       // manga / novel / video/webBook/browserPlay
        var url: String = "",
        var search: String = "",          // /search?q={{key}}&page={{page}}
        var category: String = "",        // /list/{page}.html
        var ruleCategory: RuleCategory = RuleCategory(),
        var ruleSearch: RuleCategory = RuleCategory(),
        var ruleDetail: RuleDetail = RuleDetail(),
        var ruleChapter: RuleChapter = RuleChapter(),
        var ruleContent: RuleContent = RuleContent(),
        var explore: List<ExploreCat> = emptyList(),
        /** 书源自带的 JS 库（定义 bhost() 等函数） */
        var jsLib: String = "",
        /** 页面是 SPA 时需要浏览器渲染后再解析（ext 里写 "render": true） */
        var render: Boolean = false
    )



    /**
     * 规则来源优先级：
         *   2. /sdcard/Download/catvod-rules.json —— 调试时覆盖，不用重打包
     *   3. assets（直接编进 App 时可用）
     *   4. jar 内资源（DexClassLoader 通常读不到，留着兜底）
     *   5. 内置示例
     */

    // ---------------------------------------------------------------- 首页

    override fun homeContent(filter: Boolean): String {
        val classes = JSONArray()
        val single = sites.size == 1
        for (s in sites) {
            if (single && s.explore.isNotEmpty()) {
                // 单站模式：把"发现页"分类铺开，而不是把自己当成一个分类
                s.explore.forEachIndexed { i, c ->
                    classes.put(JSONObject().apply {
                        put("type_id", "c$i")
                        put("type_name", c.title)
                    })
                }
                continue
            }
            if (s.category.isEmpty() && s.search.isEmpty()) continue
            classes.put(JSONObject().apply {
                put("type_id", s.key)
                put("type_name", s.name)
            })
        }
        return JSONObject().apply {
            put("class", classes)
            put("list", JSONArray())
        }.toString()
    }

    // ---------------------------------------------------------------- 分类

    override fun categoryContent(
        tid: String,
        pg: String,
        filter: Boolean,
        extend: HashMap<String, String>
    ): String {
        val page = pg.toIntOrNull() ?: 1
        // 分类点击传进来的是 c0/c1…，必须先从当前站点解析，再按分类取路径
        val site = if (tid.startsWith("c") && sites.size == 1) sites[0]
        else sites.firstOrNull { it.key == tid } ?: sites.firstOrNull()
        if (site == null) {
            Log.e(TAG, "[category] tid=$tid 找不到站点（已加载 ${sites.map { it.key }}）")
            return emptyListJson()
        }
        curBase = site.url
        Log.i(TAG, "[category] tid=$tid pg=$page site=${site.key} 分类数=${site.explore.size}")
        val path = when {
            tid.startsWith("c") -> {
                val idx = tid.drop(1).toIntOrNull() ?: 0
                site.explore.getOrNull(idx)?.url?.let { fillPage(it, page) }
                    ?: return emptyListJson()
            }
            site.category.isNotBlank() -> fillPage(site.category, page)
            else -> {
                Log.i(TAG, "[category] ${site.key} 无分类规则，请用搜索进入")
                return emptyListJson()
            }
        }
        val url = absolute(site.url, expandTemplate(path, site))
        Log.i(TAG, "[category] ${site.key} $url")

        // 站点开了 render 就走浏览器渲染（SPA 分类页也是客户端渲染）
        val pageBody = fetchPage(url, allowRender = false) ?: run {
            Log.e(TAG, "[category] 加载失败 $url")
            return emptyListJson()
        }
        val doc: Any = pageBody
        // 很多源的分类页没有独立规则，复用搜索的列表规则
        val rc = if (site.ruleCategory.list.isNotBlank()) site.ruleCategory else site.ruleSearch
        val nodes = nodes(doc, rc.list)
        Log.i(TAG, "[category] 规则=${rc.list} 命中节点=${nodes.size}")
        // 调试：把首条节点的 HTML 打出来，方便对齐选择器
        nodes.firstOrNull()?.let { n ->
            val raw = when (n) {
                is org.jsoup.nodes.Element -> n.outerHtml()
                else -> n.toString()
            }
            Log.i(TAG, "[category] 首条节点HTML: ${raw.take(700)}")
        }
        val list = JSONArray()
        for (n in nodes) {
            val href = urlOf(n, rc.href)
            if (href.isEmpty()) continue
            val itemName = value(n, rc.name)
            if (itemName.contains("{{") || href.contains("{{")) continue
            list.put(JSONObject().apply {
                put("vod_id", vodIdOf(site, absolute(site.url, href)))
                // 用 rc：ruleCategory 为空时上面已回退到 ruleSearch，这里字段必须跟着回退，
                // 否则会出现"列表有数据、标题/封面全空"（咚漫、大树都踩过）
                put("vod_name", itemName)
                put("vod_pic", absolute(site.url, value(n, rc.cover)))
                put("vod_remarks", value(n, rc.remark))
                put("vod_tag", site.tag)
            })
        }
        Log.i(TAG, "[category] 输出 ${list.length()} 条")
        return JSONObject().apply {
            put("code", 200)
            put("msg", "success")
            put("list", list)
            put("page", page)
            put("pagecount", if (list.length() > 0) page + 1 else page)
            put("limit", list.length())
            put("total", 0)
        }.toString()
    }

    // ---------------------------------------------------------------- 详情

    override fun detailContent(ids: List<String>): String = try {
        detailInner(ids)
    } catch (e: Throwable) {
        Log.e(TAG, "[detail] 异常：${e.javaClass.simpleName} ${e.message}")
        Result.error("详情解析异常：${e.message}")
    }

    private fun detailInner(ids: List<String>): String {
        val id = ids.firstOrNull().orEmpty()
        if (id.isEmpty()) return Result.error("参数为空")
        val (key, href) = unpack(id)
        // from 里的 key 必须与 api.json 的站点 key 一致；找不到就报错，不要静默退回第一个站
        val site = sites.firstOrNull { it.key == key } ?: run {
            Log.e(TAG, "[detail] key=$key 与已加载站点 ${sites.map { it.key }} 不匹配（检查 api.json 的 key 与 ext.key 是否一致）")
            return Result.error("未找到站点：$key")
        }
        curBase = site.url

        curBase = href                      // 阅读的 baseUrl 是当前页地址，JS 规则常从中取 id
        val page = fetchPage(href) ?: return Result.error("详情加载失败")
        val doc: Any = page
        val title = value(doc, site.ruleDetail.name)
        val intro = value(doc, site.ruleDetail.intro)

        // 章节列表
        Log.i(TAG, "[detail] 章节规则 list=${site.ruleChapter.list} name=${site.ruleChapter.name} href=${site.ruleChapter.href}")
        // 有些站把章节 HTML 编码后塞进 JS 变量，先解码再解析
        val chapterDoc: Any = if (site.ruleChapter.encodedVar.isNotBlank())
            decodeEncodedVar(doc, site.ruleChapter.encodedVar) ?: doc else doc
        val chapters = mutableListOf<Pair<String, String>>()   // 标题 to 链接
        for (n in nodes(chapterDoc, site.ruleChapter.list)) {
            val chHref = urlOf(n, site.ruleChapter.href)
            if (chHref.isEmpty()) continue
            // 章节链接用站点根地址解析：站上常写 book/109101/3065.html（无前导斜杠），
            // 用详情页地址当基准会拼成 /book/109101/book/109101/3065.html
            chapters.add(value(n, site.ruleChapter.name) to absolute(site.url, chHref))
        }
        chapterIndexMap = chapters.mapIndexed { i, it -> it.second to i }.toMap()
        chapterTotal = chapters.size
        // 兜底：HTML 页面里若把章节塞进 JS 变量（如 chapterListHtml），解码后再试一次
        if (chapters.isEmpty() && doc is org.jsoup.nodes.Element) {
            for (vn in listOf("chapterListHtml", "chapterList", "catalogHtml", "tocHtml")) {
                val alt = decodeEncodedVar(doc, vn) ?: continue
                val found = collectChapters(alt as org.jsoup.nodes.Element)
                if (found.isNotEmpty()) {
                    chapters.addAll(found)
                    Log.i(TAG, "[detail] 兜底取到章节：变量 $vn ${found.size} 条")
                    break
                }
            }
        }
        Log.i(TAG, "[detail] $title 章节=${chapters.size}")

        return when (site.tag) {
            "manga" -> {
                val list = chapters.map {
                    CommicChapter(chapterId = pack(key, it.second), title = it.first, from = key)
                }
                Result.get().msg("success")
                    // 简介兜底转纯文本：有的站 ruleDetail.intro 用了 @html，会把标签原样显示出来
                    .commicChapterData(ChapterList(chapterList = list, from = key, descs = htmlToText(intro)))
                    .string()
            }
            "novel" -> {
                val list = chapters.map {
                    NovelChapter(chapterId = pack(key, it.second), title = it.first, from = key)
                }
                Result.get().msg("success").setNoveChpterData(
                    NovelChpterList(
                        author = "",
                        chapterList = list,
                        cover = absolute(site.url, value(doc, site.ruleDetail.cover)),
                        descs = intro,
                        fictionId = href,
                        fictionType = "",
                        title = title,
                        updateTime = "",
                        from = key
                    )
                ).string()
            }
            else -> {
                // 视频类：章节当作剧集
                val playUrl = chapters.joinToString("#") { it.first + "\$" + pack(key, it.second) }
                val vod = JSONObject().apply {
                    put("vod_id", id)
                    put("vod_name", title)
                    put("vod_pic", absolute(site.url, value(doc, site.ruleDetail.cover)))
                    put("vod_content", intro)
                    put("vod_play_from", key)
                    put("vod_play_url", playUrl)
                }
                JSONObject().put("list", JSONArray().put(vod)).toString()
            }
        }
    }

    // ---------------------------------------------------------------- 搜索

    override fun searchContent(key: String, quick: Boolean): String = searchContent(key, quick, "1")

    override fun searchContent(key: String, quick: Boolean, pg: String): String = try {
        searchInner(key, pg)
    } catch (t: Throwable) {
        // 必须捕获 Throwable：Error（如 NoClassDefFoundError）不会被 Exception 接住
        Log.e(TAG, "[search] ${t.javaClass.name}: ${t.message}")
        emptyListJson()
    }

    private fun searchInner(key: String, pg: String): String {
        Log.i(TAG, "---搜索开始 key=$key pg=$pg---")
        val page = pg.toIntOrNull() ?: 1
        val list = JSONArray()
        for (site in sites) {
            if (site.search.isEmpty()) continue
            curBase = site.url
            try {
                val path = expandTemplate(site.search, site)
                    .replace("{{key}}", URLEncoder.encode(key, "UTF-8"))
                    .replace("{{page}}", page.toString())
                    .replace("{page}", page.toString())
                val page = fetchPage(absolute(site.url, expandTemplate(path, site)), allowRender = false) ?: continue
            val doc: Any = page
                val rc = if (site.ruleSearch.list.isNotBlank()) site.ruleSearch else site.ruleCategory
                for (n in nodes(doc, rc.list)) {
                    val href = urlOf(n, rc.href)
                    if (href.isEmpty()) continue
                    val itemName = value(n, rc.name)
                    // AMP 页面里会混进 <template> 占位行（{{ name }} / {{ cartoon_id }}），跳过
                    if (itemName.contains("{{") || href.contains("{{")) continue
                    list.put(JSONObject().apply {
                        put("vod_id", vodIdOf(site, absolute(site.url, href)))
                        put("vod_name", itemName)
                        put("vod_pic", absolute(site.url, value(n, rc.cover)))
                        put("vod_remarks", value(n, rc.remark))
                        put("vod_tag", site.tag)
                    })
                }
            } catch (e: UnsupportedEncodingException) {
                Log.e(TAG, "---搜索异常-"+e.message)
            }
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

    // ---------------------------------------------------------------- 阅读/播放

    override fun playerContent(flag: String, id: String, vipFlags: List<String>): String = try {
        playerInner(id)
    } catch (e: Throwable) {
        Log.e(TAG, "[reader] 异常：${e.javaClass.simpleName} ${e.message}")
        Result.error("正文解析异常：${e.message}")
    }

    private fun playerInner(id: String): String {
        val (key, href) = unpack(id)
        val site = sites.firstOrNull { it.key == key } ?: return Result.error("未找到站点")
        curBase = site.url
        curBase = href
        val page = fetchPage(href) ?: return Result.error("章节加载失败")
        val doc: Any = page

        return when (site.tag) {
            "manga" -> {

                Log.i(TAG, "开始解析图片。。。。")
                val src = site.ruleContent.src
                // 含 JS 的图片规则：先求值成 HTML，再从 img 标签里取地址
                val images: List<String> = if (src.contains("@js:") || src.contains("<js>")) {
                    // 章节 URL 可能带/不带域名，做一次后缀匹配兜底
                    // 播放用的可能是章节接口地址，里面带 chapter_id=[di576hua-1793254980]
                    val token = Regex("chapter_id=\\[([^\\]]+)\\]").find(href)?.groupValues?.get(1)
                    val idx = chapterIndexMap[href]
                        ?: chapterIndexMap.entries.firstOrNull {
                            href.endsWith(it.key) || it.key.endsWith(href)
                        }?.value
                        ?: token?.let { t ->
                            chapterIndexMap.entries.firstOrNull { t.isNotEmpty() && it.key.contains(t) }?.value
                        }
                        ?: 0
                    Log.i(TAG, "[reader] 章节定位 map=${chapterIndexMap.size} idx=$idx href=$href")
                    val total = if (chapterTotal > 0) chapterTotal else (idx + 1)
                    val srcPatched = src
                        .replace(Regex("chapter\\.index"), idx.toString())
                        .replace(Regex("book\\.totalChapterNum"), total.toString())
                    if (srcPatched != src) Log.i(TAG, "[reader] 注入 chapter.index=$idx total=$total")
                    val html = value(doc, srcPatched)
                    Log.i(TAG, "[reader] js 图片规则输出 ${html.length} 字节")
                    org.jsoup.Jsoup.parse(html).select("img").mapNotNull { el ->
                        val raw = el.attr("src").ifEmpty { el.attr("data-src") }
                        // 规则把 headers 拼在地址后面：url,{"headers":"..."}
                        val url = raw.substringBefore(",{\"headers\"").trim()
                        if (url.isEmpty()) null else absolute(site.url, url)
                    }.distinct()
                } else {
                    nodes(doc, src).map { asText(it) }
                        .map { absolute(site.url, it) }
                        .filter { it.isNotEmpty() }
                        .distinct()
                }
                if (images.isEmpty()) return Result.error("未找到图片")
                Log.i(TAG, "[reader] 图片=${images.size}")
                Result.get().setCommicPageData(
                    ChapterData(chapterId = id, code = 200, data = ArrayList(images), msg = "", count = images.size)
                ).msg("success").url("").parse(0)
                    // Referer 用"当前章节页"，不用站点根：像 dm5 这类 CDN 会校验完整来源页
                    .header(mapOf("Referer" to href, "User-Agent" to UA))
                    .string()
            }
            "novel" -> {
                val html = value(doc, site.ruleContent.body)
                val text = htmlToText(html)
                if (text.isEmpty()) return Result.error("正文为空")
                Result.get().setNovelPagesData(
                    NovelContent(code = 200, count = 1, data = listOf(text), msg = "")
                ).msg("success").url("").parse(0).header(emptyMap()).string()
            }
            else -> Result.get().url("").parse(0)
                .header(mapOf("Referer" to site.url, "User-Agent" to UA))
                .string()
        }
    }

    // ---------------------------------------------------------------- 工具

    /** 阅读的 URL 选项语法：url,{"method":"POST","body":"..."} */
    private data class Spec(val url: String, val post: Boolean, val body: String)

    private fun spec(raw: String): Spec {
        val i = raw.indexOf(",{")
        if (i < 0) return Spec(raw, false, "")
        val u = raw.substring(0, i)
        return try {
            // 阅读的选项常用单引号，JSONObject 只吃双引号，这里做一次宽松归一
            val optText = raw.substring(i + 1).replace('\'', '"')
            val o = JSONObject(optText)
            Spec(u, o.optString("method").equals("POST", true), o.optString("body"))
        } catch (e: Exception) {
            Spec(u, false, "")
        }
    }

    /**
     * 取内容：HTML 返回 Element，JSON 返回 JSONObject/JSONArray。
     * 用 ignoreContentType(true) 才能拿 JSON（否则 Jsoup 报 content type 错误）。
     */
    /** OkHttp/Header 不接受非 ASCII，URL 里的中文必须百分号编码 */
    private fun encodeUrl(raw: String): String {
        val sb = StringBuilder(raw.length + 16)
        for (ch in raw) {
            if (ch.code in 0x21..0x7E) {
                sb.append(ch)
            } else {
                for (b in ch.toString().toByteArray(Charsets.UTF_8)) {
                    sb.append('%').append("%02X".format(b))
                }
            }
        }
        return sb.toString()
    }

    private fun load(raw: String): Any? {
        val sp = spec(raw)
        if (sp.url.isBlank()) {
            Log.e(TAG, "[fetch] 空 URL（规则里缺少地址）")
            return null
        }
        val body = try {
            val safeUrl = encodeUrl(sp.url)
            val rb = okhttp3.Request.Builder()
                .url(safeUrl)
                .header("User-Agent", UA)
                .header("Referer", safeUrl)
            if (sp.post) {
                rb.post(
                    okhttp3.RequestBody.create(
                        "application/x-www-form-urlencoded; charset=UTF-8".toMediaTypeOrNull(),
                        sp.body
                    )
                )
            }
            if (safeUrl != sp.url) Log.i(TAG, "[encode] $safeUrl")
            val logInfo = if (sp.post) "${sp.url} [POST] ${sp.body.take(120)}" else sp.url
            // 调试：把最近一次响应落盘，方便对着真实 DOM 改规则
            // adb pull /sdcard/Download/catvod_dump.html
            client.newCall(rb.build()).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                Log.i(TAG, "[fetch] $logInfo ${resp.code} len=${text.length}")
                if (text.length > 200) dump(text)
                text
            }
        } catch (e: Exception) {
            Log.e(TAG, "[fetch] ${sp.url} : ${e.message}")
            return null
        }
        lastBody = body
        val t = body.trimStart()
        return try {
            when {
                t.startsWith("{") -> JSONObject(body)
                t.startsWith("[") -> JSONArray(body)
                else -> Jsoup.parse(body, sp.url)
            }
        } catch (e: Exception) {
            Jsoup.parse(body, sp.url)
        }
    }

    /** 规则求值：统一交给 AnalyzeRule（内部按 HTML/JSON/XPath/JS 分流） */
    /** 用无窗口 WebView 渲染页面，返回渲染后的 HTML（SPA 站点用） */
    protected fun renderHtml(url: String, referer: String): String? {
        val ctx = context ?: return null
        var wv: CustomWebView? = null
        val latch = java.util.concurrent.CountDownLatch(1)
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            try {
                wv = CustomWebView.create(ctx, UA)
            } catch (t: Throwable) {
                Log.e(TAG, "[render] 创建 WebView 失败：${t.message}")
            } finally {
                latch.countDown()
            }
        }
        try { latch.await(8, java.util.concurrent.TimeUnit.SECONDS) } catch (t: Throwable) {}
        val web = wv ?: return null
        return try {
            val r = web.syncStart(
                key = "jsonrule",
                from = "jsonrule",
                headers = hashMapOf("User-Agent" to UA, "Referer" to referer),
                url = url
            )
            Log.i(TAG, "[render] $url -> ${r.html.length} 字节 success=${r.isSuccess}")
            r.html.ifBlank { null }
        } catch (t: Throwable) {
            Log.e(TAG, "[render] 失败：${t.message}")
            null
        } finally {
            // WebView 的所有方法都必须在主线程调用
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                // syncStart 内部已 stop，这里只回收，避免对已销毁的 WebView 再操作
                try { web.destroy() } catch (t: Throwable) {}
            }
        }
    }

    /** 取页面：需要渲染就用 WebView，否则直接请求 */
    private fun fetchPage(url: String, allowRender: Boolean = true): String? {
        val site = sites.firstOrNull { it.url.isNotBlank() && url.startsWith(it.url.substringBefore("/", "http://x")) }
            ?: sites.firstOrNull()
        if (allowRender && site?.render == true) {
            renderHtml(url, site.url)?.let { lastBody = it; return it }
        }
        return load(url)?.let { lastBody }
    }

    /** 取 URL 规则：走 AnalyzeRule 的 isUrl=true（阅读就是这么做的），由它处理相对路径 */
    private fun urlOf(root: Any, rule: String): String {
        if (rule.isBlank()) return ""
        return try {
            com.github.catvod.spider.legado.AnalyzeRule(
                com.github.catvod.spider.legado.RuleData()
            )
                .setContent(if (lastBody.isNotBlank()) lastBody else root, curBase)
                .setBaseUrl(curBase)
                .getStringList(rule, root, true)
                ?.firstOrNull()
                .orEmpty()
        } catch (t: Throwable) {
            Log.e(TAG, "[url] $rule -> ${t.javaClass.simpleName} ${t.message}")
            ""
        }
    }

    private fun nodes(root: Any, ruleIn: String): List<Any> {
        var rule = ruleIn.trim()
        // 阅读里规则前加 "-" 表示取反；我们没有实现取反，先按普通选择器处理
        if (rule.startsWith("-")) rule = rule.substring(1).trim()
        if (rule.isBlank()) return emptyList()
        // 形如 <js>...java.getElements("选择器")...</js>：把 JS 里的选择器提出来直接求值
        if (rule.contains("java.getElements")) {
            val sels = Regex("java\\.getElements\\(\\s*\"([^\"]+)\"\\s*\\)")
                .findAll(rule).map { it.groupValues[1] }.toList()
            if (sels.isNotEmpty()) {
                val out = ArrayList<Any>()
                for (sel in sels) {
                    out.addAll(getElementsBySelector(sel))
                }
                Log.i(TAG, "[nodes] java.getElements 提取选择器=${sels.size} 命中=${out.size}")
                if (out.isNotEmpty()) return out
            }
        }
        // 其余含 JS 的规则：求值成 HTML 再取元素
        if (rule.contains("@js:") || rule.contains("<js>")) {
            val list = value(root, rule)
            if (list.isBlank()) return emptyList()
            return org.jsoup.Jsoup.parse(list).body()?.children()?.toList<Any>() ?: emptyList()
        }
        return try {
            com.github.catvod.spider.legado.AnalyzeRule(
                com.github.catvod.spider.legado.RuleData()
            )
                .setContent(if (lastBody.isNotBlank()) lastBody else root, curBase)
                .setBaseUrl(curBase)
                .getElements(rule)
        } catch (t: Throwable) {
            Log.e(TAG, "[nodes] $rule -> ${t.javaClass.simpleName} ${t.message}")
            emptyList()
        }
    }

    /** 用 AnalyzeRule 按选择器取元素（支持 && / || 组合） */
    private fun getElementsBySelector(selector: String): List<Any> = try {
        com.github.catvod.spider.legado.AnalyzeRule(
            com.github.catvod.spider.legado.RuleData()
        )
            .setContent(if (lastBody.isNotBlank()) lastBody else lastBody, curBase)
            .setBaseUrl(curBase)
            .getElements(selector)
    } catch (t: Throwable) {
        Log.e(TAG, "[nodes] selector=$selector -> ${t.javaClass.simpleName} ${t.message}")
        emptyList()
    }

    private fun value(root: Any, rule: String): String {
        if (rule.isBlank()) return ""
        // 与阅读一致：始终传"响应原文 + 请求 URL"，由 AnalyzeRule 决定怎么解析
        val content: Any = if (lastBody.isNotBlank()) lastBody else root
        return try {
            com.github.catvod.spider.legado.AnalyzeRule(
                com.github.catvod.spider.legado.RuleData()
            )
                .setContent(content, curBase)
                .setBaseUrl(curBase)
                .getString(rule, root, false)
        } catch (t: Throwable) {
            Log.e(TAG, "[rule] $rule -> ${t.javaClass.simpleName} ${t.message}")
            ""
        }
    }

    private fun rawOf(node: Any): String = when (node) {
        is org.jsoup.nodes.Element -> node.outerHtml()
        else -> node.toString()
    }

    private fun asText(node: Any): String = when (node) {
        is org.jsoup.nodes.Element -> node.text()
        is JSONObject -> node.optString("text").ifEmpty { node.toString() }
        JSONObject.NULL -> ""
        else -> node.toString()
    }

    /** 信任所有证书：PC 引擎走代理时证书会被网关替换（jsoup 1.11 不支持自定义 SSL，改用 OkHttp） */
    private val client: okhttp3.OkHttpClient by lazy {
        val tm = object : javax.net.ssl.X509TrustManager {
            override fun checkClientTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
        }
        val sslCtx = javax.net.ssl.SSLContext.getInstance("TLS")
        sslCtx.init(null, arrayOf<javax.net.ssl.TrustManager>(tm), java.security.SecureRandom())
        okhttp3.OkHttpClient.Builder()
            .sslSocketFactory(sslCtx.socketFactory, tm)
            .hostnameVerifier { _, _ -> true }
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    /** 通用章节抽取：a[attr] / 文本，兼容常见编码章节结构 */
    private fun collectChapters(root: org.jsoup.nodes.Element): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        for (el in root.select("ul.con li a, li a[attr], li a[href]")) {
            val href = el.attr("attr").ifEmpty { el.attr("href") }
            if (href.isEmpty() || href.startsWith("javascript")) continue
            val name = el.attr("chapterName").ifEmpty { el.text() }.trim()
            if (name.isEmpty()) continue
            out.add(name to href)
        }
        return out
    }

    /**
     * 从 JS 变量取被编码的 HTML：var chapterListHtml = "%3cdiv...%u76ee%u5f55";
     * 先还原 %uXXXX（中文），再做 URL 解码。
     */
    private fun decodeEncodedVar(doc: Any, varName: String): Any? {
        Log.i(TAG, "[decodeEncodedVar]--------------")
        val raw = rawOf(doc)
        // 页面里通常先 var x = ''; 再 x = "真实数据"; —— 取最长的那次赋值
        val re = Regex(varName + "\\s*=\\s*[\"']([^\"']*)[\"']")
        var text = re.findAll(raw).map { it.groupValues[1] }.maxByOrNull { it.length } ?: return null
        if (text.isEmpty()) return null
        text = Regex("%u([0-9a-fA-F]{4})").replace(text) { g ->
            g.groupValues[1].toInt(16).toChar().toString()
        }
        text = try {
            java.net.URLDecoder.decode(text, "UTF-8")
        } catch (e: Exception) {
            text
        }
        Log.i(TAG, "[detail] 解码变量 $varName 长度=${text.length}")
        return org.jsoup.Jsoup.parse(text, "")
    }


    /** 调试落盘：最近一次响应正文（失败静默） */
    private fun dump(text: String) {
        try {
            java.io.File("/sdcard/Download/catvod_dump.html").writeText(text)
        } catch (e: Throwable) {
            // 无权限或路径不存在时忽略
        }
    }

    /** 展开 URL 里的 {{表达式}}（bhost() 之类），key/page 由调用方先替换 */
    private fun expandTemplate(raw: String, site: SiteRule): String {
        if (!raw.contains("{{")) return raw
        return Regex("\\{\\{(.+?)\\}\\}").replace(raw) { m ->
            val token = m.groupValues[1].trim()
            if (token == "key" || token == "page") m.value
            else JsEval.evalWithLib(token, site.jsLib, site.url)
        }
    }

    /** 阅读用 {{page}}，老写法用 {page}，两种都替换，且先替换双花括号 */
    private fun fillPage(raw: String, page: Int): String =
        raw.replace("{{page}}", page.toString()).replace("{page}", page.toString())

    private fun absolute(base: String, rawUrl: String): String {
        // 规则取到的可能是多行文本，URL 只取第一行并去掉空白
        val url = rawUrl.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        if (url.isBlank()) return ""
        // 带选项语法时只处理前面的 URL 部分
        val i = url.indexOf(",{")
        if (i >= 0) return absolute(base, url.substring(0, i)) + url.substring(i)
        if (url.startsWith("http")) return url
        // 协议相对地址：//m.dongmanmanhua.cn/xxx → https://m.dongmanmanhua.cn/xxx
        if (url.startsWith("//")) return "https:$url"
        val b = base.trimEnd('/')
        return if (url.startsWith("/")) b + url else "$b/$url"
    }

    protected fun pack(key: String, href: String) = "$key@@$href"

    protected fun unpack(id: String): Pair<String, String> {
        val i = id.indexOf("@@")
        return if (i < 0) "" to id else id.substring(0, i) to id.substring(i + 2)
    }

    /**
     * HTML → 纯文本，**保留段落换行**。
     *
     * 注意不能用 Jsoup 的 Element.text()：它会把所有空白（含换行）压成一个空格，
     * 结果整章正文变成一坨、阅读器里"换行全没了"。这里改用 wholeText()，
     * 再把空行/连续空白规整掉。
     */
    private fun htmlToText(html: String): String {
        if (html.isBlank()) return ""
        val withBreaks = html.replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("(?i)</p>"), "\n")
            .replace(Regex("(?i)</div>"), "\n")
        val raw = Jsoup.parse(withBreaks).body().wholeText()
        return raw.split("\n")
            .map { it.replace('\u00a0', ' ').replace(Regex("[ \t]+"), " ").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    /**
     * browserPlay / webBook 这类"点了直接交给浏览器打开"的站点，vod_id 必须是**裸 URL**：
     * App 会拿它去 toParseWeb()/toWeb()，如果带 `key@@` 前缀就打不开了。
     */
    private fun vodIdOf(site: SiteRule, url: String): String =
        if (site.tag == "browserPlay" || site.tag == "webBook") url else pack(site.key, url)

    private fun emptyListJson(): String = """{"list":[]}"""

    companion object {
        private const val TAG = "JsonRuleSpider"

        /** 进程级规则缓存：避免每个 spider 实例重复读文件+解析 */
        private const val UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

    }
}
