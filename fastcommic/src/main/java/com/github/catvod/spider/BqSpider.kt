package com.github.catvod.spider
import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import com.androidnetworking.AndroidNetworking
import com.github.catvod.crawler.Spider
import com.github.catvod.bean.ChapterData
import com.github.catvod.bean.ChapterList
import com.github.catvod.bean.Commic91Detail
import com.github.catvod.bean.Commic91List
import com.github.catvod.bean.Commic91Pages
import com.github.catvod.bean.Commic91SearchList
import com.github.catvod.bean.NovelBqURL
import com.github.catvod.bean.extractImageUrlFromCss
import com.github.catvod.bean.novel.common.BqListParseBean
import com.github.catvod.bean.novel.common.BqNovelContent
import com.github.catvod.bean.novel.common.BqParseChpterList
import com.github.catvod.bean.novel.common.BqParseDetail
import com.github.catvod.bean.novel.common.BqParseSearch
import com.github.catvod.bean.novel.common.NovelChapter
import com.github.catvod.bean.novel.common.NovelChpterList
import com.github.catvod.bean.novel.common.NovelContent
import com.google.gson.Gson
import org.json.JSONArray
import org.json.JSONObject

/**
 * CatVod 插件：基于 Spider 抽象类的电影网解析插件（Kotlin 版本）
 * 核心：实现 Spider 的抽象方法，返回指定格式的 JSON 字符串
 */
class BqSpider : Spider() {
    /**
     * 初始化插件：设置全局请求头
     */
    override fun init(context: Context) {
        super.init(context)
    }

    /**
     * 1. 首页分类数据：返回分类列表 JSON
     */
    @SuppressLint("SuspiciousIndentation")
    override fun homeContent(filter: Boolean): String {
        val result = JSONObject()
        val categoryList = JSONArray() // 分类列表
        val filters = JSONObject()  // 筛选条件（核心修改：从JSONArray改为JSONObject）
        val listItem = JSONArray()      // 首页内容列表
        val categoryNames =
            arrayListOf("玄幻", "武侠", "都市", "历史", "网游", "科幻", "女生", "完本", "排行榜");
        val categoryType = arrayListOf(
            "xuanhuan",
            "wuxia",
            "doushi",
            "lishi",
            "wangyou",
            "kehuan",
            "mm",
            "finish",
            "top"
        );
        categoryNames.forEachIndexed { index, name ->
            val category = JSONObject().apply {
                put("type_id", categoryType[index])
                put("type_name", categoryNames[index])    // 分类名称
                put("type_en", categoryType[index])      // 可选：英文标识（部分解析器要求）
            }
            categoryList.put(category)
        }


        // 4. 构造筛选条件（核心修复：标准格式）
        // 5. 组装最终返回结果（标准字段）
        result.put("class", categoryList)  // 分类列表（必填）
        result.put("list", listItem)       // 内容列表（必填）
        result.put("filters", filters)     // 筛选条件（必填，格式修改）
        result.put("code", 200)            // 状态码（通用规范，成功=200）
        result.put("msg", "success")       // 提示信息（可选）
        Log.e("homeContent", "返回数据：${result.toString(2)}") // 格式化打印，方便调试
        return result.toString()
    }
    /**
     * 2. 分类影视列表：返回指定分类、页码的影视数据 JSON
     */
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
            val sort = "/sort?sort=$tid"
            // 1. 处理参数（防空+类型转换）
            val data = AndroidNetworking.get("$NovelBqURL$sort")
                .setUserAgent("Mozilla/5.0 (iPhone; CPU iPhone OS 14_4 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/14.0.2 Mobile/15E148 Safari/604.1")
                .build().executeForString().result.toString()
            val dataresult = Gson().fromJson(data, BqListParseBean::class.java)
            Log.e("categoryContent", "获取data：$data")
            val result = JSONObject().apply {
                put("code", 200)       // 标准状态码：成功=200
                put("msg", "success")  // 提示信息
                put("list", JSONArray()) // 默认空数组（避免null）
                put("page", 1)   // 当前页码（数字类型）
                put("pagecount", 0)    // 总页数（默认0）
                put("limit", 0)        // 每页条数（默认0）
                put("total", 0)        // 总条数（默认0）
            }

            // 3. 解析数据（非空处理）
            dataresult.data?.takeIf { it.isNotEmpty() }?.let { resultList ->
                val videoList = JSONArray()
                // 遍历构造视频数据（改用JSONObject避免Vod对象映射问题）
                resultList.forEach { item ->
                    val vod = JSONObject().apply {
                        put("vod_id", item.id ?: "")       // 视频ID（必填，空值占位）
                        put("vod_name", item.title ?: "")    // 名称（必填）
                        put("vod_year", "") // 年份/更新时间（可选）
                        put("vod_tag", "novel")              // 标签（可选）
                        put("vod_remarks", item.author)               // 备注（如连载状态，可选）
                        put("vod_content", item.intro)               // 备注（如连载状态，可选）
                        put("vod_play_url", "")
                        runCatching {
                            put(
                                "vod_pic",
                                "https://www.bqg1385.top/bookimg/${splitStringByLastThreeChars(item.id).first}/${item.id}.jpg"
                            )       // 封面图（必填）
                        }

                    }
                    videoList.put(vod)
                }

                // 4. 封装有效数据（标准字段）
                val pageCount = 10000 // 实际需从接口解析，此处先模拟
                val total = 10000     // 实际需从接口解析
                result.apply {
                    put("list", videoList)          // 视频列表
                    put("page", 1)            // 当前页码（数字）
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


    override fun detailContent(ids: List<String>): String {
        // 空ID校验
        if (ids.isNullOrEmpty()) {
            return com.github.catvod.bean.Result.error("参数为空") // 返回标准错误格式
        }
        val vodId = ids[0] // 取第一个ID
        Log.e("detailContent", "请求Id：$vodId")

        val url = "/book?id=$vodId"
        return try {
            val resultData = AndroidNetworking.get("$NovelBqURL$url")
                .setUserAgent("Mozilla/5.0 (iPhone; CPU iPhone OS 14_4 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/14.0.2 Mobile/15E148 Safari/604.1")
                .build().executeForString().result.toString()
            val dataresult = Gson().fromJson(resultData, BqParseDetail::class.java)

            val chapterResult = AndroidNetworking.get("$NovelBqURL/booklist?id=${dataresult.dirid}")
                .setUserAgent("Mozilla/5.0 (iPhone; CPU iPhone OS 14_4 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/14.0.2 Mobile/15E148 Safari/604.1")
                .build().executeForString().result.toString()
            val chapters = Gson().fromJson(chapterResult, BqParseChpterList::class.java)
            Log.e("detailContent", "获取网页数据：$resultData")
            Log.e("detailContent", "获取章节数据：$chapterResult")
            // 构建漫画章节数据
            val chapterData = if (chapterResult != null) {
                // 转换章节列表
                val chapterList = ArrayList<NovelChapter>()
                chapters.list.forEachIndexed { index, name ->
                    chapterList.add(
                        NovelChapter(
                            chapterId = "${vodId}_${index + 1}",
                            title = name,
                            from = "Bq"
                        )
                    )
                }
                // 初始化ChapterList并赋值
                NovelChpterList(
                    chapterList = chapterList, from = "Bq",
                    author = dataresult.author,
                    cover = "",
                    descs = dataresult.intro,
                    fictionId = dataresult.id,
                    fictionType = dataresult.sortname,
                    title = dataresult.title,
                    updateTime = dataresult.lastupdate,
                )
            } else {
                // 数据为空时返回空的ChapterList
                NovelChpterList(
                    chapterList = emptyList(), from = "Bq",
                    author = dataresult.author,
                    cover = "",
                    descs = dataresult.intro,
                    fictionId = dataresult.id,
                    fictionType = dataresult.sortname,
                    title = dataresult.title,
                    updateTime = dataresult.lastupdate,
                )
            }
            Log.e("detailContent", "返回数据：$chapterData")

            // 构建Result并传入漫画章节数据
            com.github.catvod.bean.Result.get()
                .msg("success") // 成功提示
                .setNoveChpterData(chapterData) // 设置漫画章节数据
                .string() // 转换为JSON字符串
        } catch (e: Exception) {
            // 异常捕获，返回错误信息
            Log.e("detailContent", "获取漫画详情失败", e)
            com.github.catvod.bean.Result.error("获取详情失败：${e.message ?: "未知错误"}")
        }
    }

    /**
     * 4. 搜索数据（无页码）：调用带页码的重载方法
     */
    override fun searchContent(key: String, quick: Boolean): String {
        return searchContent(key, quick, "1")
    }

    fun splitStringByLastThreeChars(str: String): Pair<String, String> {
        // 获取字符串的长度
        val length = str.length

        // 确定剩余部分的结束索引（如果长度<=3，剩余部分为空）
        val splitIndex = if (length > 3) length - 3 else 0

        // 剩余部分：从开头到splitIndex（不包含）
        val remainingPart = str.substring(0, splitIndex)
        // 最后三个字符：从splitIndex到结尾
        val lastThreeChars = str.substring(splitIndex)

        // 返回配对结果（剩余部分，最后三个字符）
        return Pair(remainingPart, lastThreeChars)
    }

    /**
     * 4. 搜索数据（带页码）：返回关键词搜索结果 JSON
     */
    override fun searchContent(key: String, quick: Boolean, pg: String): String {
        try {
            // 1. 处理参数（防空+类型转换）
            val pageNum = pg.toIntOrNull() ?: 1 // 页码默认1
            Log.e("searchContent", "请求URL：$key")

            // 2. 调用接口获取数据
            val resultData = AndroidNetworking.get("$NovelBqURL/search?q=$key")
                .setUserAgent("Mozilla/5.0 (iPhone; CPU iPhone OS 14_4 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/14.0.2 Mobile/15E148 Safari/604.1")
                .build().executeForString().result.toString()
            val data = Gson().fromJson(resultData, BqParseSearch::class.java)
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

            // 3. 解析数据（非空处理）
            data?.data?.takeIf { it.isNotEmpty() }?.let { resultList ->
                val videoList = JSONArray()
                // 遍历构造视频数据（改用JSONObject避免Vod对象映射问题）
                resultList.forEach { item ->
                    val vod = JSONObject().apply {
                        put("vod_id", item.id ?: "")       // 视频ID（必填，空值占位）
                        runCatching {
                            put(
                                "vod_pic",
                                "https://www.bqg1385.top/bookimg/${splitStringByLastThreeChars(item.id).first}/${item.id}.jpg"
                            )       // 封面图（必填）
                        }
                        put("vod_name", item.title ?: "")    // 名称（必填）
                        put("vod_year", "") // 年份/更新时间（可选）
                        put("vod_tag", "novel")              // 标签（可选）
                        put("vod_remarks", item.author)               // 备注（如连载状态，可选）
                        put("vod_content", item.intro)               // 备注（如连载状态，可选）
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
        val novelId = id.split("_")[0]
        val chapterId = id.split("_")[1]
        Log.e("playerContent", "novelId   $novelId")
        var pageDatas =
            NovelContent(code = 200, data = ArrayList<String>(), msg = "", count = 1)
        try {
            val path = "/chapter?id=$novelId&chapterid=$chapterId"
            Log.e("playerContent", "请求url  $NovelBqURL$path")
            val resultData = AndroidNetworking.get("$NovelBqURL$path")
                .setUserAgent("Mozilla/5.0 (iPhone; CPU iPhone OS 14_4 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/14.0.2 Mobile/15E148 Safari/604.1")
                .build().executeForString().result.toString()
            Log.e("playerContent", "获取数据$resultData")
            val data = Gson().fromJson(resultData, BqNovelContent::class.java)
            (pageDatas.data as ArrayList<String>).add(cleanNovelText(data.txt))
            Log.e("playerContent", pageDatas.toString())
            // 方式1：使用项目封装的Result类（推荐，和项目原有格式统一）
            return com.github.catvod.bean.Result.get().setNovelPagesData(pageDatas)
                .msg("success") // 成功提示
                .url("") // 播放地址（空值兜底，避免播放器报错）
                .parse(0) // 解析标识（0=不解析，1=需要解析）
                .header(emptyMap()) // 请求头（空map兜底）
                .string()

        } catch (e: Exception) {
            Log.e("playerContent", "异常")
            // 异常兜底：返回标准错误格式，避免崩溃
            return com.github.catvod.bean.Result.error("获取播放内容失败：${e.message ?: "未知错误"}")
        }
    }
    /**
     * 替换文本中所有英文字母、数字、英文标点等（仅保留中文汉字和中文常见标点）
     * @param originalText 原始待处理文本
     * @param replacement 替换后的目标字符串（默认空字符串，即删除非保留内容）
     * @return 处理后的文本
     */
    /**
     * 替换文本中无关内容（仅保留中文汉字、中文常见标点、空格、换行符/回车符、数字）
     * @param originalText 原始待处理文本
     * @param replacement 替换后的目标字符串（默认空字符串，即删除非保留内容）
     * @return 处理后的文本
     */
    /**
     * 1. 替换文本中的疑似网址（含标准网址、中文点/全角点替代英文点的网址）
     *    - 仅替换完整网址，不会单独替换正常段落的中文点（。）
     * 2. 替换中文标点之外的所有特殊字符（仅保留指定合法内容，不碰换行符和空格）
     * @param originalText 原始待处理文本
     * @param replacement 非保留内容的替换目标字符串（默认空字符串，即删除）
     * @return 处理后的纯净文本
     */
    /**
     * 清理小说文本中的冗余内容：
     * 1. 移除疑似网址（含特殊符号分隔符，如 ♟）
     * 2. 移除重复次数超过3次的英文/特殊字符（连续重复）
     * 3. 移除长度超过2个字符的数字（仅保留1-2位数字，符合小说场景）
     * 4. 保留正常中文、中文标点、换行符、空格（全角/半角）
     * @param originalText 原始小说文本
     * @param replacement 冗余内容替换目标（默认空字符串，即删除）
     * @return 清理后的纯净小说文本
     */
    fun cleanNovelText(
        originalText: String,
        replacement: String = ""
    ): String {
        var processedText = originalText

        // 步骤1：优先移除疑似网址（含 ♟ 等特殊符号分隔符，解决 bqglp♟cc 这类内容）
        val suspectedUrlRegex = Regex(
            """
        (?:https?://|www\.)?               # 可选协议头
        (?:[a-zA-Z0-9-]+(?:\.|。|．|⊙|♟)+)+ # 域名部分：支持多种分隔符（含 ♟）
        [a-zA-Z0-9]+(?:/[^\s]*)?           # 顶级域名 + 可选路径
        """.trimIndent(),
            RegexOption.DOT_MATCHES_ALL
        )
        processedText = processedText.replace(suspectedUrlRegex, replacement)

        // 步骤2：移除连续重复超过3次的英文/特殊字符（如 bqglp 重复、♟ 重复等）
        // 匹配规则：单个英文/特殊字符连续出现 ≥4 次，或英文单词/特殊字符组合重复 ≥4 次
        val repeatCharRegex = Regex(
            """
        (?:[a-zA-Z♟⊙◎●_\-]+){4,}          # 英文/特殊字符组合连续出现 ≥4 次
        |
        ([a-zA-Z♟⊙◎●_\-])\1{3,}            # 单个字符连续重复 ≥4 次
        """.trimIndent(),
            RegexOption.DOT_MATCHES_ALL
        )
        processedText = processedText.replace(repeatCharRegex, replacement)

        // 步骤3：移除长度超过2个字符的数字（仅保留 1-2 位数字，符合小说场景）
        // 匹配规则：连续 3 位及以上的数字（不匹配带小数点的数字，如需匹配可添加 \.）
        val longNumberRegex = Regex("\\d{3,}")
        processedText = processedText.replace(longNumberRegex, replacement)

        // 步骤4：收尾清理：移除中文标点之外的残留特殊字符（可选，保持文本纯净）
        val validContentRegex = Regex(
            """[^\u4e00-\u9fa5。，、；：？！“”‘’（）《》【】……——·　 0-9\n\r]"""
        )
        processedText = processedText.replace(validContentRegex, replacement)

        return processedText
    }
}