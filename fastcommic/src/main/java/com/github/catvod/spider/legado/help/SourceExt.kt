package io.legado.app.help

import io.legado.app.data.entities.BaseSource

/** 桩：阅读给书源加的便捷扩展 */
fun BaseSource.getKey(): String = bookSourceUrl

fun BaseSource.getTag(): String = bookSourceName

fun BaseSource.getHeaderMap(userAgent: String = ""): Map<String, String> {
    val map = HashMap<String, String>()
    if (userAgent.isNotEmpty()) map["User-Agent"] = userAgent
    return map
}
