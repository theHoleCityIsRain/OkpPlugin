# OkpPlugin

一个面向 Android TV / 播放器的 **插件工程**：用一套**开放的插件规则体系**（`api.json` + 规则引擎），
把网站的搜索、分类、详情、播放接入宿主 App，可独立编译成可热插拔的 `spider-final.jar` + `api.json`。

> 本项目以 **GPLv3** 发布。插件里的选择器求值层移植自开源阅读项目 Legado（GPLv3），
> 来源与移植范围见 [okp-plugin/README.md](okp-plugin/README.md)。

## 下载

- 官方下载页（APK）：https://okplayer.online
- 源码 / 历史版本：本仓库 Releases

## 特性

- **通用规则引擎** `JsonRuleSpider`
  - CSS / JSONPath / XPath / 正则 / JS（Rhino）规则求值
  - 兼容常见书源规则语法：`class.` `tag.` `id.` `text.`、`@` 链、`||`、`&&`、`##正则##替换`、
    `{{变量}}`、`@js:`、`<js>`、`$.` JSON 路径
  - 漫画：`commicChapterData` / `commicPagesData`；小说：`noveChpterData` / `novelPagesData`
- **站点专属解析器**（接口带签名 / AES / 私有播放协议的站点用专用类）
  - `TaomanhuaSpider`、`BaoziSpider`、`AiYouManSpider`、`MeituwangSpider`、`QuanMianSpider`
- **离线规则体检工具** `tools/RuleProbe.java`：不用上电视就能验证 CSS/JSON 规则
- **打包脚本**：aar → classes.jar → D8 → dex jar，自动生成可导入的 zip

## 目录结构

```
okp-plugin/                 Gradle 模块（library）
  src/main/java/...         Kotlin 源码
  src/main/assets/api.json  站点配置（插件运行时读取）
  README.md                 模块内部说明（架构、依赖、来源声明）
tools/
  RuleProbe.java            规则离线体检工具
  run_probe.sh              一键体检
plugin/
  run.sh                    打包：aar → dex jar → api.json → zip
  make_single.py            从 api.json 抽单站插件
  README.md                 打包说明
```

## 构建

要求：

- JDK 11+（推荐 17）
- Android SDK，build-tools 34.0.0（提供 `d8`）
- Gradle 7.5（仓库自带 wrapper）

```bash
# 1) 编 aar
./gradlew :okp-plugin:assembleDebug

# 2) 出插件包（plugin/OkpPlugin.zip）
bash plugin/run.sh
```

在电视/播放器上导入生成的 zip，解压出的目录名就是插件名。

`local.properties` 需要指向本机 SDK（不入库）：

```properties
sdk.dir=/Users/you/Library/Android/sdk
```

## api.json 格式

```jsonc
{
  "sites": [
    {
      "key": "xs_demo",           // 唯一 key；插件里 from 字段 = 这个 key
      "name": "示例站",
      "type": 3,
      "api": "csp_JsonRuleSpider", // 或 csp_自定义 Spider
      "ext": {
        "url": "https://example.com",
        "tag": "manga",           // manga / novel / webBook / video
        "search": "/search?q={{key}}&page={{page}}",
        "ruleSearch":  { "list": "...", "name": "...", "href": "...", "cover": "..." },
        "ruleDetail":  { "name": "...", "intro": "...", "cover": "..." },
        "ruleChapter": { "list": "...", "name": "...", "href": "..." },
        "ruleContent": { "type": "images", "src": "..." },
        "explore": [ { "title": "分类", "url": "/list/{{page}}" } ]
      }
    }
  ],
  "spider": "./spider-final.jar"
}
```

新增一个规则站通常只要在 `api.json` 加一条，不必改代码；接口需要签名/AES 时再写专用 Spider。

## 离线体检

```bash
bash tools/run_probe.sh          # 输出 /tmp/ruleprobe.tsv
```

会依次验证：搜索 → 列表 → 详情 → 章节，JS 规则会标记为 `unknown`（需上真机验证）。

## 开源版与上游的差异

- 去掉了抓包得到的站点凭据（`QuanMianSpider` 的 `access-token` 为占位符，需自行抓包填入）
- 去掉了打包产物、备份配置、与本项目无关的其它插件
- 去掉了内部包名 / 本地绝对路径

## 免责声明

本项目只提供将站点接入各类大屏播放器的**技术能力**，不附带、不托管、不分发任何内容；
实际使用中获取的内容与内容来源与本项目无关，由使用者自行负责。

本项目仅用于**学习插件规则体系、Android 插件化与网络协议**等技术目的。

- 仓库内的 `api.json` 只是"规则示例"，指向的第三方站点与本项目作者无关；
- 规则是否可用、内容是否合法，取决于第三方站点与使用者的实际行为；
- 请遵守你所在地区的法律法规，不要用它传播侵权内容或从事违法活动；
- 因使用本项目产生的任何后果由使用者自行承担。


## 在 DSH 里用（傻瓜化）

把仓库克隆下来，用 DeepSeek Harness 打开这个目录即可——它会自动读到：

- `AGENTS.md`：构建命令、api.json 约定、交付检查
- `.agents/skills/url-to-plugin/SKILL.md`：完整的「网址 → 插件 zip」流程

然后只要对 DSH 说一句：

```
把这个站做成插件：https://example.com
```

DSH 会自己执行：识别站点 → 验证搜索/分类 → 生成 zip → 报告路径与限制。
识别不了的站，它会按 skill 里的步骤加 `PROFILES` 模板，或者写专用 Spider。

也可以手动跑同一条链路：

```bash
bash tools/make-plugin.sh https://example.com 关键词
```

产物在 `plugin/<站点名>-<hash>.zip`。

> 只想生成插件、不想装 Android SDK：把 Release 里的 `spider-final.jar` 放到 `plugin/` 下，
> 然后直接 `python3 tools/vodgen.py <URL>`（browserPlay 插件不需要重新编译 jar）。

## 视频站生成器的能力边界

| 站点类型 | 结果 |
| --- | --- |
| 苹果CMS（`index.php/vod`） | 搜索 + 分类 + browserPlay 插件 |
| 已知指纹（如 `profile:xgcartoon`） | 同上，且可扩展专用 Spider 做原生播放 |
| Bunny Stream / BMHTV 播放器 | 可写专用 Spider：`chapter_id → vid → playlist.m3u8` |
| 需要登录 / 强加密 / 纯 JS 渲染 | 明确告知不支持，不硬交付 |

## 许可证

GPLv3。第三方组件与移植代码的来源声明见 [okp-plugin/README.md](okp-plugin/README.md)。

## 视频站点生成器（MVP）

`tools/vodgen.py`：输入一个视频站网址，自动识别站点类型、验证搜索/分类、生成
`browserPlay` 插件（只给列表，点条目用 App 内置浏览器打开详情页并捕获播放）。

```bash
python3 tools/vodgen.py https://example.com --kw 测试关键词
# 产物：plugin/<站点名>-<hash>.zip
```

目前内置两类识别：

| 类型 | 说明 |
| --- | --- |
| `maccms_v10`（苹果CMS） | 用 `/index.php/ajax/data` 搜索接口 + `/index.php/vod/type/id/N/page/M.html` 分类 |
| `profile:xgcartoon` | 西瓜卡通：`/search?q=` + `div.topic-list-box` + `/classify` 分类 |

新增站点：在 `PROFILES` 里加一条指纹规则即可（list/name/href/cover/remark + search + explore）。

> `browserPlay` 要求列表项的 `vod_id` 就是可直接打开的详情页 URL——插件侧已经对
> `tag=browserPlay/webBook` 输出裸 URL（不带 `key@@` 前缀）。

## 安装与验证

插件用 zip 分发，导入后即可使用，不需要重新编译 App。

### 1. 打开插件中心

![插件中心](docs/images/01-plugin-center.webp)

### 2. 从本地新增 zip 插件

支持 macOS / Windows：安装「应用宝 PC 引擎」后运行 OkPlayer，进入 **插件中心 → 插件**
→ 点 **从本地新增(Zip)**，选择下载好的单站 zip。

![从本地新增 Zip](docs/images/02-import-zip.webp)

### 3. 部署到手机 / 电视 / 平板（可选）

真机使用时可点 **上传**，把 zip 存到自己的云空间；
手机端打开同一账号的云空间，刷新后下载即可完成部署。

![上传云空间](docs/images/03-cloud-upload.webp)

### 4. 载入已安装插件

导入完成后，点 **已安装载入**，选择对应插件。

![已安装载入](docs/images/04-installed.webp)

### 5. 回到插件中心查看效果

返回插件中心即可看到插件提供的内容；如果更新了 zip，点 **刷新按钮** 重新加载插件。

![刷新后效果](docs/images/05-refresh-result.webp)

> 说明：插件只提供解析与播放能力，不内置任何内容源；所有内容均来自插件所指向的第三方站点。
