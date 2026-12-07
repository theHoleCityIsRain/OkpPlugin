package io.legado.app.data.entities

import com.github.catvod.spider.legado.RuleDataInterface

/** 桩：阅读 Book 实体，只保留规则求值会用到的字段 */
open class BaseBook : RuleDataInterface {

    override val variableMap: HashMap<String, String> = hashMapOf()

    override fun putBigVariable(key: String, value: String?) {
        if (value == null) variableMap.remove(key) else variableMap[key] = value
    }

    override fun getBigVariable(key: String): String? = variableMap[key]

    var name: String = ""
    var author: String = ""
    var bookUrl: String = ""
    var tocUrl: String = ""
    var origin: String = ""
    var coverUrl: String = ""
    var intro: String = ""
    var kind: String? = null
    var latestChapterTitle: String? = null
    var variable: String? = null
}

open class Book : BaseBook() {
    var originName: String = ""
    var chapterIndex: Int = 0
    var durChapterTitle: String? = null
}

open class BaseSource {

    private val vars = hashMapOf<String, String>()

    fun put(key: String, value: String): String {
        vars[key] = value
        return value
    }

    fun get(key: String): String = vars[key].orEmpty()

    var bookSourceUrl: String = ""
    var bookSourceName: String = ""
    var bookSourceGroup: String? = null
    var enabled: Boolean = true
}

open class BookSource : BaseSource() {
    var bookSourceType: Int = 0
    var header: String? = null
    var loginUrl: String? = null
    var variable: String? = null
    var concurrentRate: String? = null
    var enabledExplore: Boolean = true
    var ruleExplore: String? = null
}

class BookChapter : RuleDataInterface {

    override val variableMap: HashMap<String, String> = hashMapOf()

    override fun putBigVariable(key: String, value: String?) {
        if (value == null) variableMap.remove(key) else variableMap[key] = value
    }

    override fun getBigVariable(key: String): String? = variableMap[key]

    var title: String = ""
    var url: String = ""
    var index: Int = 0
    var bookUrl: String = ""
}

class RssArticle {
    var title: String = ""
    var link: String = ""
}
