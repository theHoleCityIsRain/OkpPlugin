# 打包产物目录

`run.sh` 会在这里生成：

```
spider-final.jar      插件 dex（Android 可加载）
api.json              站点配置（从 fastcommic/src/main/assets/api.json 同步）
<PLUGIN_NAME>/        部署目录（jar + api.json）
<PLUGIN_NAME>.zip     可直接导入的插件包（解压后目录名 = 插件名）
```

这些是**构建产物**，已在 `.gitignore` 里，不入库。

## 用法

```bash
# 1) 先编 aar
./gradlew :fastcommic:assembleDebug

# 2) 出插件包（默认插件名 FastCommic，可覆盖）
bash plugin/run.sh
PLUGIN_NAME=我的插件 bash plugin/run.sh
```

环境变量：

| 变量 | 默认值 | 说明 |
| --- | --- | --- |
| `PLUGIN_NAME` | `FastCommic` | 插件名 = 解压后的文件夹名 |
| `ANDROID_SDK` | `$HOME/Library/Android/sdk` | Android SDK 路径 |
| `BUILD_TOOLS` | `34.0.0` | 提供 d8 的 build-tools 版本 |

## 单站插件

`make_single.py` 演示"从 api.json 里抽一个站点，生成独立插件"：

```bash
python3 plugin/make_single.py
```

编辑脚本里的 `PLUGINS = [('插件名', '站点key'), ...]` 即可。
