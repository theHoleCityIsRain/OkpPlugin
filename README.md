# FastCommic

一个面向 Android TV / 手机播放器的 **漫画 / 图文 / 小说插件**，可独立编译成可热插拔的
`spider-final.jar` + `api.json` 插件包。

> 本项目以 **GPLv3** 发布。插件里的规则引擎部分移植自
> [Legado（开源阅读）](https://github.com/gedoor/legado)（GPLv3），详见
> [fastcommic/LICENSE](LICENSE) 与 [fastcommic/README.md](fastcommic/README.md)。

## 特性

- **通用规则引擎** `JsonRuleSpider`
  - CSS / JSONPath / XPath / 正则 / JS（Rhino）规则求值
  - Legado 兼容语法：`class.` `tag.` `id.` `text.`、`@` 链、`||`、`&&`、`##正则##替换`、
    `{{变量}}`、`@js:`、`<js>`、`$.` JSON 路径
  - 漫画：`commicChapterData` / `commicPagesData`；小说：`noveChpterData` / `novelPagesData`
- **站点专属爬虫**（接口带签名 / AES / 特殊解码的站点用专用类）
  - `TaomanhuaSpider`、`BaoziSpider`、`AiYouManSpider`、`MeituwangSpider`、`QuanMianSpider`
- **离线规则体检工具** `tools/RuleProbe.java`：不用上电视就能验证 CSS/JSON 规则
- **打包脚本**：aar → classes.jar → D8 → dex jar，自动生成可导入的 zip

## 目录结构

```
fastcommic/                 Gradle 模块（library）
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
./gradlew :fastcommic:assembleDebug

# 2) 出插件包（plugin/FastCommic.zip）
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

本项目仅用于**学习爬虫规则引擎、Android 插件化与网络协议**等技术目的。

- 仓库内的 `api.json` 只是"规则示例"，指向的第三方站点与本项目作者无关；
- 规则是否可用、内容是否合法，取决于第三方站点与使用者的实际行为；
- 请遵守你所在地区的法律法规，不要用它传播侵权内容或从事违法活动；
- 因使用本项目产生的任何后果由使用者自行承担。

## 许可证

GPLv3。第三方组件与移植代码的来源声明见 [fastcommic/README.md](fastcommic/README.md)。
