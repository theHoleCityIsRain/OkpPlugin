package com.github.catvod.spider

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.ImageView
import android.widget.Toast
import com.blankj.utilcode.util.ActivityUtils
import com.github.catvod.crawler.Spider
import com.google.gson.Gson
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import okhttp3.Headers
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.*
import java.util.concurrent.atomic.AtomicBoolean

/**
 * B 站标准版 spider（网页端接口）
 *
 * 相对旧版修复：
 *  1. 扫码登录全部迁到新接口 x/passport-login/web/qrcode/{generate,poll}
 *     —— 老的 qrcode/getLoginUrl + getLoginInfo 已废弃，轮询恒返回 code=200000 / status=false
 *  2. 新接口状态在 data.code（0 成功 / 86101 未扫码 / 86090 已扫码 / 86038 失效），
 *     登录成功后的 cookie 只在 Set-Cookie 响应头里，JSON 中已无 cookie_info
 *  3. WBI 混入表补全 64 位，密钥取 32 位（旧版只有 20 位，签名必错）
 *  4. 关键词只编码一次（旧版二次编码 + 签名错位）
 *  5. 所有 API 请求带 Cookie（SESSDATA/buvid3），否则 1080P 与搜索都会被拦
 *  6. playurl 补 fnval=4048 等参数，才能拿到 DASH 音视频分离流
 *  7. 分区列表改用 newlist（dynamic/region 已 -404），总数恒 0 时按"整页"判断下一页；
 *     新增 热门(popular) / 排行榜(ranking/v2) 两个分类
 *  8. 播放 id 用 "bili|avid|cid"，播放时重新签名，避免 wts 过期
 */
class BilibiliStandardSpider : Spider() {

    companion object {
        private const val TAG = "BiliSpider"
        // 每次改代码这里 +1，用来确认设备上跑的是不是新包
        private const val BUILD = "v22-1028"
        /**
         * true  = 输出 durl 单文件直链（写进 "url"），绝大多数壳子都能播
         * false = 输出 DASH（音视频分离，画质最好，但壳子必须支持 "dash" 字段）
         * 当前壳子（fongmi + Media3）只读 "url"，所以默认走 durl。
         */
        private const val FORCE_DURL = true
        private const val UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36"
        private const val REFERER = "https://www.bilibili.com/"

        private const val NEWLIST_API = "https://api.bilibili.com/x/web-interface/newlist"
        private const val POPULAR_API = "https://api.bilibili.com/x/web-interface/popular"
        private const val RANK_API = "https://api.bilibili.com/x/web-interface/ranking/v2"
        private const val DYNAMIC_API = "https://api.bilibili.com/x/polymer/web-dynamic/v1/feed/all"
        private const val RCMD_API = "https://api.bilibili.com/x/web-interface/region/feed/rcmd"
        private const val RANK_REGION_API = "https://api.bilibili.com/x/web-interface/ranking/region"
        private const val TRENDING_API = "https://api.bilibili.com/x/web-interface/search/square"
        // B站官方弹幕 XML（deflate 压缩）；壳子需在设置里开启弹幕
        private const val DANMAKU_URL = "https://comment.bilibili.com/%s.xml"
        /**
         * 弹幕开关。返回体里的 "danmaku" 用字符串（url），不用数组：
         * 数组形式在 danmaku 字段声明为 String 的壳子里会让 Gson 抛异常，
         * 整条播放信息解析失败 → 无法播放。
         *
         * 目前置 false：B站弹幕 XML 是 deflate 压缩，壳子不解压会抛
         * XMLStreamException 并中断播放准备。等壳子那边加了 inflate 再打开。
         */
        private const val ENABLE_DANMAKU = true
        private const val SEARCH_API = "https://api.bilibili.com/x/web-interface/search/type"
        private const val VIEW_API = "https://api.bilibili.com/x/web-interface/view"
        private const val PLAY_API = "https://api.bilibili.com/x/player/playurl"
        private const val NAV_API = "https://api.bilibili.com/x/web-interface/nav"
        private const val SPI_API = "https://api.bilibili.com/x/frontend/finger/spi"
        private const val QR_URL_API = "https://passport.bilibili.com/x/passport-login/web/qrcode/generate"
        private const val QR_POLL_API = "https://passport.bilibili.com/x/passport-login/web/qrcode/poll"

        /** WBI 混入密钥重排表，必须完整 64 位，顺序不能改 */
        private val MIXIN_KEY_ENC_TAB = intArrayOf(
            46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35,
            27, 43, 5, 49, 33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13,
            37, 48, 7, 16, 24, 55, 40, 61, 26, 17, 0, 1, 60, 51, 30, 4,
            22, 25, 54, 21, 56, 59, 6, 63, 57, 62, 11, 36, 20, 34, 44, 52
        )
    }

    private val gson = Gson()
    private var sessData = ""
    private var biliJct = ""
    private var buvid3 = ""
    private lateinit var sp: SharedPreferences

    private val wbiLock = Any()

    @Volatile
    private var wbiImgKey = ""

    @Volatile
    private var wbiSubKey = ""

    @Volatile
    private var lastUpdateTime = 0L

    /** 一级分区 -> 二级分区（tid to 名称），实测自 newlist 的 tname */
    private val SUB_REGIONS = mapOf(
        1 to listOf(
            24 to "MAD·AMV", 27 to "综合", 47 to "同人·手书", 86 to "特摄",
            210 to "模玩·周边", 253 to "动漫杂谈", 257 to "配音"
        ),
        3 to listOf(
            28 to "原创音乐", 29 to "音乐现场", 31 to "翻唱", 59 to "演奏",
            130 to "音乐综合", 193 to "MV", 244 to "音乐教学",
            228 to "国风音乐", 207 to "经典老歌", 208 to "英文金曲"
        ),
        4 to listOf(
            17 to "单机游戏", 65 to "网络游戏", 136 to "音游",
            171 to "电子竞技", 172 to "手机游戏", 173 to "桌游棋牌"
        ),
        5 to listOf(
            71 to "综艺", 137 to "明星综合", 241 to "娱乐杂谈",
            242 to "娱乐粉丝创作", 262 to "CP安利", 263 to "颜值安利"
        ),
        11 to listOf(185 to "国产剧", 187 to "海外剧"),
        129 to listOf(
            20 to "宅舞", 154 to "舞蹈综合", 156 to "舞蹈教程", 198 to "街舞",
            199 to "明星舞蹈", 200 to "国风舞蹈", 255 to "颜值·网红舞"
        ),
        181 to listOf(85 to "小剧场", 183 to "影视剪辑", 184 to "预告·资讯")
    )

    /** 二级分区没有瀑布流，结果一次拉全并缓存 */
    private val subCache = java.util.concurrent.ConcurrentHashMap<String, List<Map<String, Any>>>()

    /** 关注动态是游标分页：page -> 进入该页需要的 offset */
    private val dynamicOffsets = java.util.concurrent.ConcurrentHashMap<Int, String>()
    private val wbiCacheDuration = 12 * 3600 * 1000L

    override fun init(context: Context) {
        super.init(context)
        sp = context.getSharedPreferences("bili_cookie", Context.MODE_PRIVATE)
        loadCookie()
        Log.e(TAG, "★★★★★ BilibiliStandardSpider BUILD=$BUILD 已加载 ★★★★★")
        Log.e(TAG, "[init] sessData=${sessData.length} buvid3=${buvid3.length}")
        // 网络请求不能放主线程，init 有可能是主线程调用的
        Thread {
            try {
                ensureBuvid3(false)
                refreshWbiKeys(true)
            } catch (e: Exception) {
                Log.e(TAG, "init 预热失败", e)
            }
        }.start()
    }

    // ------------------------------------------------------------------ 首页

    override fun homeContent(filter: Boolean): String {
        val loggedIn = sessData.isNotEmpty()
        Log.i(TAG, "[home] BUILD=$BUILD loggedIn=$loggedIn")

        val classes = JSONArray()
        fun addClass(id: String, name: String) {
            classes.put(JSONObject().apply {
                put("type_id", id)
                put("type_name", name)
            })
        }

        addClass("login", if (loggedIn) "👤 我的账户" else "🔑 登录(高清)")
        addClass("hot", "🔥 热门")
        addClass("rank", "🏆 排行榜")
        addClass("trend", "📈 热搜榜")
        addClass("follow", "🔔 关注更新")
        // 关键词类目：借用搜索接口，等价于"标签"
        for ((id, kw) in KEYWORD_CLASSES) addClass(id, "🎬 $kw")
        addClass("1", "动画")
        addClass("3", "音乐")
        addClass("4", "游戏")
        addClass("5", "娱乐")
        addClass("11", "电视剧")
        addClass("129", "舞蹈")
        addClass("181", "影视")
        addClass("36", "知识")
        addClass("188", "科技")
        addClass("160", "生活")
        addClass("211", "美食")
        addClass("202", "资讯")
        addClass("119", "鬼畜")
        addClass("155", "时尚")
        addClass("234", "运动")
        addClass("223", "汽车")
        addClass("217", "动物")
        addClass("177", "纪录片")

        // 二级分区全部放进 filters，key 统一叫 sub
        val filters = JSONObject()
        for ((pid, subs) in SUB_REGIONS) {
            val values = JSONArray()
            values.put(JSONObject().apply {
                put("n", "全部")
                put("v", "")
            })
            for ((tid, name) in subs) {
                values.put(JSONObject().apply {
                    put("n", name)
                    put("v", tid.toString())
                })
            }
            filters.put(pid.toString(), JSONArray().put(JSONObject().apply {
                put("key", "sub")
                put("name", "子分区")
                put("value", values)
            }))
        }

        val durationValues = JSONArray()
        for ((n, v) in listOf(
            "不限" to "0",
            "10分钟内" to "1",
            "10-30分钟" to "2",
            "30-60分钟" to "3",
            "60分钟以上" to "4"
        )) {
            durationValues.put(JSONObject().apply {
                put("n", n)
                put("v", v)
            })
        }

        // 分区类目：加一栏"排序"（最新 / 播放多）
        val regionSortValues = JSONArray()
        for ((n, v) in listOf("最新" to "pubdate", "播放多" to "click")) {
            regionSortValues.put(JSONObject().apply {
                put("n", n)
                put("v", v)
            })
        }
        for (tid in REGION_TIDS) {
            val arr = filters.optJSONArray(tid) ?: JSONArray()
            arr.put(JSONObject().apply {
                put("key", "order")
                put("name", "排序")
                put("value", regionSortValues)
            })
            arr.put(JSONObject().apply {
                put("key", "duration")
                put("name", "时长")
                put("value", durationValues)
            })
            filters.put(tid, arr)
        }

        // 关键词类目：加一栏"排序"（综合/播放多/最新/弹幕多/收藏多/时长）
        val sortValues = JSONArray()
        for ((n, v) in listOf(
            "综合" to "totalrank",
            "播放多" to "click",
            "最新" to "pubdate",
            "弹幕多" to "dm",
            "收藏多" to "stow",
            "评论多" to "scores"
        )) {
            sortValues.put(JSONObject().apply {
                put("n", n)
                put("v", v)
            })
        }
        for (id in KEYWORD_CLASSES.keys) {
            val arr = JSONArray()
            arr.put(JSONObject().apply {
                put("key", "order")
                put("name", "排序")
                put("value", sortValues)
            })
            arr.put(JSONObject().apply {
                put("key", "duration")
                put("name", "时长")
                put("value", durationValues)
            })
            filters.put(id, arr)
        }

        return JSONObject().apply {
            put("class", classes)
            put("filters", filters)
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
        if (tid == "login") {
            val loggedIn = sessData.isNotEmpty()
            Log.i(TAG, "[cat] 登录分类 loggedIn=$loggedIn")
            val list = mutableListOf<Map<String, Any>>()
            list.add(
                mapOf(
                    "vod_id" to "config",
                    "vod_name" to if (loggedIn) "✅ 已登录 / 点击管理账户" else "🔑 未登录 → 点击扫码登录",
                    "vod_pic" to "",
                    "vod_remarks" to if (loggedIn) "SESSDATA 已保存" else "登录后可看 1080P"
                )
            )
            return gson.toJson(mapOf("list" to list))
        }

        val pn = pg.toIntOrNull() ?: 1
        val ps = 20
        val sub = extend["sub"].orEmpty()
        durationFilter = extend["duration"].orEmpty()
        Log.i(TAG, "[cat] tid=$tid pg=$pg pn=$pn sub=$sub BUILD=$BUILD")

        return when (tid) {
            "hot" -> listPopular(pn, ps)
            "trend" -> listTrending()
            in KEYWORD_CLASSES -> listByKeyword(KEYWORD_CLASSES[tid]!!, pn, ps, extend["order"].orEmpty(), extend["duration"].orEmpty())
            "rank" -> listRanking()
            "follow" -> listFollow(pn)
            else -> if (sub.isNotEmpty()) {
                listSubRegion(sub, tid.toIntOrNull() ?: 0, pn, ps)
            } else if (extend["order"] == "click") {
                listRegionRanking(tid, pn)
            } else {
                listRegion(tid, pn, ps)
            }
        }
    }

    /** 关键词类目 → 搜索接口。id 用 k1/k2 这种，避免壳子把冒号当分隔符 */
    /** 分区类目（与首页 addClass 的 tid 保持一致） */
    private val REGION_TIDS = listOf(
        "1", "3", "4", "5", "11", "129", "181",
        "36", "188", "160", "211", "202",
        "119", "155", "234", "223", "217", "177"
    )

    private val KEYWORD_CLASSES = linkedMapOf(
        "k1" to "AI漫剧",
        "k2" to "AI视频",
        "k3" to "短剧",
        "k4" to "动态漫",
        "k5" to "AI动画",
        "k6" to "真人短剧"
    )

    /** 按关键词拉一页搜索结果，当分类列表用 */
    private fun listByKeyword(kw: String, pn: Int, ps: Int, order: String, duration: String): String {
        val params = linkedMapOf(
            "keyword" to kw,
            "search_type" to "video",
            "page" to pn.toString(),
            "page_size" to ps.toString(),
            "order" to order.ifEmpty { "totalrank" }
        )
        if (duration.isNotEmpty() && duration != "0") params["duration"] = duration
        val body = getJson { signedUrl(SEARCH_API, params) } ?: return emptyListJson()
        val data = objData(body) ?: return emptyListJson()
        val arr = data.optJSONArray("result") ?: return emptyListJson()

        val list = mutableListOf<Map<String, Any>>()
        for (i in 0 until arr.length()) {
            val v = arr.getJSONObject(i)
            val bvid = v.optString("bvid")
            if (bvid.isEmpty()) continue
            list.add(
                mapOf(
                    "vod_id" to bvid,
                    "vod_name" to stripEm(v.optString("title")),
                    "vod_pic" to fixPic(v.optString("pic")),
                    "vod_remarks" to listOf(
                        v.optString("author"),
                        v.optString("duration")
                    ).filter { it.isNotEmpty() }.joinToString(" · ")
                )
            )
        }
        val numPages = data.optInt("numPages", 0)
        val pagecount = when {
            numPages > 0 -> numPages
            list.size >= ps -> pn + 1
            else -> pn
        }
        Log.i(TAG, "[kwcat] $kw pn=$pn items=${list.size} pages=$numPages")
        return pageJson(list, pn, pagecount, data.optInt("numResults", 0), ps)
    }

    /** 热搜榜：data.trending.list[].keyword，点进去转成搜索 */
    private fun listTrending(): String {
        val body = getJson { signedUrl(TRENDING_API, linkedMapOf("limit" to "30")) } ?: return emptyListJson()
        val arr = try {
            JSONObject(body).optJSONObject("data")
                ?.optJSONObject("trending")?.optJSONArray("list")
        } catch (e: Exception) {
            null
        } ?: return emptyListJson()

        val list = mutableListOf<Map<String, Any>>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val kw = o.optString("keyword").ifEmpty { o.optString("show_name") }
            if (kw.isEmpty()) continue
            list.add(
                mapOf(
                    "vod_id" to "kw:$kw",
                    "vod_name" to kw,
                    "vod_pic" to "",
                    "vod_remarks" to "热搜 ${i + 1}"
                )
            )
        }
        Log.i(TAG, "[trend] items=${list.size}")
        return gson.toJson(mapOf("list" to list))
    }

    /** 综合热门：data.list + no_more */
    private fun listPopular(pn: Int, ps: Int): String {
        val params = linkedMapOf("pn" to pn.toString(), "ps" to ps.toString())
        val body = getJson { signedUrl(POPULAR_API, params) } ?: return emptyListJson()
        val data = objData(body) ?: return emptyListJson()
        val arr = data.optJSONArray("list") ?: return emptyListJson()

        val list = mapItems(arr)
        val noMore = data.optBoolean("no_more", false)
        val pagecount = if (noMore || list.isEmpty()) pn else pn + 1
        Log.i(TAG, "[popular] pn=$pn items=${list.size} noMore=$noMore pagecount=$pagecount")
        return pageJson(list, pn, pagecount, list.size, ps)
    }

    /** 全站排行榜：一次 95 条，不分页 */
    private fun listRanking(): String {
        val params = linkedMapOf("rid" to "0", "type" to "all")
        val body = getJson { signedUrl(RANK_API, params) } ?: return emptyListJson()
        val data = objData(body) ?: return emptyListJson()
        val arr = data.optJSONArray("list") ?: return emptyListJson()

        val list = mapItems(arr)
        Log.i(TAG, "[ranking] items=${list.size}")
        return pageJson(list, 1, 1, list.size, list.size)
    }

    /**
     * 分区列表。newlist 的 pn 已经失效（第 2、3 页和第一页完全一样），所以：
     *   第 1 页 → newlist 拿最新 20 条
     *   第 2 页 → 该分区排行榜 95 条，壳子按 vod_id 去重后实际新增 70+
     * 再往后没有新内容，pagecount 停在当前页。
     */
    private fun listRegion(tid: String, pn: Int, ps: Int): String {
        // 壳子的 pg 不一定从 1 开始（切 tab / 换筛选时不重置），可能一进来就是 3。
        // 只认两种内容：1 → 最新，2 → 该分区排行榜，>=3 退回最新。
        val page = when {
            pn <= 1 -> 1
            pn == 2 -> 2
            else -> 1
        }
        if (page != pn) Log.w(TAG, "[region] tid=$tid 收到 pg=$pn，按第 $page 页内容返回")

        if (page == 2) return listRegionRanking(tid, pn)

        val params = linkedMapOf("rid" to tid, "pn" to "1", "ps" to ps.toString())
        val body = getJson { signedUrl(NEWLIST_API, params) }
        val arr = body?.let { objData(it) }?.optJSONArray("archives")

        if (arr == null || arr.length() == 0) {
            Log.w(TAG, "[region] newlist 无数据，回退排行榜 tid=$tid body=${body?.take(200)}")
            return listRegionRanking(tid, pn)
        }

        val list = mapItems(arr)
        Log.i(TAG, "[region] tid=$tid 最新=${list.size} (pg=$pn)")
        val pagecount = if (pn <= 1) 2 else pn
        return pageJson(list, pn, pagecount, list.size, ps)
    }

    /**
     * 关注更新：B站动态流只留视频投稿（type=video）。
     * 必须带 SESSDATA，否则接口直接 -101。
     * 分页用的是 offset（上一页返回的字符串），所以按页码缓存下一页的 offset。
     */
    private fun listFollow(pn: Int): String {
        if (sessData.isEmpty()) {
            val list = listOf(
                mapOf(
                    "vod_id" to "config",
                    "vod_name" to "🔑 未登录 → 点击扫码登录",
                    "vod_pic" to "",
                    "vod_remarks" to "登录后这里显示关注 UP 主的更新"
                )
            )
            return gson.toJson(mapOf("list" to list))
        }

        val offset = if (pn <= 1) "" else dynamicOffsets[pn].orEmpty()
        val params = linkedMapOf(
            "type" to "video",
            "page" to pn.toString(),
            "timezone_offset" to "-480"
        )
        // 第一页不带 offset，避免空值被当成非法游标
        if (offset.isNotEmpty()) params["offset"] = offset
        val body = getJson { signedUrl(DYNAMIC_API, params) } ?: return emptyListJson()
        val data = objData(body) ?: run {
            Log.w(TAG, "[follow] 解析失败 body=${body.take(300)}")
            return emptyListJson()
        }

        val items = data.optJSONArray("items") ?: run {
            Log.w(TAG, "[follow] 无 items body=${body.take(300)}")
            return emptyListJson()
        }

        val list = mutableListOf<Map<String, Any>>()
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val modules = item.optJSONObject("modules") ?: continue
            val author = modules.optJSONObject("module_author")?.optString("name").orEmpty()
            val major = modules.optJSONObject("module_dynamic")?.optJSONObject("major") ?: continue
            val archive = major.optJSONObject("archive") ?: continue
            val bvid = archive.optString("bvid")
            if (bvid.isEmpty()) continue

            val title = archive.optString("title")
            val play = archive.optJSONObject("stat")?.optString("play").orEmpty()
            val dur = archive.optString("duration_text")

            list.add(
                mapOf(
                    "vod_id" to bvid,
                    "vod_name" to title,
                    "vod_pic" to fixPic(archive.optString("cover")),
                    "vod_remarks" to listOf(author, play, dur).filter { it.isNotEmpty() }.joinToString(" · ")
                )
            )
        }

        val hasMore = data.optBoolean("has_more", false)
        val nextOffset = data.optString("offset")
        if (hasMore && nextOffset.isNotEmpty()) dynamicOffsets[pn + 1] = nextOffset

        Log.i(TAG, "[follow] pn=$pn items=${list.size} hasMore=$hasMore nextOffset=${nextOffset.take(24)}")
        val pagecount = if (hasMore) pn + 1 else pn
        return pageJson(list, pn, pagecount, list.size, 20)
    }

    /**
     * 二级分区（国风音乐/翻唱/明星/综艺…）：newlist 和 ranking 都不认这些 tid。
     * 依次尝试：
     *   1. region/feed/rcmd 分区推荐流（登录后可用）
     *   2. 父分区最新 50 条里，按 item.tid 过滤出本子分区
     *   3. 父分区内容兜底
     */
    private fun listSubRegion(tid: String, parent: Int, pn: Int, ps: Int): String {
        val name = subName(tid, parent)
        val keyword = if (name.isNotEmpty()) name else "视频"
        Log.i(TAG, "[sub] tid=$tid name=$name pn=$pn")

        // 搜索接口带 tids 就能限定在该子分区，而且是真分页（20/页，页间不重复）
        val params = linkedMapOf(
            "search_type" to "video",
            "keyword" to keyword,
            "tids" to tid,
            "order" to "pubdate",
            "page" to pn.toString()
        )
        val body = getJson { signedUrl(SEARCH_API, params) }
        val result = body?.let { objData(it) }?.optJSONArray("result")

        if (result != null && result.length() > 0) {
            val list = mapSearchItems(result)
            Log.i(TAG, "[sub] tid=$tid 搜索=${list.size} 条")
            val pagecount = if (result.length() >= 20) pn + 1 else pn
            return pageJson(list, pn, pagecount, list.size, 20)
        }

        // 搜索没结果时退回多源合并（只有第一页有意义）
        Log.w(TAG, "[sub] tid=$tid 搜索无结果，回退多源合并")
        val fallback = subCache[tid] ?: buildSubList(tid, parent, ps).also { subCache[tid] = it }
        return pageJson(fallback, pn, pn, fallback.size, ps)
    }

    /**
     * 二级分区没有可用的瀑布流接口（region/feed/rcmd 恒 -400），
     * 只能把几个来源合并去重：
     *   1. 推荐流（登录后偶尔可用）
     *   2. 子分区排行榜 day=1 / 3 / 7
     *   3. 父分区最新 50 条里按 item.tid 过滤
     */
    private fun buildSubList(tid: String, parent: Int, ps: Int): List<Map<String, Any>> {
        val out = mutableListOf<Map<String, Any>>()
        val seen = HashSet<String>()

        fun merge(items: List<Map<String, Any>>) {
            for (m in items) {
                val id = (m["vod_id"] as? String).orEmpty()
                if (id.isNotEmpty() && seen.add(id)) out.add(m)
            }
        }

        val rcmdParams = linkedMapOf(
            "display_id" to tid,
            "request_cnt" to "30",
            "web_location" to "333.999"
        )
        val rcmdBody = getJson { signedUrl(RCMD_API, rcmdParams) }
        if (rcmdBody != null) {
            val d = objData(rcmdBody)
            val arr = d?.optJSONArray("items") ?: d?.optJSONArray("list")
            if (arr != null) {
                val l = mapRcmdItems(arr)
                if (l.isNotEmpty()) Log.i(TAG, "[sub] tid=$tid rcmd=${l.size}")
                merge(l)
            }
        }

        for (day in listOf("1", "3", "7")) {
            val body = getJson { signedUrl(RANK_REGION_API, linkedMapOf("rid" to tid, "day" to day)) } ?: continue
            val arr = objArray(body) ?: continue
            val l = mapItems(arr)
            Log.i(TAG, "[sub] tid=$tid 排行榜 day=$day = ${l.size}")
            merge(l)
        }

        val params = linkedMapOf("rid" to parent.toString(), "pn" to "1", "ps" to "50")
        val body = getJson { signedUrl(NEWLIST_API, params) }
        val arr = body?.let { objData(it) }?.optJSONArray("archives")
        if (arr != null && arr.length() > 0) {
            val want = tid.toIntOrNull() ?: -1
            val sub = JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optInt("tid", -1) == want) sub.put(o)
            }
            val l = mapItems(sub)
            Log.i(TAG, "[sub] tid=$tid 父分区过滤=${l.size}")
            merge(l)
        }

        if (out.isEmpty()) {
            Log.w(TAG, "[sub] tid=$tid 所有来源都空，回退父分区内容")
            val fallback = getJson { signedUrl(NEWLIST_API, linkedMapOf("rid" to parent.toString(), "pn" to "1", "ps" to "50")) }
            val fa = fallback?.let { objData(it) }?.optJSONArray("archives")
            if (fa != null) merge(mapItems(fa))
        }

        Log.i(TAG, "[sub] tid=$tid 合并去重后共 ${out.size} 条")
        return out
    }

    private fun subName(tid: String, parent: Int): String {
        val id = tid.toIntOrNull() ?: return ""
        return SUB_REGIONS[parent]?.firstOrNull { it.first == id }?.second.orEmpty()
    }

    private fun mapSearchItems(arr: JSONArray): List<Map<String, Any>> {
        val list = mutableListOf<Map<String, Any>>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val bvid = o.optString("bvid")
            if (bvid.isEmpty()) continue
            val author = o.optString("author")
            val play = o.optLong("play", 0L)
            list.add(
                mapOf(
                    "vod_id" to bvid,
                    "vod_name" to stripEm(o.optString("title")),
                    "vod_pic" to fixPic(o.optString("pic")),
                    "vod_remarks" to listOf(
                        author,
                        if (play > 0L) fmtCount(play) else "",
                        o.optString("duration")
                    ).filter { it.isNotEmpty() }.joinToString(" · ")
                )
            )
        }
        return list
    }

    private fun mapRcmdItems(arr: JSONArray): List<Map<String, Any>> {
        val list = mutableListOf<Map<String, Any>>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val bvid = o.optString("bvid")
            if (bvid.isEmpty()) continue
            val owner = o.optJSONObject("owner")?.optString("name").orEmpty()
            val view = o.optJSONObject("stat")?.optLong("view", 0L) ?: 0L
            list.add(
                mapOf(
                    "vod_id" to bvid,
                    "vod_name" to o.optString("title"),
                    "vod_pic" to fixPic(o.optString("pic")),
                    "vod_remarks" to listOf(
                        owner,
                        if (view > 0L) fmtCount(view) else "",
                        fmtDuration(o.optLong("duration", 0L))
                    ).filter { it.isNotEmpty() }.joinToString(" · ")
                )
            )
        }
        return list
    }

    private fun listRegionRanking(tid: String, pn: Int): String {
        val params = linkedMapOf("rid" to tid, "type" to "all")
        val body = getJson { signedUrl(RANK_API, params) } ?: return emptyListJson()
        val data = objData(body) ?: return emptyListJson()
        val arr = data.optJSONArray("list") ?: return emptyListJson()

        val list = mapItems(arr)
        Log.i(TAG, "[region] tid=$tid 排行榜=${list.size} pn=$pn")
        return pageJson(list, pn, pn, list.size, list.size)
    }

    /** 当前请求的时长筛选（分区接口不支持参数，只能本地过滤） */
    private var durationFilter = ""

    private fun mapItems(arr: JSONArray): List<Map<String, Any>> {
        val list = mutableListOf<Map<String, Any>>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val bvid = item.optString("bvid")
            if (bvid.isEmpty()) continue
            if (!matchDuration(item.optLong("duration", 0L))) continue
            list.add(
                mapOf(
                    "vod_id" to bvid,
                    "vod_name" to item.optString("title"),
                    "vod_pic" to fixPic(item.optString("pic")),
                    "vod_remarks" to remarkOf(item)
                )
            )
        }
        return list
    }

    /** 时长筛选：0/空=不限，1=<10min，2=10-30，3=30-60，4=>=60；未知时长在筛选中丢弃 */
    private fun matchDuration(sec: Long): Boolean {
        val d = durationFilter
        if (d.isEmpty() || d == "0") return true
        if (sec <= 0L) return false
        return when (d) {
            "1" -> sec < 600L
            "2" -> sec in 600L..1800L
            "3" -> sec in 1800L..3600L
            "4" -> sec >= 3600L
            else -> true
        }
    }

    private fun pageJson(
        list: List<Map<String, Any>>,
        page: Int,
        pagecount: Int,
        total: Int,
        limit: Int
    ): String = gson.toJson(
        mapOf(
            "list" to list,
            "page" to page,
            "pagecount" to pagecount,
            "limit" to limit,
            "total" to total
        )
    )

    private fun objData(body: String): JSONObject? = try {
        JSONObject(body).optJSONObject("data")
    } catch (e: Exception) {
        null
    }

    private fun objArray(body: String): JSONArray? = try {
        JSONObject(body).optJSONArray("data")
    } catch (e: Exception) {
        null
    }

    private fun emptyListJson(): String = """{"list":[]}"""

    // ------------------------------------------------------------------ 搜索

    override fun searchContent(key: String, quick: Boolean): String {
        val params = linkedMapOf(
            "keyword" to key,
            "search_type" to "video",
            "page" to "1",
            "page_size" to if (quick) "20" else "30"
        )
        val body = getJson { signedUrl(SEARCH_API, params) } ?: return """{"list":[]}"""

        val result = try {
            JSONObject(body).optJSONObject("data")?.optJSONArray("result")
        } catch (e: Exception) {
            null
        } ?: return """{"list":[]}"""

        val list = mutableListOf<Map<String, Any>>()
        for (i in 0 until result.length()) {
            val v = result.getJSONObject(i)
            list.add(
                mapOf(
                    "vod_id" to v.optString("bvid"),
                    "vod_name" to stripEm(v.optString("title")),
                    "vod_pic" to fixPic(v.optString("pic")),
                    "vod_remarks" to v.optString("duration")
                )
            )
        }
        return gson.toJson(mapOf("list" to list))
    }

    override fun searchContent(key: String, quick: Boolean, pg: String): String {
        val params = linkedMapOf(
            "keyword" to key,
            "search_type" to "video",
            "page" to pg,
            "page_size" to if (quick) "20" else "30"
        )
        val body = getJson { signedUrl(SEARCH_API, params) } ?: return """{"list":[]}"""

        val result = try {
            JSONObject(body).optJSONObject("data")?.optJSONArray("result")
        } catch (e: Exception) {
            null
        } ?: return """{"list":[]}"""

        val list = mutableListOf<Map<String, Any>>()
        for (i in 0 until result.length()) {
            val v = result.getJSONObject(i)
            list.add(
                mapOf(
                    "vod_id" to v.optString("bvid"),
                    "vod_name" to stripEm(v.optString("title")),
                    "vod_pic" to fixPic(v.optString("pic")),
                    "vod_remarks" to v.optString("duration")
                )
            )
        }
        return gson.toJson(mapOf("list" to list))
    }

    // ------------------------------------------------------------------ 详情

    override fun detailContent(ids: MutableList<String>): String {
        val id = ids[0]
        Log.i(TAG, "[detail] id=$id")

        if (id == "config") {
            Handler(Looper.getMainLooper()).post {
                val act = ActivityUtils.getTopActivity()
                if (act == null || act.isFinishing || act.isDestroyed) return@post
                if (sessData.isEmpty()) showLoginDialog() else showAccountDialog(act)
            }
            return """{"list":[]}"""
        }

        if (id.startsWith("kw:")) {
            return keywordDetail(id.removePrefix("kw:"), id)
        }

        val viewUrl = "$VIEW_API?bvid=$id"
        val body = getJson { viewUrl } ?: return ""
        val data = try {
            JSONObject(body).optJSONObject("data")
        } catch (e: Exception) {
            null
        } ?: return ""

        val aid = data.optLong("aid", 0L)
        if (aid <= 0L) return ""

        val title = data.optString("title")
        val pic = fixPic(data.optString("pic"))
        val desc = data.optString("desc")
        val pages = data.optJSONArray("pages")
        val pageCount = pages?.length() ?: 1
        Log.i(TAG, "[detail] bvid=$id aid=$aid pages=$pageCount title=${title.take(30)}")

        val eps = mutableListOf<Pair<String, String>>()   // 名称 to "bili|aid|cid|bvid"
        if (pages != null && pages.length() > 0) {
            for (i in 0 until pages.length()) {
                val p = pages.getJSONObject(i)
                val cid = p.optLong("cid", 0L)
                if (cid <= 0L) continue
                val part = p.optString("part").ifEmpty { "P${i + 1}" }
                val name = sanitize(if (pageCount > 1) "P${i + 1} $part" else title)
                eps.add(name to "bili|$aid|$cid|$id")
            }
        } else {
            val cid = data.optLong("cid", 0L)
            if (cid <= 0L) return ""
            eps.add(sanitize(title) to "bili|$aid|$cid|$id")
        }
        if (eps.isEmpty()) return ""

        // 清晰度 = 多条线路：登录 1080P/720P/480P，未登录 480P/360P
        val qualities = if (sessData.isNotEmpty()) listOf(80, 64, 32) else listOf(32, 16)
        val playFrom = qualities.joinToString("\$\$\$") { qnLabel(it) }
        val playUrl = qualities.joinToString("\$\$\$") { qn ->
            eps.joinToString("#") { (name, base) -> name + "\$" + base + "|" + qn }
        }
        Log.i(TAG, "[detail] 线路=${qualities.map { qnLabel(it) }}")

        val vod = mapOf(
            "vod_id" to id,
            "vod_name" to title,
            "vod_pic" to pic,
            "type_name" to "BiliBili",
            "vod_year" to "",
            "vod_area" to "",
            "vod_remarks" to "共${pageCount}P",
            "vod_actor" to "",
            "vod_director" to "",
            "vod_content" to desc,
            "vod_play_from" to playFrom,
            "vod_play_url" to playUrl
        )
        return gson.toJson(mapOf("list" to listOf(vod)))
    }

    // ------------------------------------------------------------------ 播放

    override fun playerContent(flag: String, id: String, vipFlags: MutableList<String>): String {
        Log.i(TAG, "[play] flag=$flag id=$id")

        var cidForDanmaku = 0L
        val body = if (id.startsWith("bili|")) {
            val p = id.split("|")
            val aid = p.getOrNull(1)?.toLongOrNull() ?: 0L
            var cid = p.getOrNull(2)?.toLongOrNull() ?: 0L
            val bvid = p.getOrNull(3).orEmpty()
            val qn = p.getOrNull(4)?.toIntOrNull() ?: 0
            if (aid <= 0L) return ""
            // 搜索结果拼出来的条目不带 cid，播放时按 bvid 补一次
            if (cid <= 0L && bvid.isNotEmpty()) cid = resolveCidByBvid(bvid)
            if (cid <= 0L) return ""
            Log.i(TAG, "[play] 解析 aid=$aid cid=$cid bvid=$bvid qn=$qn")
            cidForDanmaku = cid
            fetchPlayJson(aid, cid, bvid, qn)
        } else {
            val u = if (id.startsWith("http")) id else id.substringAfter("\$\$", id)
            getJson { u }
        } ?: return ""

        val data = try {
            JSONObject(body).optJSONObject("data")
        } catch (e: Exception) {
            null
        } ?: return ""

        val header = mapOf(
            "Referer" to REFERER,
            "User-Agent" to UA,
            "Cookie" to buildCookieStr()
        )

        val out = mutableMapOf<String, Any>(
            "parse" to 0,
            "url" to "",
            "header" to header
        )

        if (!ENABLE_DANMAKU) {
            Log.i(TAG, "[danmaku] 开关关闭，不返回")
        } else if (cidForDanmaku > 0L) {
            val dmUrl = DANMAKU_URL.format(cidForDanmaku)
            // 字符串形式：String 字段和 List<Danmaku> 字段都能吃
            out["danmaku"] = dmUrl
            Log.i(TAG, "[danmaku] 写入(字符串) cid=$cidForDanmaku url=$dmUrl")
        } else {
            Log.w(TAG, "[danmaku] 跳过：没解析到 cid（id=$id）")
        }

        // FORCE_DURL 时连 dash 都不输出：这个壳子会优先读错字段
        val dash = if (FORCE_DURL) null else data.optJSONObject("dash")
        Log.i(TAG, "[play] dash=${dash != null} durl=${data.optJSONArray("durl")?.length() ?: 0} quality=${data.optInt("quality")}")
        if (dash != null) {
            out["dash"] = dash.toString()
            val json = gson.toJson(out)
            val hasDanmaku = out.containsKey("danmaku")
            Log.i(TAG, "[play] 返回 dash keys=${out.keys} danmaku=$hasDanmaku len=${json.length}")
            return json
        }

        // 没有 DASH 就回退 durl
        val durl = data.optJSONArray("durl")
        if (durl != null && durl.length() > 0) {
            if (durl.length() > 1) Log.w(TAG, "[play] durl 有 ${durl.length()} 段，只取第一段")
            out["url"] = durl.getJSONObject(0).optString("url")
        } else {
            Log.e(TAG, "[play] dash 和 durl 都没有，返回空地址")
        }
        val json = gson.toJson(out)
        val finalUrl = out["url"].toString()
        val hasDanmaku = out.containsKey("danmaku")
        Log.i(TAG, "[play] 返回 url=${finalUrl.take(70)} danmaku=$hasDanmaku len=${json.length}")
        Log.i(TAG, "[play] json=${json.take(300)}")
        return json
    }

    /**
     * 取播放地址。只要 1080P，不碰 4K：
     *  - fnval=16  只开 DASH（4048 会带上 4K/8K/HDR/杜比标志，容易触发风控 412）
     *  - fourk=0   不申请 4K
     *  - Cookie 只发 SESSDATA：bili_jct/buvid3 和本次登录的 SESSDATA 不匹配时会被判风控
     * 逐档降级，任何一档 code=0 就返回。
     */
    private fun fetchPlayJson(aid: Long, cid: Long, bvid: String, wantQn: Int): String? {
        val referer = if (bvid.isNotEmpty()) "https://www.bilibili.com/video/$bvid" else REFERER
        val sessCookie = if (sessData.isNotEmpty()) "SESSDATA=$sessData" else ""
        val fnval = if (FORCE_DURL) "1" else "16"
        val start = if (wantQn > 0) wantQn else if (sessData.isNotEmpty()) 80 else 32
        Log.i(TAG, "[play] 目标 ${qnLabel(start)} aid=$aid cid=$cid")

        val tries = mutableListOf<Triple<Int, String, String>>()
        if (sessData.isNotEmpty()) {
            for (qn in listOf(80, 64, 32).filter { it <= start }) {
                tries.add(Triple(qn, sessCookie, "登录" + qnLabel(qn)))
            }
        }
        // 登录态被风控时，匿名反而能过（cookie 不匹配会 412）
        for (qn in listOf(32, 16)) {
            tries.add(Triple(qn, "", "匿名" + qnLabel(qn)))
        }

        for ((qn, ck, label) in tries) {
            val url = playUrl(aid, cid, qn, fnval)
            val (http, body) = httpGet(url, referer, ck)
            val code = body?.let { jsonCode(it) } ?: -1
            Log.i(TAG, "[play] try $label qn=$qn http=$http code=$code body=${body?.take(80)}")
            if (http == 200 && code == 0) {
                Log.i(TAG, "[play] 成功 $label qn=$qn")
                return body
            }
        }
        Log.e(TAG, "[play] 所有档位都被拒（多半是 IP 风控） aid=$aid cid=$cid")
        return null
    }

    private fun playUrl(aid: Long, cid: Long, qn: Int, fnval: String = "16"): String {
        val params = linkedMapOf(
            "avid" to aid.toString(),
            "cid" to cid.toString(),
            "qn" to qn.toString(),
            "fnval" to fnval,
            "fnver" to "0",
            "fourk" to "0"
        )
        // 播放时刻重新签名，避免 detail 阶段生成的 wts 过期
        return signedUrl(PLAY_API, params)
    }

    private fun qnLabel(qn: Int): String = when (qn) {
        80 -> "1080P"
        64 -> "720P"
        32 -> "480P"
        16 -> "360P"
        else -> "${qn}P"
    }

    private fun jsonCode(body: String): Int = try {
        JSONObject(body).optInt("code", -1)
    } catch (e: Exception) {
        -1
    }

    // ------------------------------------------------------------------ 登录

    private fun showLoginDialog() {
        val activity = ActivityUtils.getTopActivity() ?: return
        if (activity.isFinishing || activity.isDestroyed) return

        Thread login@{
            val resp = rawGet(QR_URL_API) ?: run {
                Log.e(TAG, "获取登录二维码失败")
                return@login
            }
            val data = try {
                JSONObject(resp).optJSONObject("data")
            } catch (e: Exception) {
                null
            } ?: return@login

            // 新接口字段是 qrcode_key，不再是 oauthKey
            val qrcodeKey = data.optString("qrcode_key")
            Log.e(TAG, "[login] 拿到二维码 qrcode_key=$qrcodeKey")
            val qrContent = data.optString("url")
            if (qrcodeKey.isEmpty() || qrContent.isEmpty()) {
                Log.e(TAG, "qrcode_key/url 为空: $resp")
                return@login
            }

            val bmp = createQrBitmap(qrContent, 560) ?: run {
                Log.e(TAG, "二维码生成失败")
                return@login
            }

            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread

                val iv = ImageView(activity).apply {
                    setImageBitmap(bmp)
                    adjustViewBounds = true
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setPadding(32, 32, 32, 32)
                }
                val dialog = AlertDialog.Builder(activity)
                    .setTitle("B站扫码登录")
                    .setMessage("请用 B站 App 扫码，并在手机上确认")
                    .setView(iv)
                    .setNegativeButton("关闭", null)
                    .create()
                dialog.setCanceledOnTouchOutside(true)
                dialog.show()

                val cancelled = AtomicBoolean(false)
                // 配置页是壳子给 vod_id=config 开的空白 Activity，弹窗一关就回收
                dialog.setOnDismissListener {
                    cancelled.set(true)
                    if (!activity.isFinishing && !activity.isDestroyed) activity.finish()
                }

                Thread {
                    try {
                        var lastState = -1
                        for (i in 0 until 120) {   // 最多约 3 分钟
                            if (cancelled.get() || !dialog.isShowing) break
                            Thread.sleep(1500)
                            if (cancelled.get()) break

                            // 新接口：外层 code 恒为 0，真实状态在 data.code
                            val result = pollOnce(qrcodeKey) ?: continue
                            val jo = result.first
                            val hdrs = result.second

                            if (jo.optInt("code", -1) != 0) {
                                Log.w(TAG, "poll 外层异常: $jo")
                                continue
                            }
                            val dataObj = jo.optJSONObject("data") ?: continue
                            val state = dataObj.optInt("code", -1)

                            if (state == 0) {   // 登录成功
                                onLoginSuccess(activity, dialog, dataObj, hdrs)
                                break
                            }

                            if (state != lastState) {
                                lastState = state
                                Log.i(TAG, "poll state=$state ${dataObj.optString("message")}")
                            }

                            if (state == 86038) {   // 二维码已失效
                                activity.runOnUiThread { if (dialog.isShowing) dialog.dismiss() }
                                break
                            }
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "轮询异常", e)
                    }
                }.start()
            }
        }.start()
    }

    /** 轮询一次扫码状态，返回 (json, 响应头)；登录成功时 cookie 在 Set-Cookie 里 */
    private fun pollOnce(qrcodeKey: String): Pair<JSONObject, Headers>? {
        val url = "$QR_POLL_API?qrcode_key=${enc(qrcodeKey)}"
        return try {
            val req = Request.Builder().url(url).headers(headers()).build()
            client().newCall(req).execute().use { resp ->
                val body = resp.body?.string()
                if (!resp.isSuccessful || body == null) {
                    Log.w(TAG, "poll HTTP ${resp.code}")
                    null
                } else {
                    JSONObject(body) to resp.headers
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "poll 异常 ${e.message}")
            null
        }
    }

    private fun onLoginSuccess(activity: Activity, dialog: AlertDialog, dataObj: JSONObject, hdrs: Headers) {
        // 新接口的 cookie 只在响应头里，JSON 里没有 cookie_info
        val jar = extractCookies(hdrs)
        val crossUrl = dataObj.optString("url")

        fun pick(name: String): String =
            jar[name]?.takeIf { it.isNotEmpty() } ?: cookieFromUrl(crossUrl, name).orEmpty()

        val sess = pick("SESSDATA")
        val bc = pick("bili_jct")
        val b3 = pick("buvid3")

        val edit = sp.edit()
        if (sess.isNotEmpty()) edit.putString("SESSDATA", sess)
        if (bc.isNotEmpty()) edit.putString("bili_jct", bc)
        if (b3.isNotEmpty()) edit.putString("buvid3", b3)
        edit.apply()
        loadCookie()
        ensureBuvid3(false)

        Log.i(TAG, "登录成功 sessData.length=${sessData.length} biliJct.length=${biliJct.length}")
        activity.runOnUiThread {
            if (dialog.isShowing) dialog.dismiss()
            val msg = if (sessData.isNotEmpty()) "✅ 登录成功，返回分类重进生效" else "⚠️ 登录成功但没取到 SESSDATA"
            Toast.makeText(activity.applicationContext, msg, Toast.LENGTH_LONG).show()
            if (!activity.isFinishing && !activity.isDestroyed) activity.finish()
        }
    }

    private fun extractCookies(hdrs: Headers): Map<String, String> {
        val out = mutableMapOf<String, String>()
        for (line in hdrs.values("Set-Cookie")) {
            val first = line.substringBefore(";")
            val idx = first.indexOf('=')
            if (idx <= 0) continue
            val name = first.substring(0, idx).trim()
            val value = first.substring(idx + 1).trim()
            if (name.isNotEmpty()) out[name] = value
        }
        return out
    }

    /** 兜底：从 data.url 的 query 里取 cookie（部分版本只在 url 里给） */
    private fun cookieFromUrl(url: String, name: String): String? {
        val query = url.substringAfter("?", "")
        if (query.isEmpty()) return null
        for (kv in query.split("&")) {
            if (kv.substringBefore("=") != name) continue
            return try {
                URLDecoder.decode(kv.substringAfter("=", ""), StandardCharsets.UTF_8.name())
            } catch (e: Exception) {
                kv.substringAfter("=", "")
            }
        }
        return null
    }

    fun loginOut() {
        sp.edit().clear().apply()
        sessData = ""
        biliJct = ""
        buvid3 = ""
        Log.i(TAG, "[account] 已清除本地登录信息")
    }

    /** 账户信息框：只展示，不清除；清除要点下面的按钮 */
    private fun showAccountDialog(activity: Activity) {
        Log.i(TAG, "[account] 打开账户管理 sessData=${sessData.length}")
        AlertDialog.Builder(activity)
            .setTitle("B站账户")
            .setMessage(
                "当前已登录\n" +
                        "SESSDATA 长度：${sessData.length}\n" +
                        "buvid3 长度：${buvid3.length}\n\n" +
                        "清除后需要重新扫码登录，直接返回不会改动任何信息"
            )
            .setPositiveButton("清除登录") { _, _ -> confirmClearToken(activity) }
            .setNegativeButton("关闭") { _, _ -> finishConfig(activity) }
            .setOnCancelListener { finishConfig(activity) }
            .show()
    }

    /** 二次确认，确认后才真正清除 */
    private fun confirmClearToken(activity: Activity) {
        AlertDialog.Builder(activity)
            .setTitle("确认清除")
            .setMessage("确定删除本机保存的 SESSDATA / bili_jct / buvid3 吗？\n\n清除后需要重新扫码登录。")
            .setPositiveButton("确定清除") { _, _ ->
                loginOut()
                Toast.makeText(activity.applicationContext, "✅ 已清除登录信息，返回分类重进生效", Toast.LENGTH_LONG).show()
                finishConfig(activity)
            }
            .setNegativeButton("取消") { _, _ -> finishConfig(activity) }
            .show()
    }

    /** 配置页是壳子为 vod_id=config 开的空白 Activity，用完就回收 */
    private fun finishConfig(activity: Activity) {
        if (!activity.isFinishing && !activity.isDestroyed) activity.finish()
    }

    private fun createQrBitmap(content: String, size: Int = 560): Bitmap? {
        return try {
            val hints = hashMapOf<EncodeHintType, Any>()
            hints[EncodeHintType.CHARACTER_SET] = "UTF-8"
            hints[EncodeHintType.MARGIN] = 1
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size, hints)
            val w = matrix.width
            val h = matrix.height
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565)
            for (x in 0 until w) {
                for (y in 0 until h) {
                    bitmap.setPixel(x, y, if (matrix[x, y]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt())
                }
            }
            bitmap
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    // ------------------------------------------------------------------ WBI

    /** 保证 wbi 密钥可用，返回是否拿到了密钥 */
    private fun ensureWbiKeys(): Boolean {
        if (wbiImgKey.isNotEmpty() && wbiSubKey.isNotEmpty() &&
            System.currentTimeMillis() - lastUpdateTime < wbiCacheDuration
        ) return true
        return refreshWbiKeys(false)
    }

    private fun refreshWbiKeys(force: Boolean): Boolean {
        return synchronized(wbiLock) {
            val now = System.currentTimeMillis()
            val cached = wbiImgKey.isNotEmpty() && wbiSubKey.isNotEmpty() &&
                    now - lastUpdateTime < wbiCacheDuration

            if (cached && !force) {
                true
            } else {
                val body = rawGet(NAV_API)
                if (body == null) {
                    false
                } else {
                    try {
                        // 未登录时 nav 也返回 code=0，wbi_img 一定存在
                        val img = JSONObject(body).optJSONObject("data")?.optJSONObject("wbi_img")
                        val imgUrl = img?.optString("img_url").orEmpty()
                        val subUrl = img?.optString("sub_url").orEmpty()
                        if (imgUrl.isEmpty() || subUrl.isEmpty()) {
                            false
                        } else {
                            wbiImgKey = imgUrl.substringAfterLast("/").substringBeforeLast(".")
                            wbiSubKey = subUrl.substringAfterLast("/").substringBeforeLast(".")
                            lastUpdateTime = now
                            Log.i(TAG, "wbi 密钥已更新")
                            true
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "刷新 wbi 失败", e)
                        false
                    }
                }
            }
        }
    }

    /** 对已编码的 query 计算 w_rid */
    private fun wbiSign(query: String): String {
        val mixin = wbiImgKey + wbiSubKey
        if (mixin.length < 64) return ""
        val key = buildString {
            for (i in 0 until 32) append(mixin[MIXIN_KEY_ENC_TAB[i]])
        }
        return md5(query + key)
    }

    /** 拼带 wbi 签名的 URL；拿不到密钥就退化为不签名 */
    private fun signedUrl(base: String, params: MutableMap<String, String>): String {
        params["wts"] = (System.currentTimeMillis() / 1000).toString()
        val query = params.entries
            .sortedBy { it.key }
            .joinToString("&") { "${it.key}=${enc(it.value)}" }

        if (!ensureWbiKeys()) return "$base?$query"
        val wRid = wbiSign(query)
        if (wRid.isEmpty()) return "$base?$query"
        return "$base?$query&w_rid=$wRid"
    }

    private fun md5(s: String): String =
        MessageDigest.getInstance("MD5")
            .digest(s.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    /** 近似 encodeURIComponent：空格用 %20，且不转义 !'()* */
    private fun enc(s: String): String =
        URLEncoder.encode(s, StandardCharsets.UTF_8.name())
            .replace("+", "%20")
            .replace("%21", "!")
            .replace("%27", "'")
            .replace("%28", "(")
            .replace("%29", ")")
            .replace("%2A", "*")

    // ------------------------------------------------------------------ 网络

    private fun buildCookieStr(): String {
        val sb = StringBuilder()
        if (sessData.isNotEmpty()) sb.append("SESSDATA=").append(sessData).append("; ")
        if (biliJct.isNotEmpty()) sb.append("bili_jct=").append(biliJct).append("; ")
        if (buvid3.isNotEmpty()) sb.append("buvid3=").append(buvid3).append("; ")
        return sb.toString().trim()
    }

    /**
     * cookie = null  → 默认全量 Cookie（SESSDATA + bili_jct + buvid3），给列表/搜索用
     * cookie = ""    → 完全不发 Cookie
     * cookie = 其他  → 原样发送（播放接口只发 SESSDATA）
     */
    private fun headers(referer: String = REFERER, cookie: String? = null): Headers {
        val b = Headers.Builder()
            .add("User-Agent", UA)
            .add("Referer", referer)
            .add("Origin", "https://www.bilibili.com")
            .add("Accept", "application/json, text/plain, */*")
        val ck = cookie ?: buildCookieStr()
        if (ck.isNotEmpty()) b.add("Cookie", ck)
        return b.build()
    }

    private fun httpGet(url: String, referer: String = REFERER, cookie: String? = null): Pair<Int, String?> {
        val label = when {
            cookie == null -> "full"
            cookie.isEmpty() -> "none"
            else -> "sess"
        }
        return try {
            val req = Request.Builder().url(url).headers(headers(referer, cookie)).build()
            client().newCall(req).execute().use { resp ->
                val body = resp.body?.string()
                Log.i(TAG, "[GET] ${resp.code} cookie=$label ${url.take(200)}")
                resp.code to body
            }
        } catch (e: Exception) {
            Log.e(TAG, "[GET] 异常 ${e.message} ${url.take(200)}")
            -1 to null
        }
    }

    private fun rawGet(url: String): String? {
        val (code, body) = httpGet(url)
        return if (code == 200) body else null
    }

    /**
     * 带风控重试的 GET：失败或命中风控时，刷新 buvid3(必须) + wbi 密钥后重签一次。
     * build 每次调用都要重新拼 URL（wts/w_rid 会变）。
     */
    private fun getJson(build: () -> String): String? {
        var body = rawGet(build())
        if (body == null || isRisk(body)) {
            Log.w(TAG, "[getJson] 失败/风控，刷新 buvid3+wbi 后重试 body=${body?.take(200)}")
            ensureBuvid3(true)
            refreshWbiKeys(true)
            body = rawGet(build())
            Log.w(TAG, "[getJson] 重试结果=${body?.take(200)}")
        }
        return body
    }

    private fun isRisk(body: String): Boolean =
        body.contains("\"code\":-412") || body.contains("\"code\":-352") ||
                body.contains("\"code\":-403") || body.contains("请求被拦截") ||
                body.contains("风控")

    private fun ensureBuvid3(force: Boolean) {
        if (!force && buvid3.isNotEmpty()) return
        val body = rawGet(SPI_API) ?: return
        try {
            val b3 = JSONObject(body).optJSONObject("data")?.optString("b_3").orEmpty()
            if (b3.isNotEmpty()) {
                buvid3 = b3
                sp.edit().putString("buvid3", b3).apply()
                Log.i(TAG, "buvid3 已更新")
            }
        } catch (e: Exception) {
            Log.e(TAG, "buvid3 解析失败", e)
        }
    }

    // ------------------------------------------------------------------ 工具

    private fun loadCookie() {
        sessData = sp.getString("SESSDATA", "").orEmpty()
        biliJct = sp.getString("bili_jct", "").orEmpty()
        buvid3 = sp.getString("buvid3", "").orEmpty()
    }

    /** 热搜关键词详情：把搜索结果拼成一个"剧集列表" */
    private fun keywordDetail(kw: String, vodId: String): String {
        val params = linkedMapOf(
            "keyword" to kw,
            "search_type" to "video",
            "page" to "1",
            "page_size" to "10"
        )
        val body = getJson { signedUrl(SEARCH_API, params) } ?: return ""
        val result = try {
            JSONObject(body).optJSONObject("data")?.optJSONArray("result")
        } catch (e: Exception) {
            null
        } ?: return ""

        val eps = mutableListOf<Pair<String, String>>()
        for (i in 0 until result.length()) {
            val v = result.getJSONObject(i)
            val bvid = v.optString("bvid")
            val aid = v.optLong("aid", 0L)
            if (bvid.isEmpty() || aid <= 0L) continue
            val name = stripEm(v.optString("title")).ifEmpty { "P${i + 1}" }
            eps.add(sanitize(name) to "bili|$aid|0|$bvid")
        }
        if (eps.isEmpty()) return ""
        Log.i(TAG, "[kw] $kw -> ${eps.size} 条")

        val qualities = if (sessData.isNotEmpty()) listOf(80, 64, 32) else listOf(32, 16)
        val playFrom = qualities.joinToString("\$\$\$") { qnLabel(it) }
        val playUrl = qualities.joinToString("\$\$\$") { qn ->
            eps.joinToString("#") { (name, base) -> name + "\$" + base + "|" + qn }
        }

        val vod = mapOf(
            "vod_id" to vodId,
            "vod_name" to "搜索：$kw",
            "vod_pic" to "",
            "type_name" to "BiliBili",
            "vod_year" to "",
            "vod_area" to "",
            "vod_remarks" to "${eps.size} 个结果",
            "vod_actor" to "",
            "vod_director" to "",
            "vod_content" to "热搜关键词：$kw",
            "vod_play_from" to playFrom,
            "vod_play_url" to playUrl
        )
        return gson.toJson(mapOf("list" to listOf(vod)))
    }

    /** 按 bvid 取 cid（搜索结果没有 cid） */
    private fun resolveCidByBvid(bvid: String): Long {
        val body = getJson { "$VIEW_API?bvid=$bvid" } ?: return 0L
        return try {
            JSONObject(body).optJSONObject("data")?.optLong("cid", 0L) ?: 0L
        } catch (e: Exception) {
            0L
        }
    }

    private fun fixPic(pic: String): String {
        return when {
            pic.isBlank() -> ""
            pic.startsWith("//") -> "https:$pic"
            pic.startsWith("http://") -> "https://" + pic.removePrefix("http://")
            pic.startsWith("https://") -> pic
            else -> "https://$pic"
        }
    }

    private fun stripEm(s: String): String = s.replace(Regex("<[^>]+>"), "")

    private fun sanitize(s: String): String =
        s.replace("\$", "＄").replace("#", "＃").replace("\n", " ").trim()

    private fun remarkOf(item: JSONObject): String {
        val view = item.optJSONObject("stat")?.optLong("view", 0L) ?: 0L
        val dur = fmtDuration(item.optLong("duration", 0L))
        return if (view > 0L) "${fmtCount(view)} · $dur" else dur
    }

    private fun fmtCount(n: Long): String = when {
        n >= 100_000_000L -> "%.1f亿".format(n / 100_000_000.0)
        n >= 10_000L -> "%.1f万".format(n / 10_000.0)
        else -> n.toString()
    }

    private fun fmtDuration(sec: Long): String {
        if (sec <= 0L) return ""
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val secLeft = sec % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, secLeft)
        else "%02d:%02d".format(m, secLeft)
    }
}