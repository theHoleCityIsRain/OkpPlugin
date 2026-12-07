package com.github.catvod.spider

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import com.github.catvod.bean.Result
import com.github.catvod.crawler.Spider
import com.github.catvod.bean.ChapterData
import com.github.catvod.bean.ChapterList
import com.github.catvod.bean.CommicChapter
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.util.regex.Pattern

class AcgSpider : Spider() {
    val CommicAcg="https://se8.us/index.php"
    // 1. 声明需要释放的资源（改为可空类型，方便destroy置空）
    private var context: Context? = null // 持有上下文引用，需销毁


    /**
     * 初始化插件：设置全局请求头
     */
    override fun init(context: Context) {
        super.init(context)
        this.context = context // 保存上下文引用
        Log.e("HmSpider", "初始化完成，实例Hash：${this.hashCode()}")
    }

    /**
     * 核心：重写destroy方法，释放所有资源
     */
    override fun destroy() {
        super.destroy()
        Log.e("HmSpider", "开始销毁资源，实例Hash：${this.hashCode()}")
        // 3. 释放上下文引用（避免内存泄漏）
        context = null

        // 4. 清空父类的siteKey

        Log.e("HmSpider", "销毁完成，所有资源已置空")
    }
    data class CategoryItem(
        // 分类跳转链接（<a> 标签的 href 属性）
        val categoryUrl: String,
        // 分类名称（<a> 标签的文本内容）
        val categoryName: String
    )
    /**
     * 1. 首页分类数据：返回分类列表 JSON
     */
    @SuppressLint("SuspiciousIndentation")
    override fun homeContent(filter: Boolean): String {
        val result = JSONObject()
        val categoryList = JSONArray() // 分类列表
        val filters = JSONObject()  // 筛选条件（核心修改：从JSONArray改为JSONObject）
        val listItem = JSONArray()      // 首页内容列表
        val url= "$CommicAcg/category/"
        Log.e("homeContent",url)
        val document=Jsoup.connect(url)
            .userAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/120.0.0.0 Safari/537.36")
            .get()
//        val document: Document = Jsoup.parse(resultData)

        // 3. 核心：提取所有 class="cate-item" 的 <li> 并转换为 CategoryItem 列表
        // 选择器 "li.cate-item" 精准匹配 class 为 cate-item 的 <li> 元素
        val categoryItemList: List<CategoryItem> = document.select("li.cate-item")
            .map { cateLiElement: Element ->
                // 从 <li> 子元素中提取 <a> 标签（核心子元素）
                val aElement = cateLiElement.selectFirst("a")

                // 安全提取属性和文本，避免空指针（使用 ?: 设默认值）
                val categoryUrl = aElement?.attr("href") ?: ""
                val categoryName = aElement?.text() ?: ""

                // 构建实体对象并返回
                CategoryItem(
                    categoryUrl = categoryUrl,
                    categoryName = categoryName
                )
            }
        categoryItemList.forEachIndexed { index, x ->
            if(index<3)
                return@forEachIndexed
            val category = JSONObject().apply {
                put("type_id",x.categoryUrl) // 分类ID建议用数字（通用规范）
                put("type_name", x.categoryName)    // 分类名称
                put("type_en", x.categoryUrl)      // 可选：英文标识（部分解析器要求）
            }
            categoryList.put(category)
        }

        // 组装最终返回结果（标准字段）
        result.put("class", categoryList)  // 分类列表（必填）
        result.put("list", listItem)       // 内容列表（必填）
        result.put("filters", filters)     // 筛选条件（必填，格式修改）
        result.put("code", 200)            // 状态码（通用规范，成功=200）
        result.put("msg", "success")       // 提示信息（可选）

        Log.e("homeContent", "返回数据：${result.toString(2)}") // 格式化打印，方便调试
        return result.toString()
    }


    /**
     * 对应 class="common-comic-item" 的 <div> 元素实体类
     * 封装漫画的核心信息
     */
    data class ComicItem(
        // 漫画详情页链接（<a class="cover"> 的 href 属性）
        val comicDetailUrl: String,
        // 漫画标题（<p class="comic__title"> 下 <a> 标签的文本）
        val comicTitle: String,
        // 漫画封面图片链接（优先取 data-original，无则取 src）
        val coverImageUrl: String,
        // 漫画简介（<p class="comic-feature"> 的文本）
        val comicFeature: String,
        // 漫画更新信息（<p class="comic-update"> 的完整文本）
        val comicUpdateInfo: String,
        // 漫画人气数据（<p class="comic-count"> 的文本）
        val comicPopularity: String
    )
    /**
     * 2. 分类影视列表：返回指定分类、页码的影视数据 JSON
     */
    override fun categoryContent(
        tid: String,
        pg: String,
        filter: Boolean,
        extend: HashMap<String, String>
    ): String {
        Log.e("categoryContent", "请求参数：tid=$tid, pg=$pg, extend=$extend")
        try {
            // 1. 处理参数（防空+类型转换）
            val pageNum = pg.toIntOrNull() ?: 1 // 页码默认1
            val categoryUrl = "${tid}page/$pageNum"
            Log.e("categoryContent", "请求URL：$categoryUrl")
            val data= Jsoup.connect(categoryUrl)
                .userAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/120.0.0.0 Safari/537.36")
                .get()
            // 2. 调用接口获取数据（空安全处理）
            Log.e("categoryContent", "获取data：$data")
            val result = JSONObject().apply {
                put("code", 200)       // 标准状态码：成功=200
                put("msg", "success")  // 提示信息
                put("list", JSONArray()) // 默认空数组（避免null）
                put("page", pageNum)   // 当前页码（数字类型）
                put("pagecount", 0)    // 总页数（默认0）
                put("limit", 0)        // 每页条数（默认0）
                put("total", 0)        // 总条数（默认0）
            }


            // 3. 核心：提取所有 class="common-comic-item" 的 <div> 并转换为 ComicItem 列表
            // 选择器 "div.common-comic-item" 精准匹配目标 <div> 元素
            val comicItemList: List<ComicItem> = data.select("div.common-comic-item")
                .map { comicDivElement: Element ->
                    // 分步提取各个字段，使用 Kotlin 安全调用和 Elvis 操作符避免空指针
                    // 3.1 提取漫画详情链接（<a class="cover"> 的 href 属性）
                    val comicDetailUrl = comicDivElement.selectFirst("a.cover")?.attr("href") ?: ""

                    // 3.2 提取漫画标题（<p class="comic__title"> 下 <a> 标签的文本）
                    val comicTitle = comicDivElement.selectFirst("p.comic__title a")?.text() ?: ""

                    // 3.3 提取封面图片链接（优先 data-original 懒加载属性，无则取 src 属性）
                    val imgElement = comicDivElement.selectFirst("a.cover img.lazy")
                    val coverImageUrl = when {
                        imgElement?.hasAttr("data-original") == true -> imgElement.attr("data-original")
                        else -> imgElement?.attr("src") ?: ""
                    }

                    // 3.4 提取漫画简介（<p class="comic-feature"> 的文本）
                    val comicFeature = comicDivElement.selectFirst("p.comic-feature")?.text() ?: ""

                    // 3.5 提取更新信息（<p class="comic-update"> 的完整文本，自动拼接子标签内容）
                    val comicUpdateInfo = comicDivElement.selectFirst("p.comic-update")?.text() ?: ""

                    // 3.6 提取人气数据（<p class="comic-count"> 的文本）
                    val comicPopularity = comicDivElement.selectFirst("p.comic-count")?.text() ?: ""

                    // 3.7 构建 ComicItem 实体对象并返回
                    ComicItem(
                        comicDetailUrl = comicDetailUrl,
                        comicTitle = comicTitle,
                        coverImageUrl = coverImageUrl,
                        comicFeature = comicFeature,
                        comicUpdateInfo = comicUpdateInfo,
                        comicPopularity = comicPopularity
                    )
                }

            // 3. 解析数据（非空处理）
            comicItemList?.takeIf { it.isNotEmpty() }?.let { resultList ->
                val videoList = JSONArray()
                // 遍历构造视频数据（改用JSONObject避免Vod对象映射问题）
                resultList.forEach { item ->
                    val vod = JSONObject().apply {
                        put("vod_id", item.comicDetailUrl ?: "")       // 视频ID（必填，空值占位）
                        put("vod_pic", item.coverImageUrl ?: "")       // 封面图（必填）
                        put("vod_name", item.comicTitle ?: "")    // 名称（必填）
                        put("vod_year", item.comicPopularity ?: "") // 年份/更新时间（可选）
                        put("vod_tag", "manga")              // 标签（可选）
                        put("vod_remarks", item.comicUpdateInfo+"/"+item.comicFeature)               // 备注（如连载状态，可选）
                        put("vod_play_url", "")              // 播放地址（必填，空值占位）
                    }
                    videoList.put(vod)
                }

                // 4. 封装有效数据（标准字段）
                val pageCount = 10000 // 实际需从接口解析，此处先模拟
                val total = 10000     // 实际需从接口解析
                result.apply {
                    put("list", videoList)          // 视频列表
                    put("page", pageNum)            // 当前页码（数字）
                    put("pagecount", pageCount)     // 总页数（数字）
                    put("limit", videoList.length())// 本次返回条数
                    put("total", total)             // 总条数
                }
            }

            Log.e("categoryContent", "返回数据：${result.toString(2)}")
            return result.toString()

        } catch (e: Exception) {
            // 5. 异常处理（返回标准错误格式）
            Log.e("categoryContent", "分类列表请求失败", e)
            return JSONObject().apply {
                put("code", 500)
                put("msg", "请求失败：${e.message}")
                put("list", JSONArray())
                put("page", pg.toIntOrNull() ?: 1)
                put("pagecount", 0)
                put("limit", 0)
                put("total", 0)
            }.toString()
        }
    }
    data class ChapterItem(
        // 章节详情页链接
        val chapterUrl: String,
        // 章节名称（去除多余空白）
        val chapterName: String,
        // 章节ID（从 <li> class 中提取）
        val chapterId: String
    )
    private fun extractChapterIdFromClass(classStr: String): String {
        // 定义正则表达式：匹配 chapter- 后跟一串数字的格式
        val pattern = Pattern.compile("chapter-(\\d+)")
        val matcher = pattern.matcher(classStr)
        // 找到匹配项则返回数字部分，否则返回空字符串
        return if (matcher.find()) {
            matcher.group(1) ?: ""
        } else {
            ""
        }
    }
    override fun detailContent(ids: List<String>): String {
        // 空ID校验
        if (ids.isNullOrEmpty()) {
            return Result.error("参数为空") // 返回标准错误格式
        }
        val vodId = ids[0] // 取第一个ID
        Log.e("detailContent", "请求Id：$vodId")

        return try {

            val data= Jsoup.connect(vodId)
                .userAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/120.0.0.0 Safari/537.36")
                .get()
            Log.e("detailContent", "获取数据：$data")
            val desc=data.select("p.intro").text()
            // 3. 核心：提取所有目标 <li> 并转换为 ChapterItem 章节列表
            // 选择器 "li.j-chapter-item" 精准匹配包含 j-chapter-item 类的 <li> 元素（核心选择器）
            val chapters: List<ChapterItem> = data.select("li.j-chapter-item")
                .map { chapterLiElement: Element ->
                    // 3.1 提取章节链接（<a class="j-chapter-link"> 的 href 属性）
                    val chapterUrl = chapterLiElement.selectFirst("a.j-chapter-link")?.attr("href") ?: ""

                    // 3.2 提取章节名称（去除首尾空白、换行符，压缩中间多余空格）
                    val chapterRawName = chapterLiElement.selectFirst("a.j-chapter-link")?.text() ?: ""
                    val chapterName = chapterRawName.trim().replace("\\s+".toRegex(), " ")

                    // 3.3 提取章节ID（从 <li> 的 class 中匹配 chapter-xxx 格式，提取数字部分）
                    val chapterId = extractChapterIdFromClass(chapterLiElement.attr("class"))

                    // 3.4 构建 ChapterItem 实体对象并返回
                    ChapterItem(
                        chapterUrl = chapterUrl,
                        chapterName = chapterName,
                        chapterId = chapterId
                    )
                }
            // 构建漫画章节数据
            val chapterData = if (data != null) {
                val chapterList = ArrayList<CommicChapter>()
                // 转换章节列表
                chapters?.forEach {
                    if (!chapterList.map { it.chapterId }.contains(it.chapterId)) {
                        runCatching {
                            chapterList.add(CommicChapter(chapterId =it.chapterUrl, title = it.chapterName, from = "acg" ))
                        }
                    }
                }
                // 初始化ChapterList并赋值
                ChapterList(chapterList = chapterList, from = "acg", descs =desc)
            } else {
                // 数据为空时返回空的ChapterList
                ChapterList(chapterList = emptyList(), from = "acg", descs =desc)
            }
            // 构建Result并传入漫画章节数据
            Result.get()
                .msg("success") // 成功提示
                .commicChapterData(chapterData) // 设置漫画章节数据
                .string() // 转换为JSON字符串

        } catch (e: Exception) {
            // 异常捕获，返回错误信息
            Log.e("detailContent", "获取漫画详情失败", e)
            Result.error("获取详情失败：${e.message ?: "未知错误"}")
        }
    }

    /**
     * 4. 搜索数据（无页码）：调用带页码的重载方法
     */
    override fun searchContent(key: String, quick: Boolean): String {
        return searchContent(key, quick, "1")
    }

    /**
     * 4. 搜索数据（带页码）：返回关键词搜索结果 JSON
     */
    override fun searchContent(key: String, quick: Boolean, pg: String): String {
        try {
            // 1. 处理参数（防空+类型转换）
            val pageNum = pg.toIntOrNull() ?: 1 // 页码默认1
            val categoryUrl = "https://se8.us/index.php/search?key=$key/$pageNum"
            Log.e("categoryContent", "请求URL：$categoryUrl")
            val data= Jsoup.connect(categoryUrl)
                .userAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/120.0.0.0 Safari/537.36")
                .get()
            // 2. 调用接口获取数据（空安全处理）
            Log.e("categoryContent", "获取data：$data")
            val result = JSONObject().apply {
                put("code", 200)       // 标准状态码：成功=200
                put("msg", "success")  // 提示信息
                put("list", JSONArray()) // 默认空数组（避免null）
                put("page", pageNum)   // 当前页码（数字类型）
                put("pagecount", 0)    // 总页数（默认0）
                put("limit", 0)        // 每页条数（默认0）
                put("total", 0)        // 总条数（默认0）
            }


            // 3. 核心：提取所有 class="common-comic-item" 的 <div> 并转换为 ComicItem 列表
            // 选择器 "div.common-comic-item" 精准匹配目标 <div> 元素
            val comicItemList: List<ComicItem> = data.select("div.common-comic-item")
                .map { comicDivElement: Element ->
                    // 分步提取各个字段，使用 Kotlin 安全调用和 Elvis 操作符避免空指针
                    // 3.1 提取漫画详情链接（<a class="cover"> 的 href 属性）
                    val comicDetailUrl = comicDivElement.selectFirst("a.cover")?.attr("href") ?: ""

                    // 3.2 提取漫画标题（<p class="comic__title"> 下 <a> 标签的文本）
                    val comicTitle = comicDivElement.selectFirst("p.comic__title a")?.text() ?: ""

                    // 3.3 提取封面图片链接（优先 data-original 懒加载属性，无则取 src 属性）
                    val imgElement = comicDivElement.selectFirst("a.cover img.lazy")
                    val coverImageUrl = when {
                        imgElement?.hasAttr("data-original") == true -> imgElement.attr("data-original")
                        else -> imgElement?.attr("src") ?: ""
                    }

                    // 3.4 提取漫画简介（<p class="comic-feature"> 的文本）
                    val comicFeature = comicDivElement.selectFirst("p.comic-feature")?.text() ?: ""

                    // 3.5 提取更新信息（<p class="comic-update"> 的完整文本，自动拼接子标签内容）
                    val comicUpdateInfo = comicDivElement.selectFirst("p.comic-update")?.text() ?: ""

                    // 3.6 提取人气数据（<p class="comic-count"> 的文本）
                    val comicPopularity = comicDivElement.selectFirst("p.comic-count")?.text() ?: ""

                    // 3.7 构建 ComicItem 实体对象并返回
                    ComicItem(
                        comicDetailUrl = comicDetailUrl,
                        comicTitle = comicTitle,
                        coverImageUrl = coverImageUrl,
                        comicFeature = comicFeature,
                        comicUpdateInfo = comicUpdateInfo,
                        comicPopularity = comicPopularity
                    )
                }

            // 3. 解析数据（非空处理）
            comicItemList?.takeIf { it.isNotEmpty() }?.let { resultList ->
                val videoList = JSONArray()
                // 遍历构造视频数据（改用JSONObject避免Vod对象映射问题）
                resultList.forEach { item ->
                    val vod = JSONObject().apply {
                        put("vod_id", item.comicDetailUrl ?: "")       // 视频ID（必填，空值占位）
                        put("vod_pic", item.coverImageUrl ?: "")       // 封面图（必填）
                        put("vod_name", item.comicTitle ?: "")    // 名称（必填）
                        put("vod_year", item.comicPopularity ?: "") // 年份/更新时间（可选）
                        put("vod_tag", "manga")              // 标签（可选）
                        put("vod_remarks", item.comicUpdateInfo+"/"+item.comicFeature)               // 备注（如连载状态，可选）
                        put("vod_play_url", "")              // 播放地址（必填，空值占位）
                    }
                    videoList.put(vod)
                }

                // 4. 封装有效数据（标准字段）
                val pageCount = 10000 // 实际需从接口解析，此处先模拟
                val total = 10000     // 实际需从接口解析
                result.apply {
                    put("list", videoList)          // 视频列表
                    put("page", pageNum)            // 当前页码（数字）
                    put("pagecount", pageCount)     // 总页数（数字）
                    put("limit", videoList.length())// 本次返回条数
                    put("total", total)             // 总条数
                }
            }

            Log.e("categoryContent", "返回数据：${result.toString(2)}")
            return result.toString()

        } catch (e: Exception) {
            // 5. 异常处理（返回标准错误格式）
            Log.e("categoryContent", "分类列表请求失败", e)
            return JSONObject().apply {
                put("code", 500)
                put("msg", "请求失败：${e.message}")
                put("list", JSONArray())
                put("page", pg.toIntOrNull() ?: 1)
                put("pagecount", 0)
                put("limit", 0)
                put("total", 0)
            }.toString()
        }
    }

    @SuppressLint("SuspiciousIndentation")
    override fun playerContent(flag: String, id: String, vipFlags: List<String>): String {
        var pageDatas = ChapterData(chapterId = id, code = 200, data = ArrayList<String>(), msg = "", count = 0)
        try {
            val document= Jsoup.connect(id)
                .userAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/120.0.0.0 Safari/537.36")
                .get()
            // 2. 方式1：使用 class 选择器（推荐，简洁高效）
            // 语法：.类名 （点开头表示筛选指定 class 的元素）
            val picElements = document.select(".rd-article__pic")
            val picUrlList = mutableListOf<String>()

            // 遍历每个 rd-article__pic 实体（Element），提取 img 标签的图片地址
            for (element in picElements) {
                // 从当前 rd-article__pic 元素中筛选子元素 img
                val imgElement = element.selectFirst("img.lazy-read")
                imgElement?.let {
                    // 提取 data-original 或 src 属性值（图片地址）
                    val picUrl = it.attr("data-original") ?: it.attr("src")
                    if (picUrl.isNotBlank()) {
                        picUrlList.add(picUrl)
                    }
                }
            }
            picUrlList.forEach {
                (pageDatas.data as ArrayList<String>).add(it)
            }
            pageDatas.count = pageDatas.data.size
            Log.e("playerContent", pageDatas.toString())
            // 方式1：使用项目封装的Result类（推荐，和项目原有格式统一）
            return Result.get()
                .setCommicPageData(pageDatas)
                .msg("success") // 成功提示
                .url("") // 播放地址（空值兜底，避免播放器报错）
                .parse(0) // 解析标识（0=不解析，1=需要解析）
                .header(emptyMap()) // 请求头（空map兜底）
                .string()

        } catch (e: Exception) {
            // 异常兜底：返回标准错误格式，避免崩溃
            return Result.error("获取播放内容失败：${e.message ?: "未知错误"}")
        }
    }
}
