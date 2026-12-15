---
name: url-to-plugin
description: Turn a video (or manga/novel) website into an installable OpenPlayer-style plugin zip for this repository. Use when the user pastes a site URL and wants a plugin, asks "能不能把这个站做成插件", or wants an existing plugin fixed/extended. Covers running tools/vodgen.py, adding a site PROFILE, writing a dedicated Spider for encrypted/API playback, validating with curl, and packaging the zip.
---

# URL → 插件 zip（本仓库的傻瓜化流程）

目标：用户只贴一个网址，产出 `plugin/<站点名>-<hash>.zip`，电视/播放器导入即用。

**先读**：`AGENTS.md`（构建命令、目录约定、api.json 规则字段）。不要修改 `okp-plugin/src/main/java/com/github/catvod/spider/legado/` 下的第三方移植代码。

## 0. 环境自检（一次）

```bash
python3 --version            # >= 3.8
java -version                # 11+
ls "$HOME/Library/Android/sdk/build-tools"   # 需要提供 d8 的 build-tools（默认 34.0.0）
```

没有 `local.properties` 时先写 `sdk.dir=...`（不要提交）。

### Windows

脚本本身是跨平台的，优先用 Python 入口（不需要 bash / Git Bash）：

```powershell
python tools\make_plugin.py https://example.com 关键词
```

它会自动切换 `gradlew.bat`、从 `%LOCALAPPDATA%\Android\Sdk` 找 SDK、调用 `d8.jar` 打包。
只有在需要手动拆步骤时才用 `bash plugin/run.sh`（需 Git Bash / WSL）。

## 1. 一键尝试（80% 情况够用）

```bash
python3 tools/vodgen.py <URL> --kw <一个站内确实存在的关键词>
```

- 识别成功（`maccms_v10` 或 `profile:xxx`）→ 校验搜索/分类 → 生成 **browserPlay** 插件（列表可用、点条目用 App 内置浏览器打开）。
- 输出里关注三行：`类型:`、`搜索可用: N 条`、`分类入口: N 个`。
- 产物：`plugin/<站点名>-<hash>.zip`，目录名（=插件名）唯一。

**browserPlay 的硬约束**：列表项的 `vod_id` 必须是可直接打开的详情页 URL。插件侧已对
`tag=browserPlay/webBook` 输出裸 URL（不带 `key@@`），不要改回打包形式。

## 2. 未识别（unknown）→ 加 PROFILE

在 `tools/vodgen.py` 的 `PROFILES` 里加一条指纹模板，字段：

```python
"站点指纹": dict(
    search="/search?q={{key}}",      # 搜索 URL 模板
    list="class.xxx",                # 列表项选择器（书源语法：class./tag./id.）
    name="class.title@text",         # 名称
    href="a@href",                   # 详情链接（相对/绝对都行）
    cover="amp-img@src",             # 封面
    remark="class.author@text",      # 备注
    explore=[("全部", "/list"), ...] # 分类入口
),
```

并在 `detect()` 里加指纹判断（例如 `"topic-list-box" in html`）。改完重跑第 1 步。

判定依据优先顺序：页面里出现 `topic-list-box` / `index.php/vod` / `vod_play_url` / `m3u8` / `amp-list`。

## 3. 要"原生播放"（browserPlay 不够时）

先找播放链路，再决定规则还是专用 Spider：

1. 详情页是否直接有 `m3u8` / `mp4` / `vod_play_url`？有 → 直接写 `ruleChapter` + `ruleContent`。
2. 没有 → 在页面 JS（`<script src>`）里搜 `player`、`pframe`、`api`、`vid`、`m3u8`；
   常见模式：`/user/amp/content_pframe_url?chapter_id=...` 之类返回 `{"data":"...vid=<GUID>..."}`。
3. 判断播放器类型：
   - `*.bzcdn.net` + `video_info.json` / `videoLibraryId` → **Bunny Stream**：
     `https://<pullzone>/<GUID>/playlist.m3u8`（HLS master，直接可播）
   - 返回 AES 串 → 在 `QuanMianSpider.kt` 里找现成的 `AES/CBC` 用法
   - 需要签名 → 参考 `AiYouManSpider.kt` 的 md5 签名写法
4. 写专用 Spider（继承 `JsonRuleSpider`，只覆盖 `detailContent` / `playerContent`）：
   - 文件：`okp-plugin/src/main/java/com/github/catvod/spider/XxxSpider.kt`
   - 详情返回 vod JSON：`vod_play_from` + `vod_play_url = "集名$chapterId#..."`
   - 播放返回 `Result.get().url(m3u8).parse(0).header(...)`
5. api.json 里该站点改成：`"api": "csp_XxxSpider"`，`ext.key` 必须等于站点 `key`（否则 vod_id 会变成 `@@url`）。
6. 重新打包：`./gradlew :okp-plugin:assembleDebug` → `bash plugin/run.sh`。

### 播放地址在 JS 里解不出来？

如果播放页只有混淆/加密 JS（如 `player_aaaa` + 外部播放器 + CryptoJS），不要在插件里逆向：

1. 写专用 Spider，`detailContent` 正常解析剧集；
2. `playerContent` 调 `WebSniffer.sniff(context, 播放页, referer)`，
   用真实 WebView 截获 `.m3u8`（通用能力，见 `AGENTS.md`）；
3. 剧集列表有多线路时按集名去重，避免重复条目。

## 4. 验证（必须做，别只编译）

```bash
# 列表
curl -s "<搜索URL>" | grep -c "<列表项 class>"

# 播放：拿一集算出 m3u8，必须是 200 且 #EXTM3U
curl -s -o /dev/null -w "%{http_code}\n" "<m3u8>"
curl -s "<m3u8>" | head -3
```

要求：详情能解析出集数、至少一集 m3u8 返回 200。做不到就明确告诉用户"这个站需要登录/加密，暂不支持"，不要硬交付。

## 5. 交付

```bash
ls -lh plugin/<站点名>-<hash>.zip
```

告诉用户：
- zip 路径 + 插件名（= 解压目录名，同名会覆盖）
- 行为：搜索/分类是否可用、是否原生播放
- 已知限制（VIP 集、地区限制等）

## 输出格式（最容易错的地方）

漫画 / 小说 / 视频的 `detailContent` 返回结构**完全不同**，写专用 Spider 时尤其容易抄错：

- `tag=manga` → `CommicChapter` + `ChapterList`（`commicChapterData`），章节 id 用 `key@@地址` 打包；
- `tag=novel` → `NovelChapter` + `NovelChpterList`（`setNoveChpterData`）；
- `tag=video` / `browserPlay` / `webBook` → vod JSON（`vod_play_url`）。

把漫画写成 vod 格式，App 会一直提示"加载失败/没有章节"。打完包至少确认一次
`SpiderDebug` 里 `detailContent` 的输出是 `commicChapterData` 而不是 `{"list":[{"vod_..."}]}`。

## 配置类条目

配置/登录/画质/免责声明这类条目，`vod_id` 必须是 `config_<action>`：

```
config_login   扫码登录
config_logout  退出登录
config_quality 画质选择
config_adult   18+ 确认
```

- 只要 id 包含 `config`，引擎就走配置流程：打开独立 Activity，不会进播放器；
- `<action>` 由插件自己解释；判断用 `id.contains("config")` 再按 action 分流，不要写 `== "config"`；
- 未登录时登录项放第一位，已登录时放最后。

## 检查清单

- [ ] `ext.key` 与站点 `key` 一致
- [ ] 列表里没有 `{{ ... }}` 模板占位行
- [ ] browserPlay 站点输出裸 URL
- [ ] m3u8 实测 200 + `#EXTM3U`
- [ ] `tag=manga/novel` 的详情输出是 ChapterList / NovelChpterList，不是 vod
- [ ] 没有把抓包令牌/账号写进代码或 api.json
- [ ] 配置类条目的 `vod_id` 使用 `config_<action>`，没有进播放器
- [ ] 构建命令只改本仓库文件，不动 `legado/` 移植层
