package com.github.catvod.spider

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import androidx.annotation.Keep
import com.androidnetworking.AndroidNetworking
import com.github.catvod.bean.ChapterList
import com.github.catvod.bean.CommicChapter
import com.github.catvod.bean.CommicZzDetail
import com.github.catvod.bean.Result
import com.github.catvod.bean.Sub
import com.github.catvod.bean.Vod
import com.github.catvod.crawler.Spider
import com.github.catvod.utils.Path
import com.github.catvod.utils.Util
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.select.Elements
import java.io.File
import java.net.URLDecoder
import java.util.Arrays



/**
 * CatVod 插件：基于 Spider 抽象类的电影网解析插件（Kotlin 版本）
 * 核心：实现 Spider 的抽象方法，返回指定格式的 JSON 字符串
 */
class ClssSpider : Spider() {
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

    /**
     * 1. 首页分类数据：返回分类列表 JSON
     */
    @SuppressLint("SuspiciousIndentation")
    override fun homeContent(filter: Boolean): String {
        val result = JSONObject()
        val categoryList = JSONArray() // 分类列表
        val filters = JSONObject()  // 筛选条件（核心修改：从JSONArray改为JSONObject）
        val listItem = JSONArray()      // 首页内容列表

        val categoryNames = arrayListOf(
            "最多搜索",
            "今日热门",
            "点击排行",
            "热门资源",
        )
        val categoryType = arrayListOf(
            "最多搜索",
            "今日热门",
            "点击排行",
            "热门资源"
        )

        categoryNames.forEachIndexed { index, name ->
            val category = JSONObject().apply {
                put("type_id", categoryType[index]) // 分类ID建议用数字（通用规范）
                put("type_name", name)    // 分类名称
                put("type_en", name)      // 可选：英文标识（部分解析器要求）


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
     * 2. 分类影视列表：返回指定分类、页码的影视数据 JSON
     */
    override fun categoryContent(
        tid: String,
        pg: String,
        filter: Boolean,
        extend: HashMap<String, String>
    ): String {
        Log.e("categoryContent", "请求参数：tid=$tid, pg=$pg, extend=$extend")
        if(pg.toInt()>1)
            return "{}"
        try {
            if(tid.contains("search?q=")){
                val vodItemList= getDetailList(tid)
                Log.e("categoryContent", "获取data：$vodItemList")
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
                vodItemList.takeIf { it.isNotEmpty() }?.let { resultList ->
                    val videoList = JSONArray()
                    // 遍历构造视频数据（改用JSONObject避免Vod对象映射问题）
                    resultList.forEach { item ->
                        val vod = JSONObject().apply {
                            put("vod_id", "https://cilisousuo.cc${item.linkId}")       // 视频ID（必填，空值占位）
                            put("vod_pic",  "")       // 封面图（必填）
                            put("vod_name",  "${item.title}")    // 名称（必填）
                            put("vod_year",  "") // 年份/更新时间（可选）
                            put("vod_tag", "folder")              // 标签（可选）
                            put("vod_remarks", "${item.filename}/${item.size}")               // 备注（如连载状态，可选）
                            put("vod_play_url", "")              // 播放地址（必填，空值占位）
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
                return  result.toString()
            }
            if(tid.contains("/magnet/")){
                  val resultData=AndroidNetworking.get(tid).setUserAgent("Mozilla/5.0 (iPhone; CPU iPhone OS 14_4 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/14.0.2 Mobile/15E148 Safari/604.1")
                    .build().executeForString().result.toString()
                val result = JSONObject().apply {
                    put("code", 200)       // 标准状态码：成功=200
                    put("msg", "success")  // 提示信息
                    put("list", JSONArray()) // 默认空数组（避免null）
                    put("page", 1)   // 当前页码（数字类型）
                    put("pagecount", 0)    // 总页数（默认0）
                    put("limit", 0)        // 每页条数（默认0）
                    put("total", 0)        // 总条数（默认0）
                }
                val videoList = JSONArray()
                parseMagnetInfo(resultData)?.let {item->
                    val vod = JSONObject().apply {
                        put("vod_id", "${item.magnetLink}")       // 视频ID（必填，空值占位）
                        put("vod_pic",  "")       // 封面图（必填）
                        put("vod_name",  "${item.title}")    // 名称（必填）
                        put("vod_year",  "") // 年份/更新时间（可选）
                        put("vod_tag", "clipboardPlay")              // 标签（可选）
                        put("vod_remarks", "")               // 备注（如连载状态，可选）
                        put("vod_play_url", "")              // 播放地址（必填，空值占位）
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
                return  result.toString()
                }
            // 1. 处理参数（防空+类型转换）
            val pageNum = pg.toIntOrNull() ?: 1 // 页码默认1
            val categoryUrl = "https://cilisousuo.cc/search/hot"
            Log.e("categoryContent", "请求URL：$categoryUrl")
            val resultData= AndroidNetworking.get(categoryUrl).setUserAgent("Mozilla/5.0 (iPhone; CPU iPhone OS 14_4 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/14.0.2 Mobile/15E148 Safari/604.1")
                .build().executeForString().result.toString()
            val document: Document = Jsoup.parse(resultData)
            val vodLinkElements = document.select("body a.word")
            // 3. 循环遍历元素，封装成Bean列表
            val vodItemList = mutableListOf<Pair<String,String>>()
            for (aElement in vodLinkElements) {
                vodItemList.add(Pair(aElement.text() ?: "",aElement.attr("href")?: "") )
            }
            // 2. 调用接口获取数据（空安全处理）
            Log.e("categoryContent", "获取data：$vodItemList")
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
            vodItemList.takeIf { it.isNotEmpty() }?.let { resultList ->
                val videoList = JSONArray()
                // 遍历构造视频数据（改用JSONObject避免Vod对象映射问题）
                resultList.forEach { item ->
                    val vod = JSONObject().apply {
                        put("vod_id", "https://cilisousuo.cc${item.second}")       // 视频ID（必填，空值占位）
                        put("vod_pic",  "")       // 封面图（必填）
                        put("vod_name",  "${item.first}")    // 名称（必填）
                        put("vod_year",  "") // 年份/更新时间（可选）
                        put("vod_tag", "folder")              // 标签（可选）
                        put("vod_remarks", "")               // 备注（如连载状态，可选）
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
    fun getDetailList(vodId:String): MutableList<VideoItem> {
        val resultData=AndroidNetworking.get(vodId).setUserAgent("Mozilla/5.0 (iPhone; CPU iPhone OS 14_4 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/14.0.2 Mobile/15E148 Safari/604.1")
            .build().executeForString().result.toString()
        Log.e("detailContent", "获取网页数据：$resultData")
        val doc: Document = Jsoup.parse(resultData)
        val liElements: Elements = doc.select("li.item")
        val videoItems = mutableListOf<VideoItem>()
        // 3. 遍历每个 li 元素，提取字段
        for (li in liElements) {
            // 提取标题（.result-title 内的文本）
            val title = li.selectFirst(".result-title")?.text() ?: ""
            // 提取文件名（.filename 内的文本）
            val filename = li.selectFirst(".filename")?.text() ?: ""

            // 提取大小（.size 内的文本）
            val size = li.selectFirst(".size")?.text() ?: ""
            // 提取链接 ID（从 .link 的 href 中截取 /magnet/ 后的部分）
           val linkId= li.selectFirst("a.link")?.attr("href") ?: ""
            // 封装成实体并加入列表（可过滤空数据）
//            if (title.isNotEmpty() || filename.isNotEmpty()) {
//                if(filename.toLowerCase().contains("hhd")||title.toLowerCase().contains("hhd")){
//                    videoItems.add(VideoItem(title, filename, size, linkId))
//                }
//                if(title.toLowerCase().contains("4k2")||filename.toLowerCase().contains("4k2")){
//                    videoItems.add(VideoItem(title, filename, size, linkId))
//                }
//            }
            videoItems.add(VideoItem(title, filename, size, linkId))
        }
        videoItems.sortBy { !it.filename.contains("hhd") }
        return videoItems
    }

    override fun detailContent(ids: List<String>): String {
        // 空ID校验
        return "{}"
    }

    override fun playerContent(flag: String, id: String, vipFlags: List<String>): String {
        return "{}"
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
        val vodItemList= getDetailList("https://cilisousuo.cc/search?q=$key")
        Log.e("categoryContent", "获取data：$vodItemList")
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
        vodItemList.takeIf { it.isNotEmpty() }?.let { resultList ->
            val videoList = JSONArray()
            // 遍历构造视频数据（改用JSONObject避免Vod对象映射问题）
            resultList.forEach { item ->
                val vod = JSONObject().apply {
                    put("vod_id", "https://cilisousuo.cc${item.linkId}")       // 视频ID（必填，空值占位）
                    put("vod_pic",  "")       // 封面图（必填）
                    put("vod_name",  "${item.title}")    // 名称（必填）
                    put("vod_year",  "") // 年份/更新时间（可选）
                    put("vod_tag", "folder")              // 标签（可选）
                    put("vod_remarks", "${item.filename}/${item.size}")               // 备注（如连载状态，可选）
                    put("vod_play_url", "")              // 播放地址（必填，空值占位）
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
        return  result.toString()
    }


    // 封装解析结果的实体类
    data class MagnetInfo(
        val magnetLink: String, // 完整磁力链接
        val title: String       // 从dn参数提取的标题（如WAAA-602）
    )

    /**
     * 解析包含magnet-box的HTML，提取磁力链接和标题
     * @param html 目标HTML字符串
     * @return MagnetInfo（磁力链接+标题），解析失败返回null
     */
    fun parseMagnetInfo(html: String): MagnetInfo? {
        try {
            // 1. 解析HTML文档
            val doc: Document = Jsoup.parse(html)

            // 2. 定位magnet-box容器，找到input-magnet输入框
            val magnetInput: Element? = doc.selectFirst(".magnet-box #input-magnet")
            if (magnetInput == null) {
                println("未找到磁力链接输入框")
                return null
            }

            // 3. 提取完整磁力链接（处理HTML转义字符，比如&amp;转&）
            var magnetLink = magnetInput.attr("value")
                .replace("&amp;", "&") // 关键：修复HTML转义的&符号
                .trim()

            if (magnetLink.isEmpty()) {
                println("磁力链接为空")
                return null
            }

            // 4. 从磁力链接中提取标题（dn参数）
            val title = extractTitleFromMagnet(magnetLink)

            return MagnetInfo(magnetLink, title)
        } catch (e: Exception) {
            e.printStackTrace()
            return null
        }
    }

    /**
     * 从磁力链接中提取dn参数作为标题
     * @param magnetLink 完整磁力链接
     * @return 提取的标题，失败返回空字符串
     */
    private fun extractTitleFromMagnet(magnetLink: String): String {
        // 分割磁力链接的参数部分（?后面的内容）
        val paramPart = magnetLink.split("?").getOrNull(1) ?: return ""

        // 按&分割所有参数
        val params = paramPart.split("&")

        // 遍历参数找dn=开头的项
        for (param in params) {
            if (param.startsWith("dn=")) {
                // 提取dn的值并解码URL编码（防止特殊字符）
                val dnValue = param.substringAfter("dn=")
                return URLDecoder.decode(dnValue, "UTF-8").trim()
            }
        }

        return ""
    }

}
// 视频信息实体类
data class VideoItem(
    val title: String,       // 比如 SDDE-757
    val filename: String,    // 比如 SDDE-757.H265.mp4
    val size: String,        // 比如 927.69MB
    val linkId: String       // 从 /magnet/k8Qa 提取的 k8Qa
)