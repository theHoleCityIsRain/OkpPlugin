package com.github.catvod.spider

import android.util.Log
import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.Context
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject

/**
 * 规则里的 JS 求值，用 Rhino（纯 Java，无 native 依赖）。
 *
 * 相比 QuickJS：
 *   + 插件瘦 jar 可直接用，无需 .so、无 ABI 问题
 *   + 行为更接近开源阅读（它用的就是 Rhino）
 *   - 只支持 ES5 + 部分 ES6
 *
 * 注入的变量：result / baseUrl / java.*
 */
object JsEval {

    private const val TAG = "JsEval"

    fun eval(script: String, result: String, baseUrl: String = ""): String {
        if (script.isBlank()) return ""
        var cx: Context? = null
        return try {
            cx = Context.enter()
            cx.optimizationLevel = -1
            try {
                cx.languageVersion = Context.VERSION_ES6
            } catch (e: Throwable) {
                // 老版本 Rhino 没有 VERSION_ES6
            }
            val scope = cx.initStandardObjects()

            ScriptableObject.putProperty(scope, "result", result)
            ScriptableObject.putProperty(scope, "baseUrl", baseUrl)
            ScriptableObject.putProperty(scope, "java", javaBridge(cx, scope))

            // 依次尝试：表达式 → 语句块 → 原样
            val attempts = listOf(
                "(function(){ return ($script) })()",
                "(function(){\n$script\n})()",
                script
            )
            for (code in attempts) {
                try {
                    val v = cx.evaluateString(scope, code, "rule", 1, null)
                    val s = Context.toString(v)
                    if (s.isNotEmpty() && s != "undefined" && s != "null") return s
                } catch (t: Throwable) {
                    // 换下一种写法
                }
            }
            ""
        } catch (t: Throwable) {
            Log.w(TAG, "[js] 求值失败：${t.javaClass.simpleName} ${t.message}")
            ""
        } finally {
            try {
                Context.exit()
            } catch (t: Throwable) {
                // 忽略
            }
        }
    }

    /** 把字符串里的 ${...} 逐个求值替换 */
    fun inline(template: String, result: String, baseUrl: String = ""): String {
        if (!template.contains("\${")) return template
        return Regex("\\$\\{(.+?)}").replace(template) { m ->
            eval(m.groupValues[1], result, baseUrl)
        }
    }

    // ---------------------------------------------------------------- java.*

    private class Fn(private val body: (Array<Any?>) -> Any?) : BaseFunction() {
        override fun call(cx: Context?, scope: Scriptable?, thisObj: Scriptable?, args: Array<Any?>?): Any? =
            body(args ?: emptyArray())
    }

    private fun javaBridge(cx: Context, scope: Scriptable): ScriptableObject {
        val o = cx.newObject(scope) as ScriptableObject
        fun put(name: String, body: (Array<Any?>) -> Any?) {
            ScriptableObject.putProperty(o, name, Fn(body))
        }
        fun arg(args: Array<Any?>, i: Int): String =
            if (args.size > i) Context.toString(args[i]) else ""

        put("ajax") { a -> runCatching { http(arg(a, 0)) }.getOrDefault("") }
        put("base64Encode") { a ->
            android.util.Base64.encodeToString(arg(a, 0).toByteArray(), android.util.Base64.NO_WRAP)
        }
        put("base64Decode") { a ->
            runCatching {
                String(android.util.Base64.decode(arg(a, 0), android.util.Base64.NO_WRAP), Charsets.UTF_8)
            }.getOrDefault("")
        }
        put("md5Encode") { a -> md5(arg(a, 0), 32) }
        put("md5Encode16") { a -> md5(arg(a, 0), 16) }
        put("encodeURI") { a -> java.net.URLEncoder.encode(arg(a, 0), "UTF-8") }
        put("randomUUID") { _ -> java.util.UUID.randomUUID().toString() }
        put("log") { a -> Log.i(TAG, "[js] ${a.joinToString(" ") { Context.toString(it) }}"); "" }
        return o
    }

    private fun md5(text: String, len: Int): String {
        val d = java.security.MessageDigest.getInstance("MD5").digest(text.toByteArray())
        val hex = d.joinToString("") { "%02x".format(it) }
        return if (len == 16) hex.substring(8, 24) else hex
    }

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
            .build()
    }

    private fun http(url: String): String {
        if (url.isBlank()) return ""
        val req = okhttp3.Request.Builder().url(url)
            .header("User-Agent", "Mozilla/5.0 (iPhone; CPU iPhone OS 16_0 like Mac OS X) AppleWebKit/605.1.15 Mobile/15E148")
            .build()
        return client.newCall(req).execute().use { it.body?.string().orEmpty() }
    }

    /**
     * 带 jsLib 的表达式求值：先执行书源的 js 库（定义 bhost() 之类），再求表达式。
     * 注入 source.getVariable()，兼容阅读里 this.source 的用法。
     */
    fun evalWithLib(expr: String, lib: String, baseUrl: String = "", variables: String = ""): String {
        if (expr.isBlank()) return ""
        var ctx: Context? = null
        return try {
            ctx = Context.enter()
            ctx.optimizationLevel = -1
            try { ctx.languageVersion = Context.VERSION_ES6 } catch (t: Throwable) {}
            val scope = ctx.initStandardObjects()
            ScriptableObject.putProperty(scope, "baseUrl", baseUrl)
            // source 对象：提供 getVariable()
            val src = ctx.newObject(scope)
            val vars = variables
            ScriptableObject.putProperty(src, "getVariable", BaseFunction().let { _ ->
                object : BaseFunction() {
                    override fun call(cx: Context?, sc: Scriptable?, thisObj: Scriptable?, args: Array<Any?>?): Any = vars
                }
            })
            ScriptableObject.putProperty(scope, "source", src)
            if (lib.isNotBlank()) {
                try { ctx.evaluateString(scope, lib, "jsLib", 1, null) } catch (t: Throwable) {
                    android.util.Log.w("JsEval", "[jsLib] 执行失败：${t.message}")
                }
            }
            val code = "(function(){ return ($expr) })()"
            Context.toString(ctx.evaluateString(scope, code, "expr", 1, null))
        } catch (t: Throwable) {
            android.util.Log.w("JsEval", "[expand] $expr -> ${t.javaClass.simpleName} ${t.message}")
            ""
        } finally {
            try { Context.exit() } catch (t: Throwable) {}
        }
    }

}
