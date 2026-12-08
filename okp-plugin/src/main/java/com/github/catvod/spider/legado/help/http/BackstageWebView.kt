package io.legado.app.help.http

/** 桩：阅读用来跑 JS 渲染页面的 WebView（这里不实现） */
class BackstageWebView {
    var html: String = ""
    fun load(url: String?, html: String?) {}
    fun destroy() {}
}
