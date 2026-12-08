#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
make_plugin.py —— 跨平台（macOS / Linux / Windows）一条命令出插件 zip。

用法:
    python tools/make_plugin.py <站点URL> [关键词]
    python tools/make_plugin.py <站点URL> --name 我的插件 --kw 火影 --out plugin
    python tools/make_plugin.py <站点URL> --rebuild     # 强制重编 jar

它做的事:
  1. 需要时编译模块（gradlew / gradlew.bat）并打 dex jar（D8）
  2. 调 tools/vodgen.py 识别站点、验证搜索、生成插件 zip
  3. 打印产物路径

这样 Windows 用户不需要 bash / Git Bash，只要 Python + JDK + Android SDK。
"""
import argparse
import glob
import hashlib
import json
import os
import platform
import shutil
import subprocess
import sys
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MODULE = os.path.join(ROOT, "okp-plugin")
PLUGIN_DIR = os.path.join(ROOT, "plugin")
JAR = os.path.join(PLUGIN_DIR, "spider-final.jar")
IS_WIN = platform.system() == "Windows"


def log(msg):
    print(msg, flush=True)


def gradlew():
    name = "gradlew.bat" if IS_WIN else "gradlew"
    p = os.path.join(ROOT, name)
    if not os.path.exists(p):
        sys.exit(f"❌ 找不到 {p}")
    return p


def android_sdk():
    for key in ("ANDROID_SDK", "ANDROID_HOME"):
        if os.environ.get(key) and os.path.isdir(os.environ[key]):
            return os.environ[key]
    # local.properties
    lp = os.path.join(ROOT, "local.properties")
    if os.path.exists(lp):
        for line in open(lp, encoding="utf-8"):
            if line.startswith("sdk.dir="):
                return line.split("=", 1)[1].strip()
    home = os.path.expanduser("~")
    cands = [
        os.path.join(home, "Library", "Android", "sdk"),                  # macOS
        os.path.join(home, "Android", "Sdk"),                             # Linux
        os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk")  # Windows
    ]
    for c in cands:
        if c and os.path.isdir(c):
            return c
    return None


def build_tools_dir(sdk):
    env = os.environ.get("BUILD_TOOLS")
    base = os.path.join(sdk, "build-tools")
    if env:
        p = os.path.join(base, env)
        if os.path.isdir(p):
            return p
    if os.path.isdir(base):
        dirs = [d for d in os.listdir(base) if os.path.isdir(os.path.join(base, d))]
        if dirs:
            return os.path.join(base, sorted(dirs, key=lambda s: [int(x) if x.isdigit() else 0 for x in s.replace("-", ".").split(".")])[-1])
    return None


def run(cmd, cwd=ROOT):
    log("   $ " + " ".join(cmd))
    subprocess.run(cmd, cwd=cwd, check=True)


def build_jar():
    sdk = android_sdk()
    if not sdk:
        sys.exit("❌ 找不到 Android SDK：设置 ANDROID_SDK 或在 local.properties 写 sdk.dir=...")
    bt = build_tools_dir(sdk)
    if not bt:
        sys.exit(f"❌ 找不到 build-tools：{os.path.join(sdk, 'build-tools')}")
    d8_jar = os.path.join(bt, "lib", "d8.jar")
    if not os.path.exists(d8_jar):
        sys.exit(f"❌ 找不到 d8：{d8_jar}")

    log("📌 编译模块")
    run([gradlew(), ":okp-plugin:assembleDebug"])

    aars = glob.glob(os.path.join(MODULE, "build", "outputs", "aar", "*.aar"))
    if not aars:
        sys.exit("❌ 没有生成 aar，检查 gradle 输出")
    aar = aars[0]

    work = os.path.join(PLUGIN_DIR, ".work")
    shutil.rmtree(work, ignore_errors=True)
    os.makedirs(os.path.join(work, "aar"), exist_ok=True)
    os.makedirs(os.path.join(work, "dex"), exist_ok=True)

    log("📌 从 aar 取 classes.jar")
    with zipfile.ZipFile(aar) as z:
        with z.open("classes.jar") as src, open(os.path.join(work, "aar", "classes.jar"), "wb") as dst:
            shutil.copyfileobj(src, dst)

    log("📌 D8 → classes.dex")
    run(["java", "-cp", d8_jar, "com.android.tools.r8.D8", "--min-api", "21",
         "--output", os.path.join(work, "dex"), os.path.join(work, "aar", "classes.jar")])

    log("📌 打 spider-final.jar")
    os.makedirs(PLUGIN_DIR, exist_ok=True)
    if os.path.exists(JAR):
        os.remove(JAR)
    with zipfile.ZipFile(JAR, "w", zipfile.ZIP_DEFLATED) as z:
        z.write(os.path.join(work, "dex", "classes.dex"), "classes.dex")
    shutil.rmtree(work, ignore_errors=True)
    log(f"   {JAR}  ({os.path.getsize(JAR)//1024} KB)")


def validate_api():
    p = os.path.join(MODULE, "src", "main", "assets", "api.json")
    d = json.load(open(p, encoding="utf-8"))
    n = len(d.get("sites", []))
    if n == 0:
        sys.exit("❌ api.json 里 sites 为空")
    log(f"📌 api.json 校验通过，站点数={n}")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("url")
    ap.add_argument("keyword", nargs="?")
    ap.add_argument("--kw", dest="kw2", default=None)
    ap.add_argument("--name", default=None)
    ap.add_argument("--out", default=os.path.join(PLUGIN_DIR))
    ap.add_argument("--rebuild", action="store_true")
    args = ap.parse_args()

    if args.rebuild or not os.path.exists(JAR):
        if args.rebuild:
            log("📌 --rebuild：强制重编 jar")
        else:
            log("📌 还没有 spider-final.jar，先编译")
        build_jar()
    validate_api()

    kw = args.kw2 or args.keyword or "电影"
    cmd = [sys.executable, os.path.join(ROOT, "tools", "vodgen.py"),
           args.url, "--kw", kw, "--jar", JAR, "--out", args.out]
    if args.name:
        cmd += ["--name", args.name]
    log(f"📌 生成插件（关键词：{kw}）")
    subprocess.run(cmd, check=True)

    zips = sorted(glob.glob(os.path.join(args.out, "*.zip")), key=os.path.getmtime)
    if zips:
        zp = zips[-1]
        log(f"\n✅ 产物：{zp}")
        log(f"   {os.path.getsize(zp)//1024} KB  md5={hashlib.md5(open(zp,'rb').read()).hexdigest()}")


if __name__ == "__main__":
    main()
