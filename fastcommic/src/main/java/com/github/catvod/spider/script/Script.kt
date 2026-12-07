package com.script

import org.mozilla.javascript.Context
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import kotlin.coroutines.CoroutineContext

/**
 * 桩：阅读的 JS 运行时封装，这里用 Rhino 实现。
 * AnalyzeRule/AnalyzeUrl 通过 RhinoScriptEngine.compile/eval 使用。
 */

/** 当前书源的 jsLib（由 spider 在 init 时设置） */
@Volatile
var jsLibSource: String = ""

/**
 * 暴露给 JS 的 java.* 对象。
 * 阅读里这些方法由 AnalyzeRule 实现，我们这里独立成一个类，
 * 避免去改 AnalyzeRule 的 override 集合。
 */
class JsJava(private val rule: Any?) {

    fun ajax(url: String): String? = try {
        val req = okhttp3.Request.Builder().url(url)
            .header("User-Agent", "Mozilla/5.0 (iPhone; CPU iPhone OS 16_0 like Mac OS X) AppleWebKit/605.1.15 Mobile/15E148")
            .build()
        NetClient.client.newCall(req).execute().use { it.body?.string() }
    } catch (t: Throwable) { null }

    fun getString(rule: String): String = try {
        val m = rule0()?.javaClass?.getMethod("getString", String::class.java, Any::class.java, Boolean::class.javaPrimitiveType)
        m?.invoke(rule0(), rule, null, false)?.toString().orEmpty()
    } catch (t: Throwable) { "" }

    /** java.getElements(rule)：把选择器结果交给 JS（返回给 AnalyzeRule 用） */
    fun getElements(rule: String): Any? = try {
        rule0()?.javaClass?.getMethod("getElements", String::class.java)
            ?.invoke(rule0(), rule)
    } catch (t: Throwable) {
        android.util.Log.w("js", "[getElements] ${t.message}")
        null
    }

    fun getElement(rule: String): Any? = try {
        val list = getElements(rule) as? List<*>
        list?.firstOrNull()
    } catch (t: Throwable) { null }

    fun base64Encode(str: String): String =
        android.util.Base64.encodeToString(str.toByteArray(), android.util.Base64.NO_WRAP)

    fun base64Decode(str: String): String = try {
        String(android.util.Base64.decode(str, android.util.Base64.NO_WRAP))
    } catch (t: Throwable) { "" }

    fun md5Encode(str: String): String = md5(str)
    fun md5Encode16(str: String): String = md5(str).substring(8, 24)

    /** AES 解密：transformation 形如 AES/CBC/PKCS5Padding */
    fun aesBase64DecodeToString(data: String, key: String, transformation: String, iv: String?): String = try {
        val parts = transformation.split("/")
        val algo = parts[0]
        val mode = parts.getOrElse(1) { "CBC" }
        val pad = parts.getOrElse(2) { "PKCS5Padding" }
        val secret = javax.crypto.spec.SecretKeySpec(key.toByteArray(), algo)
        val cipher = javax.crypto.Cipher.getInstance("$algo/$mode/$pad")
        val ivSpec = if (mode == "CBC") javax.crypto.spec.IvParameterSpec(iv?.toByteArray() ?: key.toByteArray()) else null
        if (ivSpec != null) cipher.init(javax.crypto.Cipher.DECRYPT_MODE, secret, ivSpec)
        else cipher.init(javax.crypto.Cipher.DECRYPT_MODE, secret)
        String(cipher.doFinal(android.util.Base64.decode(data, android.util.Base64.NO_WRAP)))
    } catch (t: Throwable) { "" }

    fun aesEncodeToString(data: String, key: String, transformation: String, iv: String?): String = try {
        val parts = transformation.split("/")
        val algo = parts[0]
        val mode = parts.getOrElse(1) { "CBC" }
        val pad = parts.getOrElse(2) { "PKCS5Padding" }
        val secret = javax.crypto.spec.SecretKeySpec(key.toByteArray(), algo)
        val cipher = javax.crypto.Cipher.getInstance("$algo/$mode/$pad")
        val ivSpec = if (mode == "CBC") javax.crypto.spec.IvParameterSpec(iv?.toByteArray() ?: key.toByteArray()) else null
        if (ivSpec != null) cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, secret, ivSpec)
        else cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, secret)
        android.util.Base64.encodeToString(cipher.doFinal(data.toByteArray()), android.util.Base64.NO_WRAP)
    } catch (t: Throwable) { "" }

    fun timeFormat(time: Any?): String = time?.toString().orEmpty()

    fun log(msg: Any?) { android.util.Log.i("js", Context.toString(msg)) }

    private fun rule0(): Any? = rule

    companion object {
        fun md5(s: String): String {
            val d = java.security.MessageDigest.getInstance("MD5").digest(s.toByteArray())
            return d.joinToString("") { "%02x".format(it) }
        }
    }
}

/** 网络客户端（信任所有证书） */
object NetClient {
    val client: okhttp3.OkHttpClient by lazy {
        val tm = object : javax.net.ssl.X509TrustManager {
            override fun checkClientTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
        }
        val ctx = javax.net.ssl.SSLContext.getInstance("TLS")
        ctx.init(null, arrayOf<javax.net.ssl.TrustManager>(tm), java.security.SecureRandom())
        okhttp3.OkHttpClient.Builder()
            .sslSocketFactory(ctx.socketFactory, tm)
            .hostnameVerifier { _, _ -> true }
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }
}

/** 把绑定写进一个 Scriptable（带 prototype，供 scope 链复用） */
fun buildScriptBindings(block: (MutableMap<String, Any?>) -> Unit): Scriptable {
    val ctx = Context.enter()
    try {
        ctx.optimizationLevel = -1
        val scope = ctx.initStandardObjects()
        val map = HashMap<String, Any?>()
        block(map)
        for ((k, v) in map) {
            val value = if (k == "java" && v !is JsJava) JsJava(v) else v
            ScriptableObject.putProperty(scope, k, Context.javaToJS(value, scope))
        }
        // 书源的 jsLib（bhost() 之类）在这里预加载
        if (jsLibSource.isNotBlank()) {
            try {
                ctx.evaluateString(scope, jsLibSource, "jsLib", 1, null)
            } catch (t: Throwable) {
                android.util.Log.w("script", "[jsLib] 执行失败：${t.message}")
            }
        }
        return scope
    } finally {
        Context.exit()
    }
}

class CompiledScript(private val source: String) {

    fun eval(scope: Scriptable?, context: CoroutineContext?): Any? {
        val ctx = Context.enter()
        return try {
            ctx.optimizationLevel = -1
            val parent = scope ?: ctx.initStandardObjects()
            ctx.evaluateString(parent, source, "script", 1, null)
        } catch (t: Throwable) {
            null
        } finally {
            Context.exit()
        }
    }
}

object RhinoScriptEngine {

    fun compile(js: String): CompiledScript = CompiledScript(js)

    fun getRuntimeScope(bindings: Scriptable): Scriptable = bindings

    fun eval(js: String, scope: Scriptable?, context: CoroutineContext?): Any? =
        CompiledScript(js).eval(scope, context)
}
