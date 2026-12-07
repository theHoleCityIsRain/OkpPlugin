#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
从 fastcommic/src/main/assets/api.json 抽出单个站点，生成"单站插件"。

每个插件目录 = 插件名：
    插件名/
      api.json            # 只含 1 个 site
      spider-final.jar    # 与 funCommic 共用同一个 jar
插件名.zip 里就是 插件名/ 这一层（解压出来文件夹名 = 插件名）。

用法： python3 make_single.py
"""
import json, os, shutil, sys, zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
# 兼容两种布局：<repo>/fastcommic/plugin 与 <repo>/plugin + <repo>/fastcommic
MODULE = os.path.join(ROOT, 'fastcommic') if os.path.isdir(os.path.join(ROOT, 'fastcommic', 'src')) else ROOT
SRC = os.path.join(MODULE, 'src/main/assets/api.json')
JAR = os.path.join(HERE, 'spider-final.jar')

# 插件名 -> api.json 里的 site key
PLUGINS = [
    ('神漫漫画', 'xs_r119'),   # csp_TaomanhuaSpider / m.kanman.com
    ('包满漫画', 'xs_r120'),   # csp_BaoziSpider   / manhuafree.com
]

def main():
    if not os.path.exists(SRC):
        sys.exit('找不到 %s' % SRC)
    if not os.path.exists(JAR):
        sys.exit('找不到 %s（先跑 bash fastcommic/plugin/run.sh）' % JAR)

    src = json.load(open(SRC, encoding='utf-8'))
    by_key = {s.get('key'): s for s in src.get('sites', [])}

    for name, key in PLUGINS:
        site = by_key.get(key)
        if site is None:
            sys.exit('api.json 里没有 key=%s' % key)
        site = json.loads(json.dumps(site))     # deep copy
        site['name'] = name                      # 单站插件：站名 = 插件名

        out = {
            'sites': [site],
            'parses': [],
            'lives': [],
            'flags': [],
            'wallpaper': src.get('wallpaper', ''),
            'spider': './spider-final.jar',
        }

        d = os.path.join(HERE, name)
        os.makedirs(d, exist_ok=True)
        with open(os.path.join(d, 'api.json'), 'w', encoding='utf-8') as f:
            json.dump(out, f, ensure_ascii=False, indent=1)
        shutil.copy2(JAR, os.path.join(d, 'spider-final.jar'))

        # 用 zipfile 打包：文件名会写成 UTF-8 并置 UTF-8 标志位，
        # 否则 macOS 的 zip 命令打中文名，Windows/Android 解压容易变乱码
        zp = os.path.join(HERE, name + '.zip')
        if os.path.exists(zp):
            os.remove(zp)
        # 标准写法：中文名用 UTF-8 字节 + 置 0x800 标志位。
        # 安卓的 java.util.zip.ZipFile 会认这个标志位（android-34 源码
        #   onZipEntryAccess(): if (!zc.isUTF8() && (flag & USE_UTF8) != 0) -> 按 UTF-8 解）
        # 所以壳子的「GBK 优先」不会把名字解坏；GBK 无标志位反而会让别的工具报错。
        with zipfile.ZipFile(zp, 'w', zipfile.ZIP_DEFLATED) as z:
            z.write(d, name + '/')
            z.write(os.path.join(d, 'api.json'), name + '/api.json')
            z.write(os.path.join(d, 'spider-final.jar'), name + '/spider-final.jar')

        print('✅ %s  (key=%s, api=%s)' % (name, key, site.get('api')))
        print('   %s/api.json  %s/spider-final.jar  %s.zip'
              % (name, name, name))

if __name__ == '__main__':
    main()
