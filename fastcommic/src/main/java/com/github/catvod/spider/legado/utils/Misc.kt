package io.legado.app.utils

/** 桩：阅读里散落在其它文件的少量工具函数 */
fun isMainThread(): Boolean =
    android.os.Looper.myLooper() == android.os.Looper.getMainLooper()

fun Throwable.stackTraceStr(): String = stackTraceToString()

fun String.printOnDebug() { /* 调试输出，忽略 */ }

fun <K, V> MutableMap<K, V>.getOrPutLimit(key: K, limit: Int, defaultValue: () -> V): V {
    this[key]?.let { return it }
    if (this.size >= limit) this.remove(this.keys.first())
    return defaultValue().also { this[key] = it }
}
