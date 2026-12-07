package com.github.catvod.spider

import android.annotation.SuppressLint
import android.content.Context
import android.text.TextUtils
import android.util.Log
import androidx.annotation.Keep
import com.androidnetworking.AndroidNetworking
import com.blankj.utilcode.util.ActivityUtils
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
import java.io.File
import java.util.Arrays



/**
 * CatVod 插件：基于 Spider 抽象类的电影网解析插件（Kotlin 版本）
 * 核心：实现 Spider 的抽象方法，返回指定格式的 JSON 字符串
 */
class HsckSpider : Spider() {
    // 1. 声明需要释放的资源（改为可空类型，方便destroy置空）
    private var context: Context? = null // 持有上下文引用，需销毁
    var FinalUrl="http://hsck10.cctv23.cc"
    /**
     * 初始化插件：设置全局请求头
     */
    override fun init(context: Context) {
        super.init(context)
        this.context = context // 保存上下文引用
        FinalUrl=AddressInputDialog.getSavedAddress(context).ifEmpty {FinalUrl  }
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
            "无码中文字幕", "有码中文字幕", "日本无码", "日本有码", "国产新片", "国产视频", "欧美高清", "动漫剧情"
        )
        val categoryType = arrayListOf(
            "wz", "yz", "rw", "ry",  "ycgc","gc", "om", "dm"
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
        try {
            // 1. 处理参数（防空+类型转换）
            val pageNum = pg.toIntOrNull() ?: 1 // 页码默认1
            val categoryUrl = "$FinalUrl/?type=${tid}&p=$pageNum"
            Log.e("categoryContent", "请求URL：$categoryUrl")
            val resultData= AndroidNetworking.get(categoryUrl).setUserAgent("Mozilla/5.0 (iPhone; CPU iPhone OS 14_4 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/14.0.2 Mobile/15E148 Safari/604.1")
                .build().executeForString().result.toString()
            val document: Document = Jsoup.parse(resultData)
            val vodLinkElements = document.select("body a.stui-vodlist__thumb")
            // 3. 循环遍历元素，封装成Bean列表
            val vodItemList = mutableListOf<Video1024Item>()
            for (aElement in vodLinkElements) {
                val vodItem = Video1024Item().apply {
                    // 提取a标签的href属性 → url字段
                    url = aElement.attr("href")
                    // 提取a标签内span.pic-text的文本 → time字段（无则为空字符串）
                    time = aElement.selectFirst("span.pic-text")?.text() ?: ""
                    // 提取a标签的data-original属性 → img字段
                    img = aElement.attr("data-original")
                    // 提取a标签的title属性 → title字段
                    title = aElement.attr("title")
                }
                vodItemList.add(vodItem)
            }
            if(vodItemList.isEmpty()){
                ActivityUtils.getTopActivity().runOnUiThread {
                    AddressInputDialog.showAddressInputDialog(ActivityUtils.getTopActivity())
                }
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
                    val url=item.url .replace(FinalUrl,"")
                    var str= "$FinalUrl$url"
                    val vod = JSONObject().apply {
                        put("vod_id", str)       // 视频ID（必填，空值占位）
                        put("vod_pic", item.img ?: "")       // 封面图（必填）
                        put("vod_name", item.title ?: "")    // 名称（必填）
                        put("vod_year", item.time ?: "") // 年份/更新时间（可选）
                        put("vod_tag", "browserPlay")              // 标签（可选）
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

    override fun detailContent(ids: List<String>): String {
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
        try {
            // 1. 处理参数（防空+类型转换）
            val pageNum = pg.toIntOrNull() ?: 1 // 页码默认1
            Log.e("searchContent", "请求关键词：$key")
           var url= "$FinalUrl/?search2=ndafeoafa&search=$key"
            val resultData=AndroidNetworking.get(url).setUserAgent("Mozilla/5.0 (iPhone; CPU iPhone OS 14_4 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/14.0.2 Mobile/15E148 Safari/604.1")
                .build().executeForString().result.toString()
            val document: Document = Jsoup.parse(resultData)
            val vodLinkElements = document.select("body a.stui-vodlist__thumb")
            val vodItemList = mutableListOf<Video1024Item>()
            for (aElement in vodLinkElements) {
                val vodItem = Video1024Item().apply {
                    // 提取a标签的href属性 → url字段
                   this. url = aElement.attr("href")
                    // 提取a标签内span.pic-text的文本 → time字段（无则为空字符串）
                    time = aElement.selectFirst("span.pic-text")?.text() ?: ""
                    // 提取a标签的data-original属性 → img字段
                    img = aElement.attr("data-original")
                    // 提取a标签的title属性 → title字段
                    title = aElement.attr("title")
                }
                vodItemList.add(vodItem)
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
            vodItemList?.takeIf { it.isNotEmpty() }?.let { resultList ->
                val videoList = JSONArray()
                // 遍历构造视频数据（改用JSONObject避免Vod对象映射问题）
                resultList.forEach { item ->
                    val url=item.url .replace(FinalUrl,"")
                    var str= "$FinalUrl$url"
                    val vod = JSONObject().apply {
                       put("vod_id", str)            // 视频ID（必填，空值占位）
                        put("vod_pic", item.img ?: "")       // 封面图（必填）
                        put("vod_name", item.title ?: "")    // 名称（必填）
                        put("vod_year", item.title ?: "") // 年份/更新时间（可选）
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
                    put("page", pageNum)            // 当前页码（数字）
                    put("pagecount", pageCount)     // 总页数（数字）
                    put("limit", videoList.length())// 本次返回条数
                    put("total", total)             // 总条数
                }
            }

            Log.e("searchContent", "返回数据：${result.toString(2)}")
            return result.toString()

        } catch (e: Exception) {
            // 5. 异常处理（返回标准错误格式）
            Log.e("searchContent", "搜索请求失败", e)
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

}

@Keep
data class Video1024Item(
    var url: String = "",
    var time: String = "",
    var img: String = "",
    var title: String = "") {
}