#!/usr/bin/env bash
# 一条命令：网址 -> 插件 zip
# 用法: bash tools/make-plugin.sh <URL> [关键词]
set -euo pipefail
cd "$(dirname "$0")/.."

URL="${1:?用法: bash tools/make-plugin.sh <URL> [关键词]}"
KW="${2:-电影}"

if [ ! -f plugin/spider-final.jar ]; then
  echo "==> 首次运行：编译插件 jar（需要 Android SDK）"
  ./gradlew :fastcommic:assembleDebug
  bash plugin/run.sh
fi

echo "==> 生成插件"
python3 tools/vodgen.py "$URL" --kw "$KW"

echo
echo "==> 产物"
ls -lh plugin/*.zip | tail -3
