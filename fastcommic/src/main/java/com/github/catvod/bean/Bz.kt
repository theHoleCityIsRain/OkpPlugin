package com.github.catvod.bean

import androidx.annotation.Keep

data class Bz(
    val items: List<BzItem>,
    val next: String
)

data class BzItem(
    val author: String,
    val comic_id: String,
    val name: String,
    val region: String,
    val region_name: String,
    val topic_img: String,
    val type_names: List<String>
)

@Keep
data class BzChapter(
    var link:String="",
    var title:String="",
    var releaseTime:String="",
){
}



@Keep
data class Commic91List(
    var result: ArrayList<Commic91Item>?=null, //热门数据
)
@Keep
data class CommicZZList(
    var result: ArrayList<CommicZZItem>?=null, //热门数据
)
@Keep
data class CommicBzList(
    var result: ArrayList<CommicBzItem>?=null, //热门数据
)
@Keep
data class Commic91SearchList(
    var result: ArrayList<Commic91SearchItem>?=null, //热门数据
)
@Keep
data class CommicZZSearchList(
    var result: ArrayList<Commic91Item>?=null, //热门数据
)
@Keep
data class Commic91Chapter(
    var link:String="",
    var title:String="",
){
    fun toCommicChapter(): CommicChapter {
        return CommicChapter(chapterId = link, from = "XX", title = title)
    }
}
@Keep
data class CommicZZChapter(
    var link:String="",
    var title:String="",
){
    fun toCommicChapter(): CommicChapter {
        return CommicChapter(chapterId = link, from = "Hm", title = title)
    }
}
@Keep
data class CommicBZChapter(
    var link:String="",
    var title:String="",
){
    fun toCommicChapter(): CommicChapter {
        return CommicChapter(chapterId = link, from = "Bz", title = title)
    }
}
@Keep
data class Commic91Page(
    var link:String="",
    var chapterId:String="",
){
}
@Keep
data class CommicZZPage(
    var link:String="",
    var chapterId:String="",
){
}
@Keep
data class CommicBzPage(
    var link:String="",
    var chapterId:String="",
){
}
@Keep
data class Commic91Pages(
    var result: ArrayList<Commic91Page>?=null, //热门数据
    var chapterid: String="", //热门数据
)
@Keep
data class CommicBzPages(
    var result: ArrayList<CommicBzPage>?=null, //热门数据
    var chapterid: String="", //热门数据
)
@Keep
data class CommiczzPages(
    var result: ArrayList<CommicZZPage>?=null, //热门数据
    var chapterid: String="", //热门数据
)
@Keep
data class Commic91Item(
    var link:String="",
    var img:String="",
    var title:String="",
    var updateTime:String="",
    var descs:String="",
){
}
fun extractImageUrlFromCss(cssString: String): String? {
    // 正则表达式匹配 url('...') 或 url("...") 或 url(...) 格式
    val regex = Regex("""url\(\s*['"]?([^'")\s]+)['"]?\s*\)""")

    // 查找第一个匹配项
    val matchResult = regex.find(cssString)

    // 返回匹配到的 URL（分组1），无匹配则返回 null
    return matchResult?.groups?.get(1)?.value
}
@Keep
data class Commic91SearchItem(
    var link:String="",
    var img:String="",
    var title:String="",
    var updateTime:String="",
    var descs:String="",
){
}
@Keep
data class CommicZZItem(
    var link:String="",
    var img:String="",
    var title:String="",
//    @Select(select = "p>a" ,text=true)
    var updateTime:String="",
    var author:String="",
){
}
@Keep
data class CommicBzItem(
    var link:String="",
    var img:String="",
    var title:String="",
    var updateTime:String="",
    var author:String="",
){
}
@Keep
data class Commic91Detail(
    var list: ArrayList<Commic91Chapter>?=null,
    var desc:String=""
)

@Keep
data class CommicZzDetail(
    var list: ArrayList<CommicZZChapter>?=null,
    var desc:String=""
)
@Keep
data class CommicBzDetail(
    var uplist: ArrayList<CommicBZChapter>?=null,
    var topList: ArrayList<CommicBZChapter>?=null,
    var list: ArrayList<CommicBZChapter>?=null,
    var tag: String?=null,
    var desc:String=""
)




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