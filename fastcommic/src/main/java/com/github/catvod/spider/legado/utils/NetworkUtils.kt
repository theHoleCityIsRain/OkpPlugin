package io.legado.app.utils

import java.net.URI

/** 桩：阅读的网络工具函数 */
object NetworkUtils {

    fun getAbsoluteURL(baseUrl: String?, url: String?): String {
        if (url.isNullOrEmpty()) return ""
        if (url.startsWith("http", true) || url.startsWith("data:", true)) return url
        if (baseUrl.isNullOrEmpty()) return url
        return runCatching {
            URI(baseUrl).resolve(url).toString()
        }.getOrDefault(url)
    }

    fun getHost(url: String?): String = runCatching { URI(url).host.orEmpty() }.getOrDefault("")

    fun isUrl(url: String?): Boolean = !url.isNullOrEmpty() && url.startsWith("http", true)
}
