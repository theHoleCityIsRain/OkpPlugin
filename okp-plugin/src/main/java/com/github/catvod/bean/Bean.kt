package com.github.catvod.bean

import androidx.annotation.Keep



@Keep
data class Commic(
    var author: String,
    var comicId: String,
    var comicType: String,
    var cover: String,
    var descs: String,
    var title: String,
    var updateTime: String,
    var from: String ="CC"
)
@Keep
data class CommicChapter(
    val chapterId: String,
    val title: String,
    var from: String="CC",
    var needParseHtml:Boolean=false,
    var useAgent:String=""
)

@Keep
data class ParseCommicRequest(
    val chapterId: String,
    val html:String
)
@Keep
data class ChapterList(
    var author: String="",
    var chapterList: List<CommicChapter>,
    var comicId: String="",
    var comicType: String="",
    var cover: String="",
    var descs: String="",
    var title: String="",
    var updateTime: String="",
    var from: String ="CC",
)
@Keep
data class ChapterData(
    val code: Int,
    var count: Int,
    val `data`: List<String>,
    val msg: String,
    var chapterId:String=""
)