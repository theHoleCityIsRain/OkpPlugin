package com.github.catvod.spider

import android.util.Base64
import android.util.Log
import com.github.catvod.bean.ChapterData
import com.github.catvod.bean.ChapterList
import com.github.catvod.bean.CommicChapter
import com.github.catvod.bean.Result
import com.google.gson.JsonParser
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 全免漫画（api-cdn.kaimanhua.com，productname=qmmh）专用解析器。
 *
 * ⚠️ 和神漫画（kanman）不是同一套接口：神漫画图片是明文的，这边要
 *    md5 签名 + AES 解密 + access-token。只是图片 CDN 同域（hw-chapter2.kaimanhua.com）。
 *
 * 搜索/分类（明文 JSON）
 *   GET /comic-api/v1/comic/getsortlist?search_key={kw}&orderby=shoucang&page=1&pagesize=20&young_mode=0{TAIL}
 *   GET /comic-api/v1/comic/getsortlist?status_id=0&page=1&pagesize=20&young_mode=0{TAIL}
 *   → data.data[] = { comic_id, comic_name, comic_author, last_chapter_name, cover? }
 *
 * 详情（要签名 + AES）
 *   签名串 = "/comic-api/v2/comic/getcomicdata" + "comic_id=..&client-type=android..."（注意没有 ?）
 *   sign   = md5(签名串)，请求头 m-request-id: sign，UA 必须 okhttp/4.9.1
 *   GET /comic-api/v2/comic/getcomicdata?comic_id=..{TAIL_TAIL}
 *   → data = "arsadata" + base64(AES/CBC/PKCS5(key=4548ded8c9e02690, iv=1992360ee9bc4f8f))
 *   → { comic_name, cover_img_34, comic_desc, chapters:[{chapter_id, chapter_name}] }
 *
 * 图片（签名 + access-token + AES）
 *   sign 同上，path=/comic-api/v2/comic/getchapterdata，另带 access-token 头
 *   → 解密后是 ["https://hw-chapter2.kaimanhua.com/...middle.webp?auth_key=..."]
 */
class QuanMianSpider : JsonRuleSpider() {

    override fun init(context: android.content.Context) {
        super.init(context)
        Log.i(TAG, "[build] QuanMianSpider v1 (kaimanhua qmmh)")
    }

    // ------------------------------------------------------------------ 搜索

    override fun searchContent(key: String, quick: Boolean): String = searchContent(key, quick, "1")

    override fun searchContent(key: String, quick: Boolean, pg: String): String {
        val page = pg.toIntOrNull() ?: 1
        val url = "$BASE/comic-api/v1/comic/getsortlist?search_key=${encode(key)}" +
                "&orderby=shoucang&page=$page&pagesize=20&young_mode=0$TAIL"
        Log.i(TAG, "[search] $key p$page")
        return listJson(url)
    }

    override fun homeContent(filter: Boolean): String {
        val cls = JSONArray().apply {
            put(JSONObject().apply { put("type_id", "c0"); put("type_name", "全部") })
            GENRES.forEachIndexed { i, g ->
                put(JSONObject().apply { put("type_id", "c${i + 1}"); put("type_name", g.second) })
            }
        }
        return JSONObject().apply {
            put("class", cls)
            put("list", JSONArray())
        }.toString()
    }

    override fun categoryContent(
        tid: String,
        pg: String,
        filter: Boolean,
        extend: HashMap<String, String>
    ): String {
        val page = pg.toIntOrNull() ?: 1
        // tid=c0 → 全部；cN → GENRES[N-1]
        val idx = tid.removePrefix("c").toIntOrNull() ?: 0
        val slug = GENRES.getOrNull(idx - 1)?.first.orEmpty()
        val sort = if (slug.isEmpty()) "" else "&comic_sort=$slug"
        val url = "$BASE/comic-api/v1/comic/getsortlist?status_id=0$sort" +
                "&orderby=shoucang&page=$page&pagesize=20&young_mode=0$TAIL"
        Log.i(TAG, "[category] tid=$tid(${GENRES.getOrNull(idx - 1)?.second ?: "全部"}) p$page")
        return listJson(url)
    }

    /** 列表接口是明文 JSON：data.data[] */
    private fun listJson(url: String): String {
        val body = net(url) ?: return Result.error("列表接口失败")
        return try {
            val arr = JsonParser.parseString(body).asJsonObject
                .getAsJsonObject("data")?.getAsJsonArray("data")
                ?: return Result.error("列表为空")
            val list = JSONArray()
            for (el in arr) {
                val o = el.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val cid = o.get("comic_id")?.asString ?: continue
                list.put(JSONObject().apply {
                    put("vod_id", pack(KEY, "https://api-cdn.kaimanhua.com/comic/$cid"))
                    put("vod_name", o.get("comic_name")?.asString.orEmpty())
                    // 列表接口不返回封面，按详情里的固定规律拼
                    put("vod_pic", "https://image.yqmh.com/mh/$cid.jpg-600x800.jpg.webp")
                    put("vod_remarks", o.get("last_chapter_name")?.asString.orEmpty())
                    put("vod_tag", "manga")
                })
            }
            Log.i(TAG, "[list] ${list.length()} 条")
            JSONObject().apply {
                put("code", 200); put("msg", "success"); put("list", list)
                put("page", 1); put("pagecount", if (list.length() > 0) 2 else 1)
                put("limit", list.length()); put("total", 0)
            }.toString()
        } catch (t: Throwable) {
            Log.e(TAG, "[list] 解析失败：${t.message}")
            Result.error("列表解析失败：${t.message}")
        }
    }

    // ------------------------------------------------------------------ 详情

    override fun detailContent(ids: List<String>): String {
        val raw = ids.firstOrNull().orEmpty()
        val sep = raw.indexOf("@@")
        val key = if (sep > 0) raw.substring(0, sep) else KEY
        val pageUrl = if (sep > 0) raw.substring(sep + 2) else raw
        val comicId = Regex("[?&]comic_id=(\\d+)").find(pageUrl)?.groupValues?.get(1)
            ?: Regex("/comic/(\\d+)").find(pageUrl)?.groupValues?.get(1)
        Log.i(TAG, "[detail] $pageUrl comic_id=$comicId")
        if (comicId == null) return Result.error("没取到 comic_id")

        return try {
            val path = "/comic-api/v2/comic/getcomicdata"
            val sign = md5(path + "comic_id=$comicId$TAIL_TAIL")   // 签名串尾部多 erciyuan2020
            val body = net("$BASE$path?comic_id=$comicId$TAIL", mapOf(
                "User-Agent" to UA_API,
                "m-request-id" to sign
            )) ?: return Result.error("详情接口失败")

            val enc = JsonParser.parseString(body).asJsonObject.get("data")?.asString
                ?: return Result.error("详情 data 为空")
            val json = decrypt(enc) ?: return Result.error("详情解密失败")
            val d = JsonParser.parseString(json).asJsonObject

            val name = d.get("comic_name")?.asString.orEmpty()
            val cover = d.get("cover_img_34")?.asString.orEmpty()
            val desc = d.get("comic_desc")?.asString
                ?: d.get("comic_feature")?.asString.orEmpty()
            val arr = d.getAsJsonArray("chapters") ?: return Result.error("没有章节字段")

            val chapters = arr.map { it.asJsonObject }.mapNotNull { o ->
                val cid = o.get("chapter_id")?.asString ?: return@mapNotNull null
                val title = o.get("chapter_name")?.asString ?: return@mapNotNull null
                title to cid
            }
            if (chapters.isEmpty()) return Result.error("未找到章节")
            Log.i(TAG, "[detail] $name 章节=${chapters.size} 首章=${chapters.first().first} 末章=${chapters.last().first}")

            val list = chapters.map {
                CommicChapter(
                    chapterId = "$key@@$comicId:${it.second}",
                    title = it.first,
                    from = key
                )
            }
            Result.get().msg("success").commicChapterData(
                ChapterList(
                    author = d.get("author_name")?.asString.orEmpty(),
                    chapterList = list,
                    comicId = comicId,
                    comicType = "",
                    cover = cover,
                    descs = desc,
                    title = name,
                    updateTime = "",
                    from = key
                )
            ).string()
        } catch (t: Throwable) {
            Log.e(TAG, "[detail] 失败：${t.javaClass.simpleName} ${t.message}")
            Result.error("详情解析失败：${t.message}")
        }
    }

    // ------------------------------------------------------------------ 阅读

    override fun playerContent(flag: String, id: String, vipFlags: List<String>): String {
        val raw = id.substringAfter("@@")
        val comicId = raw.substringBefore(":")
        val chapterId = raw.substringAfter(":", "")
        Log.i(TAG, "[reader] comic=$comicId chapter=$chapterId")
        if (comicId.isEmpty() || chapterId.isEmpty()) return Result.error("章节参数异常")
        return try {
            val path = "/comic-api/v2/comic/getchapterdata"
            val q = "comic_id=$comicId&chapter_id=$chapterId&quality=middle"
            val sign = md5(path + q + TAIL_TAIL)
            val body = net("$BASE$path?$q$TAIL", mapOf(
                "User-Agent" to UA_API,
                "m-request-id" to sign,
                "access-token" to TOKEN
            )) ?: return Result.error("章节接口失败")

            val enc = JsonParser.parseString(body).asJsonObject.get("data")?.asString
            val json = enc?.let { decrypt(it) } ?: return Result.error("章节解密失败")
            val arr = JsonParser.parseString(json).asJsonArray
            val images = arr.mapNotNull { el ->
                if (el.isJsonPrimitive) el.asString.trim().takeIf { it.startsWith("http") } else null
            }
            Log.i(TAG, "[reader] 图片=${images.size}")
            if (images.isEmpty()) return Result.error("未找到图片")
            Result.get().setCommicPageData(
                ChapterData(chapterId = id, code = 200, data = ArrayList(images), msg = "", count = images.size)
            ).msg("success").url("").parse(0)
                .header(mapOf("Referer" to BASE, "User-Agent" to UA_API))
                .string()
        } catch (t: Throwable) {
            Log.e(TAG, "[reader] 失败：${t.javaClass.simpleName} ${t.message}")
            Result.error("取图失败：${t.message}")
        }
    }

    // ------------------------------------------------------------------ 内部

    /** "arsadata"+base64 → AES/CBC/PKCS5 解密 → JSON 文本 */
    private fun decrypt(raw: String): String? = try {
        val b64 = raw.removePrefix("arsadata")
        val data = Base64.decode(b64, Base64.DEFAULT)
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(AES_KEY.toByteArray(Charsets.UTF_8), "AES"),
            IvParameterSpec(AES_IV.toByteArray(Charsets.UTF_8))
        )
        String(cipher.doFinal(data), Charsets.UTF_8)
    } catch (t: Throwable) {
        Log.e(TAG, "[aes] 解密失败：${t.javaClass.simpleName} ${t.message}")
        null
    }

    private fun md5(s: String): String {
        val md = MessageDigest.getInstance("MD5")
        val bytes = md.digest(s.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder()
        for (b in bytes) sb.append(String.format("%02x", b))
        return sb.toString()
    }

    private fun encode(s: String): String =
        java.net.URLEncoder.encode(s, "UTF-8")

    private fun net(url: String, headers: Map<String, String> = emptyMap()): String? = try {
        com.github.catvod.spider.legado.Net.get(
            url,
            mapOf("User-Agent" to UA_API, "Referer" to BASE) + headers
        )
    } catch (t: Throwable) {
        Log.e(TAG, "[net] $url -> ${t.message}")
        null
    }

    companion object {
        private const val TAG = "QuanMian"
        private const val BASE = "https://api-cdn.kaimanhua.com"
        private const val KEY = "xs_r780"
        private const val UA_API = "okhttp/4.9.1"
        /** 明文接口用的公共参数（不带签名） */
        private const val TAIL =
            "&client-type=android&productname=qmmh&client-channel=xiaomi&platformname=android&client-version=1.4.8"
        /** 签名接口用的公共参数（末尾多 erciyuan2020，且拼在签名串里没有 ?） */
        private const val TAIL_TAIL =
            "&client-type=android&productname=qmmh&client-channel=xiaomi&platformname=android&client-version=1.4.8erciyuan2020"
        /** 站点题材（comic_sort → 中文），实测 27 个都能出数据 */
        private val GENRES = listOf(
            "maoxian" to "冒险", "shenmo" to "神魔", "mangai" to "漫改", "chuanyue" to "穿越",
            "jingpin" to "精品", "gufeng" to "古风", "xiuzhen" to "修真", "xuanhuan" to "玄幻",
            "wuxia" to "武侠", "rexue" to "热血", "zhanzhen" to "战争", "lianai" to "恋爱",
            "bazong" to "霸总", "dushi" to "都市", "hougong" to "后宫", "xixue" to "吸血",
            "gaoxiao" to "搞笑", "luoli" to "萝莉", "youxi" to "游戏", "shehui" to "社会",
            "xinzuo" to "新作", "shenghuo" to "生活", "dongzuo" to "动作", "lishi" to "历史",
            "tuili" to "推理", "xuanyi" to "悬疑", "chongwu" to "宠物"
        )
        private const val AES_KEY = "4548ded8c9e02690"
        private const val AES_IV = "1992360ee9bc4f8f"
        /**
         * 章节接口需要的 access-token。
         *
         * 这是站点 App 里的一个固定值，开源版本**不内置**任何抓包得到的凭据：
         * 想用这个站，请自己抓一次包，把 `v1_...` 整串替换到这里（或改成从
         * 本地配置读取）。没有 token 时该站只能看列表/详情，取图会失败。
         */
        private const val TOKEN = "PUT_YOUR_ACCESS_TOKEN_HERE"
    }
}
