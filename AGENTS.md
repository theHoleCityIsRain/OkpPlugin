# OkpPlugin 项目说明（给 AI Agent）

这是一个 Android 插件工程：把网站规则编译成可热插拔的 `spider-final.jar` + `api.json`。
给人看的说明在 `README.md`，这里是 **Agent 工作时必须遵守的约定**。

## 构建

```bash
./gradlew :okp-plugin:assembleDebug     # 需要 JDK 11+ / Android SDK（build-tools 提供 d8）
bash plugin/run.sh                      # aar -> dex jar -> api.json -> <PLUGIN_NAME>.zip
PLUGIN_NAME=我的插件 bash plugin/run.sh   # 自定义插件名（= 解压目录名，同名覆盖）
```

跨平台（macOS / Linux / Windows，只依赖 Python + JDK + Android SDK）：

```bash
python tools/make_plugin.py <站点URL> [关键词]   # 自动编译（需要时）+ 生成插件 zip
python tools/make_plugin.py <站点URL> --rebuild  # 强制重编 jar
```

环境变量：`ANDROID_SDK`（默认 `$HOME/Library/Android/sdk`）、`BUILD_TOOLS`（默认 `34.0.0`）。

## 目录

```
okp-plugin/src/main/java/com/github/catvod/spider/
  JsonRuleSpider.kt     通用规则引擎（CSS/JSONPath/XPath/JS）
  XgcartoonSpider.kt    示例：专用解析器（接口取播放标识 -> HLS 地址）
  ...                   其它站点专用类
  legado/               移植的选择器求值层 —— **不要改**
okp-plugin/src/main/assets/api.json   站点配置（运行时读取）
tools/vodgen.py         网址 -> 插件 zip 生成器（MVP，browserPlay）
tools/RuleProbe.java    规则离线体检
.agents/skills/url-to-plugin/SKILL.md 给 DSH/Agent 的完整流程
```

## api.json 约定

- 顶层 `key` 必须与 `ext.key` 一致（引擎靠它生成 `vod_id` 前缀；缺了会变成 `@@url`）。
- `ext.tag`：`manga` / `novel` / `video` / `browserPlay` / `webBook`。
- `browserPlay` / `webBook`：列表项的 `vod_id` 必须输出**裸 URL**（引擎已特殊处理）。
- 列表规则要能过滤掉 AMP/Nuxt 的模板占位行（name/href 含 `{{` 的跳过）。
- 新增站点优先只改 `api.json`；接口有签名/AES/私有播放器时才写专用 Spider。

## 封面方向（强约束）

**默认竖版**。站点没有明确要求横版时，不要给 `land`，也不要在 explore 的 `id` 上加 `_L`。

只有用户**明确说**"这个站要横版/封面是横向的"（例如 YouTube 这类 16:9 视频站）时，才：

- explore 里写 `"id": "c0_L"`（引擎会输出 `land: 1`，列表网格变横版）；
- 或在列表项里 `put("land", 1)`。

规则一句话：**竖版是默认，横版必须有人明确要求**。拿不准就竖版。

## 输出格式（强约束，别写错）

`detailContent` 的返回**必须按 `tag` 区分**，三种类型互不通用：

| tag | 必须返回 | 禁止 |
| --- | --- | --- |
| `manga` | `CommicChapter` 列表：`Result.get().commicChapterData(ChapterList(chapterList=..., from=key, descs=intro))` | vod JSON、`vod_play_url` |
| `novel` | `NovelChapter` 列表：`Result.get().setNoveChpterData(NovelChpterList(...))` | vod JSON、`vod_play_url` |
| `video` / `browserPlay` / `webBook` | vod JSON（`vod_play_url = 名称$地址#...`） | ChapterList / NovelChpterList |

专用 Spider 覆写 `detailContent` 时同样遵守；`chapterId` 用 `key@@章节地址` 打包，
`playerContent` 收到后按 `substringAfter("@@")` 解析。

## WebView 嗅探（WebSniffer）

播放地址由页面 JS 在浏览器端解出（混淆 / AES / 动态签名）时，不要硬逆向，
用 `WebSniffer.sniff(context, pageUrl, referer)`：

- 内部起一个真实 WebView 加载播放页，`shouldInterceptRequest` 截获 `.m3u8`；
- 命中或超时（默认 25s）后自动 `destroy`；
- 返回 `Hit(url, referer)`，`playerContent` 直接返回该地址即可。

```kotlin
override fun playerContent(flag: String, id: String, vipFlags: List<String>): String {
    val hit = WebSniffer.sniff(context!!, id.substringAfter("@@"), referer = "$SITE/")
        ?: return Result.error("未捕获到播放地址")
    return Result.get().url(hit.url).parse(0)
        .header(mapOf("User-Agent" to UA, "Referer" to (hit.referer ?: pageUrl)))
        .string()
}
```

注意：WebView 只能主线程创建/销毁（WebSniffer 已处理），调用方必须在子线程
（spider 的 `playerContent` 就是）；站点有多条线路时，剧集列表按集名去重。

## 规则语法（书源风格）

`class.` `tag.` `id.` `text.` 前缀、`@` 链、`||` / `&&`、`##正则##替换`、`{{变量}}`、
`@js:` / `<js>`、`$.` JSON 路径、`$..key` 递归取。

## 交付前

1. `python3 tools/vodgen.py <url>` 或 `RuleProbe` 自检；
2. 至少验证：搜索有数据、详情有章节/剧集、播放地址 `curl` 返回 200（m3u8 要 `#EXTM3U`）；
3. 不提交 `local.properties`、构建产物、抓包令牌、账号信息；
4. 明确告知用户插件行为与限制。

## 配置类 item 的 id 约束（强约束）

配置/登录/画质/免责声明这类条目的 `vod_id` 必须是 **`config_<action>`** 形式：

```
config_login   扫码登录
config_logout  退出登录
config_quality 画质选择
config_adult   18+ 确认
```

- **只要 id 包含 `config`**，引擎就走配置流程：打开独立 Activity，**不进播放器页面**；
- `<action>` 由插件自己解释，引擎不关心；
- 判断用 `id.contains("config")` 再按 action 分流，不要写 `== "config"`；
- 未登录时登录项放第一位，已登录时放最后。
