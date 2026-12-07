package io.legado.app.help.http

/** 桩：Cookie 存储 */
object CookieStore {
    private val map = HashMap<String, String>()

    fun getCookie(url: String?): String = map[url ?: ""].orEmpty()

    fun putCookie(url: String?, cookie: String?) {
        if (!url.isNullOrEmpty() && !cookie.isNullOrEmpty()) map[url] = cookie
    }

    fun removeCookie(url: String?) { map.remove(url) }

    fun clear() = map.clear()

    override fun toString(): String = map.entries.joinToString("; ") { "${it.key}=${it.value}" }
}
