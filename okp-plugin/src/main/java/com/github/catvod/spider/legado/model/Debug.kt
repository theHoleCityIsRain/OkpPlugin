package io.legado.app.model

/** 桩：阅读的调试日志器（空实现，只保留可调用的形态） */
object Debug {
    var isDebug: Boolean = false
    fun log(tag: String? = null, msg: Any? = null) {}
    fun log(msg: Any?) {}
    fun logType(tag: String?, type: String?, msg: Any?) {}
    fun error(tag: String? = null, msg: Any? = null) {}
}
