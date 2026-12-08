# OkpPlugin（插件模块）

面向 Android TV / 播放器的**插件模块**，提供一套开放的插件规则体系：
用 `api.json` + 一段 dex jar，就能把网站的搜索、分类、详情、播放接入宿主 App。
以 **GPLv3** 发布（见 [LICENSE](LICENSE)）。

## 规则体系

- 规则写在 `api.json` 的 `ext` 里，宿主运行时加载；
- 支持 HTML（CSS 选择器）、JSON（JSONPath）、JS（Rhino）三种求值方式；
- 站点接口需要签名 / AES / 私有播放协议时，用专用解析类实现；
- `tag` 决定行为：`manga` / `novel` / `video` / `browserPlay` / `webBook`。

## 第三方来源声明

本模块中的 `src/main/java/com/github/catvod/spider/legado/` 目录（`AnalyzeByJSoup.kt`、`RuleAnalyzer.kt`）
是从开源阅读项目 **Legado** 移植过来的选择器求值层，许可证为 **GPLv3**。

移植范围：只保留「选择器求值」相关代码，去掉了 `Book`、`App`、协程等运行时依赖，
并针对本项目使用的 jsoup 1.15.4 做了少量 API 适配。

移植代码的版权归原作者所有，使用时请遵守 GPLv3。

## 依赖说明

以下库**只在编译期引用**（`compileOnly`），运行期由宿主 App 提供，避免插件内重复打包：

| 库 | 用途 |
|---|---|
| `org.mozilla:rhino` | JS 规则求值 |
| `org.jsoup:jsoup` | HTML 解析（运行期与宿主同版本） |

## 目录结构

```
spider/
  JsonRuleSpider.kt   规则驱动的通用解析器（HTML / JSON / JS 三态分派，ext 分站）
  XgcartoonSpider.kt  示例：专用解析器（接口取播放标识 -> HLS 地址）
  ...                 其它站点专用类
  legado/             移植的选择器求值层
assets/api.json       站点配置
```
