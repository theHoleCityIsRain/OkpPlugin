package com.github.catvod.spider

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.github.catvod.bean.ChapterData
import com.github.catvod.bean.ChapterList
import com.github.catvod.bean.CommicChapter
import com.github.catvod.bean.Result
import com.github.catvod.crawler.CustomWebView
import com.google.gson.JsonParser
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 包子漫画（manhuafree / baozimh 系）专用解析器。
 *
 * 列表/搜索沿用规则；详情与图片走接口 + 站点自己的解码器：
 *
 *  详情页 HTML        → mid（data-mid="5"）
 *  章节列表           → GET https://v2.apikk.top/api/v2/manga/get?mid={mid}&mode=all
 *                        （不带 mode 只给 20 章：前 10 + 后 10）
 *  章节信息           → GET https://v2.apikk.top/api/v2/chapter/getinfo?m={mid}&c={cid}
 *                        返回 info.images = { images: "<加密串>", line: 3 }
 *  章节阅读页         → https://manhuafree.com/manga/{mangaSlug}/{chapterSlug}
 *                        父级 attributes.slug 就是 chapterSlug（如 5-432249-1）
 *
 * 图片不是明文，站点用 /assets/runtime/chapter-decoder.js 解出来再塞进 DOM：
 *   - 新版解码器挂在 window.__cimg.r(...) 上（是个对象，不是函数；老代码直接调
 *     window.__cimg(...) 会报 "window.__cimg is not a function"）
 *   - 图片 CDN：line==2 用 c-nd2-1.6wm.top，其余用 c-nd3-1.6wm.top，拼 item.url
 *
 * 所以取图分三步（先便宜后贵）：
 *   1) 接口若直接给明文数组（老接口/降级），直接拼 CDN
 *   2) 渲染章节阅读页，读 #chapcontent img 的 data-src（站点自己解密 + 注入）
 *   3) 退一步：在站点页面里手动加载 chapter-decoder.js，调 window.__cimg.r(enc)
 *
 * 详情必须返回 commicChapterData（ChapterList / CommicChapter），不是番剧的
 * list / vod_play_url。
 */
class BaoziSpider : JsonRuleSpider() {

    private data class Row(val order: Double, val title: String, val cid: String, val slug: String)

    override fun init(context: Context) {
        super.init(context)
        Log.i(TAG, "[build] BaoziSpider v3 (DOM + __cimg.r)")
    }

    // ------------------------------------------------------------------ 详情

    override fun detailContent(ids: List<String>): String {
        Log.e(TAG, "[reader] detailContent：${ids}")
        val raw = ids.firstOrNull().orEmpty()
        // id 是 JsonRuleSpider.pack(key, href) 出来的 "key@@href"，
        // 前半段就是 api.json 里的 key，from 必须与它一致（壳子靠 from 找回对应站点）
        val sep = raw.indexOf("@@")
        val siteKey = if (sep > 0) raw.substring(0, sep) else ""
        val pageUrl = if (sep > 0) raw.substring(sep + 2) else raw
        val base = baseOf(siteKey)
        return try {
            var html = net(pageUrl, base).orEmpty()
            var mid = findMid(html)
            Log.i(TAG, "[detail] html=${html.length} mid=$mid")
            if (mid == null) {
                html = renderHtml(pageUrl, base) ?: ""
                mid = findMid(html)
                Log.i(TAG, "[detail] render html=${html.length} mid=$mid")
            }
            if (mid == null) {
                Log.e(TAG, "[detail] 未找到 mid，页面片段：${html.take(300)}")
                return Result.error("未找到 mid")
            }

            // mode=all 才会返回全部章节；不带 mode 时服务端只给 20 章
            val body = net("$API/manga/get?mid=$mid&mode=all", base)
                ?: net("$API/manga/get?mid=$mid", base)
                ?: return Result.error("章节接口失败")
            val data = JsonParser.parseString(body).asJsonObject.getAsJsonObject("data")
            val title = data.get("title")?.asString.orEmpty()
            val cover = data.get("cover")?.asString.orEmpty()
            val desc = data.get("desc")?.asString.orEmpty()
            val mangaSlug = data.get("slug")?.asString.orEmpty()
            val from = siteKey.ifEmpty {
                sites.firstOrNull { it.url.isNotEmpty() && pageUrl.startsWith(it.url) }?.key
                    ?: sites.firstOrNull()?.key
                    ?: FROM
            }
            Log.i(TAG, "[detail] from=$from")

            val rows = data.getAsJsonArray("chapters").map { it.asJsonObject }.mapNotNull { o ->
                val cid = o.get("id")?.asString ?: return@mapNotNull null
                val a = o.getAsJsonObject("attributes") ?: return@mapNotNull null
                val name = a.get("title")?.asString ?: return@mapNotNull null
                val slug = a.get("slug")?.asString.orEmpty()
                val order = a.get("order")?.takeIf { it.isJsonPrimitive }?.asDouble ?: Double.MAX_VALUE
                Row(order, name, cid, slug)
            }.sortedBy { it.order }

            if (rows.isEmpty()) return Result.error("未找到章节")
            Log.i(TAG, "[detail] 首章=${rows.first().title} 末章=${rows.last().title}")
            Log.i(TAG, "[detail] $title 章节=${rows.size} mid=$mid mangaSlug=$mangaSlug")

            val chapterList = ChapterList(
                author = "",
                chapterList = rows.map {
                    CommicChapter(
                        chapterId = "$from@@$mid:${it.cid}:${it.slug}:$mangaSlug",
                        title = it.title,
                        from = from
                    )
                },
                comicId = mid,
                comicType = "",
                cover = cover,
                descs = desc,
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
        // chapterId = "key@@mid:cid:chapterSlug:mangaSlug"（带站点 key，才能认出是哪个域名）
        val sep = id.indexOf("@@")
        val key = if (sep > 0) id.substring(0, sep) else ""
        val raw = if (sep > 0) id.substring(sep + 2) else id.substringAfter("@@")
        val base = baseOf(key)
        val parts = raw.split(":")
        val mid = parts.getOrNull(0).orEmpty()
        val cid = parts.getOrNull(1).orEmpty()
        val chapterSlug = parts.getOrNull(2).orEmpty()
        val mangaSlug = parts.getOrNull(3).orEmpty()
        if (mid.isEmpty() || cid.isEmpty()) return super.playerContent(flag, id, vipFlags)

        val imgs = try {
            images(mid, cid, chapterSlug, mangaSlug, base)
        } catch (t: Throwable) {
            Log.e(TAG, "[reader] 取图失败：${t.javaClass.simpleName} ${t.message}")
            emptyList()
        }
        Log.i(TAG, "[reader] 图片=${imgs.size} m=$mid c=$cid")
        if (imgs.isEmpty()) return Result.error("未找到图片")
        return Result.get().setCommicPageData(
            ChapterData(chapterId = id, code = 200, data = ArrayList(imgs), msg = "", count = imgs.size)
        ).msg("success").url("").parse(0)
            .header(mapOf("Referer" to "$base/", "User-Agent" to UA_STR))
            .string()
    }

    // ------------------------------------------------------------------ 取图

    private fun images(mid: String, cid: String, chapterSlug: String, mangaSlug: String, base: String): List<String> {
        // 1) 章节接口：拿加密串（顺带 line 决定 CDN 线路），也兼容明文数组
        var line = 1
        var cipher: String? = null
        val plain = ArrayList<String>()
        net("$API/chapter/getinfo?m=$mid&c=$cid", base)?.let { body ->
            try {
                val info = JsonParser.parseString(body).asJsonObject
                    .getAsJsonObject("data")?.getAsJsonObject("info")
                val images = info?.getAsJsonObject("images")
                line = images?.get("line")?.takeIf { it.isJsonPrimitive }?.asInt ?: 1
                val raw = images?.get("images")
                when {
                    raw == null -> Log.w(TAG, "[images] 接口没有 images 字段")
                    raw.isJsonArray -> raw.asJsonArray.forEach { el ->
                        val u = if (el.isJsonPrimitive) el.asString
                        else el.takeIf { it.isJsonObject }?.asJsonObject?.get("url")?.asString
                        if (!u.isNullOrBlank()) plain.add(u)
                    }
                    raw.isJsonPrimitive -> {
                        val s = raw.asString
                        if (s.length > 64) cipher = s else Log.w(TAG, "[images] 加密串太短：${s.take(40)}")
                    }
                }
                Log.i(TAG, "[images] line=$line plain=${plain.size} cipher=${cipher?.length ?: 0}")
            } catch (t: Throwable) {
                Log.e(TAG, "[images] 接口解析失败：${t.message}")
            }
        }
        val cdn = if (line == 2) CDN2 else CDN1
        if (plain.isNotEmpty()) return plain.map { abs(it, cdn) }

        // 2) 渲染章节阅读页，读站点自己解出来并注入的 <img data-src>
        if (chapterSlug.isNotEmpty() && mangaSlug.isNotEmpty()) {
            val pageUrl = "$base/manga/$mangaSlug/$chapterSlug"
            val dom = scrapeChapterPage(pageUrl, base)
            if (dom.isNotEmpty()) {
                Log.i(TAG, "[images] DOM 命中 ${dom.size} 张")
                return dom.map { abs(it, cdn) }
            }
        } else {
            Log.w(TAG, "[images] 缺 slug，跳过 DOM 方案（chapterSlug=$chapterSlug mangaSlug=$mangaSlug）")
        }

        // 3) 退一步：手动加载站点解码器，调 window.__cimg.r()
        cipher?.let { enc ->
            val decoded = decodeViaCimg(enc, base)
            if (!decoded.isNullOrBlank()) {
                val urls = try {
                    JsonParser.parseString(unquote(decoded)).asJsonArray.mapNotNull { el ->
                        if (el.isJsonPrimitive) el.asString
                        else el.takeIf { it.isJsonObject }?.asJsonObject?.get("url")?.asString
                    }.filter { it.isNotBlank() }
                } catch (t: Throwable) {
                    Log.e(TAG, "[images] 解码结果不是 JSON：${decoded.take(120)}")
                    emptyList()
                }
                if (urls.isNotEmpty()) {
                    Log.i(TAG, "[images] __cimg 命中 ${urls.size} 张")
                    return urls.map { abs(it, cdn) }
                }
            }
        }
        return emptyList()
    }

    /** 相对路径补全：/comic/xx.jpg + https://c-nd3-1.6wm.top */
    private fun abs(url: String, cdn: String): String {
        val u = url.trim()
        return when {
            u.startsWith("http") -> u
            u.startsWith("//") -> "https:$u"
            u.startsWith("/") -> cdn + u
            else -> "$cdn/$u"
        }
    }

    /** 方案 2：渲染章节页，等 #chapcontent 里的 img 出现（站点解密后写 data-src） */
    private fun scrapeChapterPage(pageUrl: String, base: String): List<String> {
        val setup = """
            window.__okpEval = null;
            (function(){
              var t0 = Date.now();
              function tick(){
                try{
                  var nodes = document.querySelectorAll('#chapcontent img');
                  var out = [];
                  for (var i = 0; i < nodes.length; i++) {
                    var el = nodes[i];
                    var s = el.getAttribute('data-src') || el.getAttribute('data-path') || el.getAttribute('src') || '';
                    if (s && s.indexOf('data:') !== 0) out.push(s);
                  }
                  if (out.length > 0) { window.__okpEval = 'OK:' + encodeURIComponent(JSON.stringify(out)); return; }
                }catch(e){}
                if (Date.now() - t0 < 12000) setTimeout(tick, 300);
              }
              tick();
            })();
        """.trimIndent()
        return useWebView { web ->
            Log.i(TAG, "[dom] 打开 $pageUrl")
            val out = web.syncEval(
                url = pageUrl,
                setupJs = "javascript:$setup",
                probeJs = "javascript:window.__okpEval",
                headers = mapOf("User-Agent" to UA_STR, "Referer" to "$base/")
            )
            toList(out, "[dom]")
        } ?: emptyList()
    }

    /** 方案 3：加载章节解码器，调 window.__cimg.r(...) */
    private fun decodeViaCimg(cipher: String, base: String): String? {
        val quoted = JSONObject.quote(cipher)
        val setup = """
            window.__okpEval = null;
            (function(){
              function done(v){ window.__okpEval = v; }
              function ok(arr){ done('OK:' + encodeURIComponent(JSON.stringify(arr))); }
              function bad(m){ done('ERR:' + encodeURIComponent(String(m))); }
              function run(){
                try{
                  if (!(window.__cimg && typeof window.__cimg.r === 'function')) return false;
                  window.__cimg.r($quoted).then(function(a){
                    var out = (a || []).map(function(x){
                      return typeof x === 'string' ? x : ((x && (x.url || x.path)) || '');
                    });
                    ok(out);
                  }).catch(function(e){
                    bad((e && e.message) || e);
                  });
                  return true;
                }catch(e){ bad((e && e.message) || e); return true; }
              }
              if (run()) return;
              var s = document.createElement('script');
              s.src = '/assets/runtime/chapter-decoder.js';
              s.onload = function(){ if (!run()) bad('decoder-ready-but-no-r'); };
              s.onerror = function(){ bad('decoder-load-failed'); };
              document.head.appendChild(s);
            })();
        """.trimIndent()
        return useWebView { web ->
            Log.i(TAG, "[cimg] 站点首页加载解码器")
            val out = web.syncEval(
                url = "$base/",
                setupJs = "javascript:$setup",
                probeJs = "javascript:window.__okpEval",
                headers = mapOf("User-Agent" to UA_STR, "Referer" to "$base/")
            )
            if (out == null) {
                Log.w(TAG, "[cimg] 超时/空结果")
                null
            } else if (out.startsWith("ERR:")) {
                Log.w(TAG, "[cimg] 失败：${unquote(out.removePrefix("ERR:"))}")
                null
            } else out
        }
    }

    private fun toList(payload: String?, tag: String): List<String> {
        if (payload.isNullOrBlank()) {
            Log.w(TAG, "$tag 结果为空（可能超时）")
            return emptyList()
        }
        if (payload.startsWith("ERR:")) {
            Log.w(TAG, "$tag 结果异常：${unquote(payload.removePrefix("ERR:"))}")
            return emptyList()
        }
        val json = unquote(payload.removePrefix("OK:"))
        return try {
            JsonParser.parseString(json).asJsonArray.mapNotNull { el ->
                if (el.isJsonPrimitive) el.asString.takeIf { it.isNotBlank() } else null
            }
        } catch (t: Throwable) {
            Log.e(TAG, "$tag 解析失败：${t.message} ${json.take(120)}")
            emptyList()
        }
    }

    /** JS 里做过 encodeURIComponent，这里还原（避免 "" 里的转义把 JSON 弄坏） */
    private fun unquote(s: String): String = try {
        java.net.URLDecoder.decode(s, "UTF-8")
    } catch (t: Throwable) {
        s
    }

    /** 每次新建 WebView（复用在上一轮的 onPageFinished 里会被提前放行） */
    private fun <T> useWebView(block: (CustomWebView) -> T?): T? {
        val ctx = context ?: run {
            Log.e(TAG, "[web] context 为空，无法用 WebView")
            return null
        }
        var wv: CustomWebView? = null
        val latch = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post {
            try {
                wv = CustomWebView.create(ctx, UA_STR)
            } catch (t: Throwable) {
                Log.e(TAG, "[web] 创建失败：${t.message}")
            } finally {
                latch.countDown()
            }
        }
        try {
            latch.await(8, TimeUnit.SECONDS)
        } catch (t: Throwable) {
        }
        val web = wv ?: return null
        return try {
            block(web)
        } catch (t: Throwable) {
            Log.e(TAG, "[web] 执行失败：${t.javaClass.simpleName} ${t.message}")
            null
        } finally {
            Handler(Looper.getMainLooper()).post { try { web.destroy() } catch (t: Throwable) {} }
        }
    }

    // ------------------------------------------------------------------ 杂项

    private fun findMid(html: String): String? {
        val m = MID_RE.find(html) ?: return null
        return m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }
    }

    /** 站点基地址：单站插件/多站共用都取 api.json 里该 key 的 ext.url */
    private fun baseOf(key: String): String =
        (sites.firstOrNull { it.key == key }?.url ?: SITE).trim().trimEnd('/')

    private fun net(url: String, base: String = SITE): String? = try {
        com.github.catvod.spider.legado.Net.get(
            url,
            mapOf("Referer" to "$base/", "User-Agent" to UA_STR)
        )
    } catch (t: Throwable) {
        Log.e(TAG, "[net] $url -> ${t.message}")
        null
    }

    companion object {
        /** 页面里可能是 data-mid="3"，也可能是 "mid":30032，两种都认 */
        private val MID_RE = Regex("data-mid=\"(\\d+)\"|\"mid\"\\s*:\\s*\"?(\\d+)")
        private const val SITE = "https://manhuafree.com"
        private const val API = "https://v2.apikk.top/api/v2"
        private const val CDN1 = "https://c-nd3-1.6wm.top"
        private const val CDN2 = "https://c-nd2-1.6wm.top"
        private const val FROM = "xs_r120"
        private const val UA_STR =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 16_0 like Mac OS X) AppleWebKit/605.1.15 Mobile/15E148"
        private const val TAG = "Baozi"
    }
}
