package io.legado.app.help

/** 桩：阅读的缓存管理器（内存版） */
object CacheManager {
    private val map = HashMap<String, Any?>()
    fun get(key: String): Any? = map[key]
    fun put(key: String, value: Any?) { map[key] = value }
    fun remove(key: String) { map.remove(key) }
    fun clear() = map.clear()
}
