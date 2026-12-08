package com.github.catvod.crawler

import android.annotation.SuppressLint
import android.content.Context
import android.content.DialogInterface
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.Log
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.orhanobut.logger.Logger
import java.io.ByteArrayInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 支持同步获取网页完整 HTML 内容的 CustomWebView（Android 原生 WebView 版）
 * 核心功能：子线程调用、主线程执行 WebView 操作、阻塞等待返回完整 HTML（无 X5 内核依赖）
 */
class CustomWebView(context: Context, val userAgent: String) : WebView(context),
    DialogInterface.OnDismissListener {

    // 全局主线程 Handler（避免重复创建，确保所有任务调度到主线程）
    private val mainHandler = Handler(Looper.getMainLooper())

    // 空响应（用于拦截无效请求，非空初始化）
    private val empty: WebResourceResponse = WebResourceResponse(
        "text/plain",
        "utf-8",
        ByteArrayInputStream("".toByteArray())
    )

    // 超时任务（延迟初始化，非空）
    private lateinit var timer: Runnable

    // 同步结果存储
    private var completeHtml: String? = ""
    private var requestHeaders: Map<String, String>? = null
    private var isSuccess = false
    // 轮询抓取：JS 渲染后 DOM 会持续增长，取最长的一次
    private var pollCount = 0
    private var bestHtml = ""
    private var from: String? = null
    // 本轮抓取是否已经交付结果；防止 stop() 触发的 onPageFinished 再次唤醒下一轮
    @Volatile
    private var finished = false
    private var key: String? = null

    // 阻塞计数器（用于同步等待）
    private var countDownLatch: CountDownLatch? = null

    // 同步返回结果实体类
    data class HtmlResult(
        val isSuccess: Boolean,
        val html: String,
        val headers: Map<String, String>?,
        val from: String?
    )

    init {
        Log.e("playerContent", "CustomWebView----init")
        initSettings()
    }

    /**
     * 初始化 WebView 配置（适配 Android 原生 WebView，开启必要功能）
     */
    @SuppressLint("SetJavaScriptEnabled")
    private fun initSettings() {
        // 初始化超时任务：超时后标记失败并释放阻塞（主线程执行）
        timer = Runnable {
            Log.e("playerContent", "CustomWebView----超时任务执行")
            isSuccess = false
            countDownLatch?.countDown()
            stop(true)
        }

        // 配置原生 WebView 各项参数（apply 简化重复调用，确保配置生效）
        settings.apply {
            setSupportZoom(true)
            setUseWideViewPort(true)
            setDatabaseEnabled(true)
            setBlockNetworkImage(true) // 关闭图片加载，提升抓取速度
            setDomStorageEnabled(true) // 开启 DOM 存储，支持异步渲染网页（关键）
            setJavaScriptEnabled(true) // 必须开启，才能执行 JS 获取完整 HTML
            setBuiltInZoomControls(true)
            setDisplayZoomControls(false)
            setLoadWithOverviewMode(true)
            setUserAgentString(userAgent) // 设置自定义 User-Agent
            setMediaPlaybackRequiresUserGesture(false)
            setJavaScriptCanOpenWindowsAutomatically(false)

            // 原生 WebView 混合内容配置（Android 5.0+ 支持，允许 http/https 混合加载）
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW)
            }
        }

        // 设置原生 WebViewClient（处理页面加载、SSL 错误、HTML 抓取回调）
        setWebViewClient(webViewClient())
    }

    /**
     * 同步抓取网页完整 HTML（供子线程调用，不可在主线程执行）
     * @param key 站点标识（自定义，可留空）
     * @param from 来源标识（自定义，可留空）
     * @param headers 请求头（模拟浏览器请求，提升兼容性）
     * @param url 目标网页 URL
     * @return 封装后的 HTML 抓取结果
     */
    fun syncStart(
        key: String?,
        from: String?,
        headers: Map<String, String>,
        url: String
    ): HtmlResult {
        // 1. 初始化同步相关变量
        countDownLatch = CountDownLatch(1)
        completeHtml = ""
        finished = false
        pollCount = 0
        bestHtml = ""
        requestHeaders = headers
        isSuccess = false
        this.from = from
        this.key = key

        // 2. 强制切换到主线程执行 WebView 核心操作（避免 CalledFromWrongThreadException）
        try {
            mainHandler.post {
                Log.e("playerContent", "-----syncStart---------主线程任务开始执行")
                // 验证：当前是否为主线程（日志输出 true）
                val isMainThread = Looper.myLooper() == Looper.getMainLooper()
                Log.e("playerContent", "-----syncStart---------是否主线程：$isMainThread")

                // 投递超时任务（30 秒后执行，超时自动终止，主线程执行）
                mainHandler.postDelayed(timer, TIMEOUT_PARSE_WEB)

                // 启动 WebView 加载网页（核心操作，主线程执行）
                start(url, headers)
            }
        } catch (e: Exception) {
            Log.e("playerContent", "-----syncStartEx---------${e.message}")
            isSuccess = false
            countDownLatch?.countDown()
        }

        // 3. 子线程阻塞等待，直到 HTML 抓取完成或超时
        try {
            countDownLatch?.await()
        } catch (e: InterruptedException) {
            Logger.e(TAG, "子线程阻塞被中断", e)
            Thread.currentThread().interrupt()
        }

        // 4. 阻塞解除，同步返回抓取结果（空安全处理，避免空指针）
        return HtmlResult(
            isSuccess,
            completeHtml ?: "",
            requestHeaders,
            this.from
        )
    }

    /**
     * 内部方法：初始化 Cookie 并加载网页（原生 WebView 适配）
     */
    private fun start(url: String, headers: Map<String, String>) {
        try {
            Log.e("playerContent", "-----start---------$url")
            // 原生 CookieManager 配置（支持第三方 Cookie，Android 5.0+ 适配）
            val cookieManager = CookieManager.getInstance()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                cookieManager.setAcceptThirdPartyCookies(this, true)
            } else {
                cookieManager.setAcceptCookie(true)
            }

            // 检查并设置请求头中的 User-Agent
            checkHeader(headers)

            // 加载目标 URL（带请求头，原生 WebView 5.0+ 支持）
            loadUrlWithHeaders(url, headers)
        } catch (e: Exception) {
            Log.e("playerContent", "-----startException---------${e.message}")
            isSuccess = false
            countDownLatch?.countDown()
        }
    }

    /**
     * 内部方法：检查请求头，优先使用请求头中的 User-Agent
     */
    private fun checkHeader(headers: Map<String, String>) {
        // 遍历请求头，若存在 User-Agent 则覆盖默认值
        headers.forEach { (key, value) ->
            if ("User-Agent".equals(key, ignoreCase = true) && !value.isNullOrEmpty()) {
                settings.userAgentString = value
                return@forEach
            }
        }
        // 若请求头中无 User-Agent，使用构造方法传入的默认值
        settings.userAgentString = userAgent
    }

    /**
     * 配置原生 WebViewClient，处理页面加载回调和 HTML 抓取
     */
    private fun webViewClient(): WebViewClient {
        return object : WebViewClient() {
            /**
             * 拦截资源请求（可选，此处仅返回空响应避免无效请求）
             */
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? {
                // 仅 Android 5.0+ 支持 WebResourceRequest
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
                    return super.shouldInterceptRequest(view, request)
                }
                // 主文档必须放行：返回空响应会让页面变成 <html><head></head><body></body></html>
                val resp = super.shouldInterceptRequest(view, request)
                if (resp != null) return resp
                if (request.isForMainFrame) return null
                return empty
            }

            /**
             * 页面加载完成回调（主线程执行，关键：在此处获取完整 HTML）
             */
            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                Log.e("playerContent", "-----onPageFinished---------$url")

                // 验证：当前是否为主线程（日志输出 true）
                val isMainThread = Looper.myLooper() == Looper.getMainLooper()
                Log.e("playerContent", "-----onPageFinished---------是否主线程：$isMainThread")

                // 本轮已有结果（stop() 会再触发一次 onPageFinished），直接忽略
                if (finished) return
                // 忽略空白页面，避免无效操作
                if (url == BLANK) return

                // 核心：获取网页完整 HTML 内容
                // 轮询抓取：页面 JS（解密章节图片）会在 onPageFinished 之后
                // 继续往 DOM 里插节点，只抓一次往往拿到的是壳。
                mainHandler.postDelayed({ pollHtml(view) }, 800L)
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                Log.e("playerContent", "-----onPageStarted---------$url")
                super.onPageStarted(view, url, favicon)
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError
            ) {
                Log.e("playerContent", "-----onReceivedError---------$url code=${error.errorCode} desc=${error.description}")
                super.onReceivedError(view, request, error)
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                response: WebResourceResponse
            ) {
                Log.e("playerContent", "-----onReceivedHttpError---------$url code=${response.statusCode}")
                super.onReceivedHttpError(view, request, response)
            }


            /**
             * 忽略 SSL 错误，保证特殊网页正常加载（如自签名证书网站）
             */
            @SuppressLint("WebViewClientOnReceivedSslError")
            override fun onReceivedSslError(
                view: WebView,
                handler: SslErrorHandler,
                error: SslError
            ) {
                // 继续加载网页（忽略 SSL 错误），请勿在正式环境随意使用（存在安全风险）
                handler.proceed()
            }

            /**
             * 不拦截 URL 跳转，保证网页完整加载（如异步渲染需要的跳转）
             */
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
                Log.e("playerContent", "-----shouldOverrideUrlLoading---------$url")
                return false
            }
        }
    }

    /**
     * 轮询抓取：最多 8 次、每次间隔 800ms，取最长的一次结果。
     * 用于内容由 JS 异步插入的页面（章节图片、动态列表等）。
     */
    private fun pollHtml(view: WebView) {
        if (finished) return
        val js = "javascript:window.document.documentElement.outerHTML;"
        view.evaluateJavascript(js) { htmlResult ->
            if (finished) return@evaluateJavascript
            val h = removeSurroundingQuotes(htmlResult)
            if (h.length > bestHtml.length) bestHtml = h
            pollCount++
            if (pollCount >= 8) {
                finished = true
                completeHtml = bestHtml
                isSuccess = completeHtml?.isNotBlank()==true
                Log.e("playerContent", "-----pollHtml---------结束 len=${completeHtml?.length} 轮次=$pollCount")
                countDownLatch?.countDown()
                stop(false)
            } else {
                mainHandler.postDelayed({ pollHtml(view) }, 800L)
            }
        }
    }

    /**
     * 核心方法：通过 JavaScript 获取网页完整 HTML 内容，完成后释放阻塞
     */
    @SuppressLint("JavascriptInterface")
    private fun getCompleteHtml(view: WebView) {
        // JS 脚本：获取整个 HTML 文档的完整内容（包括异步渲染的内容，关键）
        val jsScript = "javascript:window.document.documentElement.outerHTML;"

        // 原生 WebView 执行 JS 脚本（Android 4.4+ 支持，主线程执行）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            view.evaluateJavascript(jsScript) { htmlResult ->
                if (finished) return@evaluateJavascript
                finished = true
                Log.e("playerContent", "-----getCompleteHtml---------HTML 抓取完成")
                // 1. 处理返回结果，去除首尾多余引号（evaluateJavascript 返回结果带引号）
                completeHtml = removeSurroundingQuotes(htmlResult)

                // 2. 标记抓取成功（非空且非空白即为成功）
                isSuccess = !TextUtils.isEmpty(completeHtml) && !completeHtml.isNullOrBlank()

                // 3. 计数器减 1，释放子线程阻塞（同步返回结果）
                countDownLatch?.countDown()

                // 4. 停止 WebView 并释放资源，避免内存泄漏
                stop(false)
            }
        } else {
            // 低版本兼容（Android < 4.4），直接加载 JS 脚本（无法获取返回值，仅作降级处理）
            view.loadUrl(jsScript)
            isSuccess = false
            countDownLatch?.countDown()
            stop(false)
        }
    }

    /**
     * 辅助方法：去除 HTML 结果首尾的双引号（处理 evaluateJavascript 返回结果格式）
     */
    private fun removeSurroundingQuotes(content: String): String {
        if (TextUtils.isEmpty(content)) return ""
        return if (content.startsWith("\"") && content.endsWith("\"")) {
            content.substring(1, content.length - 1)
        } else content
    }

    /**
     * 停止 WebView 操作，释放相关资源（避免内存泄漏）
     * @param error 是否为错误终止
     */
    /**
     * 加载页面后注入 JS，并轮询取回结果（用于调用页面里的解密函数）。
     *  - setupJs：在页面加载完成后执行一次，可写 window.__okpEval
     *  - probeJs：每次轮询读取结果，返回 "null" 表示还没好
     */
    fun syncEval(
        url: String,
        setupJs: String,
        probeJs: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 20000
    ): String? {
        requestHeaders = headers
        finished = false
        val latch = CountDownLatch(1)
        var result: String? = null

        val start = Runnable {
            val view = this
            view.webViewClient = object : WebViewClient() {
                override fun onPageFinished(v: WebView?, u: String?) {
                    super.onPageFinished(v, u)
                    v?.evaluateJavascript(setupJs) { Log.i("CustomWebView", "[syncEval] setup ok") }
                    poll(0)
                }

                private fun poll(count: Int) {
                    if (count > 60 || result != null) {
                        latch.countDown(); return
                    }
                    mainHandler.postDelayed({
                        view.evaluateJavascript(probeJs) { raw ->
                            val v = removeSurroundingQuotes(raw)
                            if (v.isNotEmpty() && v != "null" && v != "undefined") {
                                result = v
                                latch.countDown()
                            } else {
                                poll(count + 1)
                            }
                        }
                    }, 250L)
                }
            }
            view.loadUrl(url)
        }
        mainHandler.post(start)
        try { latch.await(timeoutMs, TimeUnit.MILLISECONDS) } catch (t: Throwable) {}
        Log.i("CustomWebView", "[syncEval] done len=${result?.length ?: 0}")
        return result
    }

    fun stop(error: Boolean) {
        Log.e("playerContent", "-----stop---------$error")
        // 停止网页加载
        stopLoading()

        // 加载空白页面，清除当前页面状态
        loadUrl(BLANK)

        // 移除未执行的超时任务，避免内存泄漏和空指针
        mainHandler.removeCallbacks(timer)

        // 从父容器中移除 WebView，避免内存泄漏
        if (parent != null) {
            (parent as ViewGroup).removeView(this)
        }

        // 销毁 WebView，释放所有资源（Android 5.0+ 支持）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            destroy()
        }
    }

    /**
     * 辅助方法：原生 WebView 带请求头加载 URL（兼容 Android 5.0+）
     */
    private fun loadUrlWithHeaders(url: String, headers: Map<String, String>) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            // Android 5.0+ 直接支持带请求头加载 URL
            loadUrl(url, headers)
        } else {
            // 低版本（< 5.0）不支持直接带请求头，直接加载 URL（仅保留 User-Agent 配置）
            loadUrl(url)
        }
    }

    /**
     * 对话框关闭回调，标记抓取失败并释放阻塞
     */
    override fun onDismiss(dialog: DialogInterface) {
        isSuccess = false
        countDownLatch?.countDown()
        stop(true)
    }

    companion object {
        // 常量定义
        private val TAG = CustomWebView::class.java.simpleName
        private const val BLANK = "about:blank" // 空白页面 URL
        private const val TIMEOUT_PARSE_WEB = 120000L // 30 秒超时配置（可自定义修改）

        /**
         * 创建 CustomWebView 实例（无 X5 内核初始化，直接返回原生 WebView 实例）
         */
        fun create(context: Context, userAgent: String): CustomWebView {
            return CustomWebView(context, userAgent)
        }
    }
}