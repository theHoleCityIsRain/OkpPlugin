package io.legado.app.help

import io.legado.app.data.entities.BaseSource

/**
 * 桩：阅读给 JS 脚本暴露的宿主方法。
 * 只声明 AnalyzeRule / AnalyzeUrl 实际会 override 的部分，其余给默认实现。
 */
interface JsExtensions {

    fun ajax(url: Any): String?

    fun ajax(url: Any, callTimeout: Long?): String?

    fun getSource(): BaseSource?

    fun getTag(): String?

    // 以下给默认实现，子类可覆盖
    fun base64Encode(str: String): String = android.util.Base64.encodeToString(str.toByteArray(), android.util.Base64.NO_WRAP)

    fun base64Decode(str: String): String = runCatching {
        String(android.util.Base64.decode(str, android.util.Base64.NO_WRAP))
    }.getOrDefault("")

    fun md5Encode(str: String): String = md5(str)
    fun md5Encode16(str: String): String = md5(str).substring(8, 24)

    fun log(msg: Any?) { android.util.Log.i("JsExtensions", msg.toString()) }

    fun get(key: String): String = ""
    fun put(key: String, value: String): String = value

    companion object {
        fun md5(s: String): String {
            val d = java.security.MessageDigest.getInstance("MD5").digest(s.toByteArray())
            return d.joinToString("") { "%02x".format(it) }
        }
    }
}
