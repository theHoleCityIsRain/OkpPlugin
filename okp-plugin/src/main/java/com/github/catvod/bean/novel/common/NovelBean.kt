package com.github.catvod.bean.novel.common

data class Novel(
    var author: String="",
    var cover: String="",
    var descs: String="",
    var fictionId: String="",
    var fictionType: String="",
    var title: String="",
    var updateTime: String="",
    var nowReadChpter:String="",
    var isFaver:Boolean=false,
    var recentReadTim:Long=0L,
    var recentReadTitle:String="",
    var from:String="CC"
)
data class ResponseNovelChpter(
    val code: Int,
    val count: Int,
    val `data`: NovelChpterList,
    val msg: String
)
data class NovelChpterList(
    val author: String,
    val chapterList: List<NovelChapter>,
    val cover: String,
    val descs: String,
    val fictionId: String,
    val fictionType: String,
    val title: String,
    val updateTime: String,
    var from:String="CC"
)
data class NovelChapter(
    val chapterId: String,
    val title: String,
    var from:String="CC"
)
data class NovelContent(
    val code: Int,
    val count: Int,
    val `data`: List<String>,
    val msg: String
)