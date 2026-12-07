#!/bin/bash
# 规则站离线体检：搜索 → 列表 → 详情 → 章节（只判 CSS/JSON，JS 规则标记 unknown）
set -e
ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
if [ -d "$ROOT/fastcommic/src" ]; then MODULE="$ROOT/fastcommic"; else MODULE="$ROOT"; fi
JSOUP=$(ls ~/.gradle/caches/modules-2/files-2.1/org.jsoup/jsoup/1.15.4/*/jsoup-1.15.4.jar | head -1)
GSON=$(ls ~/.gradle/caches/modules-2/files-2.1/com.google.code.gson/gson/2.10.1/*/gson-2.10.1.jar | head -1)
OUT=${1:-/tmp/ruleprobe.tsv}
cd "$(dirname "${BASH_SOURCE[0]}")"
javac -cp "$JSOUP:$GSON" -d . RuleProbe.java
java -cp ".:$JSOUP:$GSON" RuleProbe "$MODULE/src/main/assets/api.json" > "$OUT"
echo "报告: $OUT  ($(wc -l < "$OUT") 行)"
