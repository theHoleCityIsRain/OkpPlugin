package com.github.catvod.bean.novel.common

data class BqListParseBean(
    val `data`: List<BqNovel>,
    val title: String
)
data class BqNovel(
    val author: String,
    val id: String,
    val intro: String,
    val title: String
)
data class BqParseDetail(
    val author: String,
    val dirid: String,
    val full: String,
    val id: String,
    val intro: String,
    val lastchapter: String,
    val lastchapterid: String,
    val lastupdate: String,
    val sortname: String,
    val title: String
)
data class BqParseChpterList(
    val list: List<String>
)
data class BqNovelContent(
    val author: String,
    val chapterid: String,
    val chaptername: String,
    val cs: Int,
    val dirid: String,
    val id: String,
    val md5: String,
    val time: Int,
    val title: String,
    val txt: String
)
data class BqParseSearch(
    val `data`: List<BqNovel>,
    val title: String
)