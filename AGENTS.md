# FastCommic 项目说明（给 AI Agent）

这是一个 Android 插件工程：把网站规则编译成可热插拔的 `spider-final.jar` + `api.json`。
给人看的说明在 `README.md`，这里是 **Agent 工作时必须遵守的约定**。

## 构建

```bash
./gradlew :fastcommic:assembleDebug     # 需要 JDK 11+ / Android SDK（build-tools 提供 d8）
bash plugin/run.sh                      # aar -> dex jar -> api.json -> <PLUGIN_NAME>.zip
PLUGIN_NAME=我的插件 bash plugin/run.sh   # 自定义插件名（= 解压目录名，同名覆盖）
```

环境变量：`ANDROID_SDK`（默认 `$HOME/Library/Android/sdk`）、`BUILD_TOOLS`（默认 `34.0.0`）。

## 目录

```
fastcommic/src/main/java/com/github/catvod/spider/
  JsonRuleSpider.kt     通用规则引擎（CSS/JSONPath/XPath/JS）
  XgcartoonSpider.kt    示例：专用爬虫（接口拿 vid -> Bunny playlist.m3u8）
  ...                   其它站点专用类
  legado/               从 Legado 移植的选择器求值层 —— **不要改**
fastcommic/src/main/assets/api.json   站点配置（运行时读取）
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

## 规则语法（Legado 兼容）

`class.` `tag.` `id.` `text.` 前缀、`@` 链、`||` / `&&`、`##正则##替换`、`{{变量}}`、
`@js:` / `<js>`、`$.` JSON 路径、`$..key` 递归取。

## 交付前

1. `python3 tools/vodgen.py <url>` 或 `RuleProbe` 自检；
2. 至少验证：搜索有数据、详情有章节/剧集、播放地址 `curl` 返回 200（m3u8 要 `#EXTM3U`）；
3. 不提交 `local.properties`、构建产物、抓包令牌、账号信息；
4. 明确告知用户插件行为与限制。
