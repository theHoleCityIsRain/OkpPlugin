# OkpPlugin（插件模块）

本模块是 CatVod / TVBox 风格的爬虫插件，**以 GPLv3 发布**（见 [LICENSE](LICENSE)）。

## 第三方来源声明

本模块中的 `src/main/java/com/github/catvod/spider/legado/` 目录（`AnalyzeByJSoup.kt`、`RuleAnalyzer.kt`）
**移植自开源项目「开源阅读 / Legado」**：

- 项目地址：https://github.com/gedoor/legado
- 许可证：**GPLv3**
- 移植范围：只保留「选择器求值」相关的代码，去掉了 `Book`、`App`、协程等运行时依赖；
  并针对本项目使用的 jsoup 1.15.4 做了少量 API 适配（`Jsoup.parse(html, baseUri, parser)`、
  `org.jsoup.internal.StringUtil`）。

移植代码的版权归原作者所有，使用时请遵守 GPLv3。

## 依赖说明

以下库**只在编译期引用**（`compileOnly`），运行期由宿主 App 提供，避免插件内重复打包：

| 库 | 用途 |
|---|---|
| `org.mozilla:rhino` | 书源里的 `${}` / `@js:` 规则求值 |
| `org.jsoup:jsoup` | HTML 解析（运行期与宿主同版本） |

## 目录结构

```
spider/
  JsonRuleSpider.kt   规则驱动的通用爬虫（HTML / JSON / JS 三态分派，ext 分站）
  RuleEval.kt         自研选择器引擎（legado 引擎的兜底）
  JsonEval.kt         JSON 路径求值（$.data.list[*] 之类）
  JsEval.kt           Rhino 求值 + 最小 java.* 桥
  RulesData.kt        内置规则（gzip + base64，分块拼接）
  legado/             移植自开源阅读的选择器引擎
```

## 规则文件

内置规则由 `assets/rules.json` 生成到 `RulesData.kt`，生成脚本见工程外部的
`gen_rules_kt.py`；书源转换脚本为 `legado2rules.py`。

运行时加载优先级：`RulesData`（内置）→ `/sdcard/Download/catvod-rules.json`（调试）→ assets → 内置示例。
