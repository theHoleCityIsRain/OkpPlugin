#!/bin/bash
set -e
export LANG=en_US.UTF-8

# =====================================================================
#  comics 插件打包脚本（产物落在 fastcommic/plugin/，不在 build/ 里）
#
#  clean 安全：产物都在 fastcommic/plugin/，clean 只删 build/，删不到这里的
#  jar / api.json。只是 clean 完 aar 没了，要重新 assembleDebug 再跑本脚本。
#
#  用法：
#     1) ./gradlew :fastcommic:assembleDebug       # clean 过也没事，重新编即可
#     2) bash fastcommic/plugin/run.sh            # 出 dex jar + api.json + zip
# =====================================================================

SCRIPT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
ROOT_DIR=$(cd "${SCRIPT_DIR}/.." && pwd)
# 兼容两种布局：
#   1) <repo>/fastcommic/plugin/run.sh   （模块内）
#   2) <repo>/plugin/run.sh + <repo>/fastcommic/  （独立开源仓库，当前布局）
if [ -d "${ROOT_DIR}/fastcommic/src" ]; then
    MODULE_DIR="${ROOT_DIR}/fastcommic"
else
    MODULE_DIR="${ROOT_DIR}"
fi

AAR_PATH="${MODULE_DIR}/build/outputs/aar/fastcommic-debug.aar"   # gradle 生成，只读
SRC_API="${MODULE_DIR}/src/main/assets/api.json"                  # 站点配置源头

OUT_DIR="${SCRIPT_DIR}"                    # 产物目录：fastcommic/plugin/
WORK_DIR="${SCRIPT_DIR}/.work"             # 临时目录（class/dex），可随时删
OUT_JAR="${OUT_DIR}/spider-final.jar"
OUT_API="${OUT_DIR}/api.json"
PLUGIN_NAME="${PLUGIN_NAME:-FastCommic}"        # 插件名 = 解压后的文件夹名
OUT_ZIP="${OUT_DIR}/${PLUGIN_NAME}.zip"

ANDROID_SDK="${ANDROID_SDK:-$HOME/Library/Android/sdk}"
BUILD_TOOLS="${BUILD_TOOLS:-34.0.0}"
D8_JAR="${ANDROID_SDK}/build-tools/${BUILD_TOOLS}/lib/d8.jar"

# 0) 打包前先校验 api.json 合法性（防止写坏的文件被打进包）
python3 - "$SRC_API" <<'PYEOF'
import json, sys
p = sys.argv[1]
d = json.load(open(p, encoding='utf-8'))
n = len(d.get('sites', []))
assert n > 0, 'sites 为空'
print('📌 api.json 校验通过，站点数=%d' % n)
PYEOF

# 1) 检查输入
if [ ! -f "${AAR_PATH}" ]; then
    echo "❌ 缺少 aar：${AAR_PATH}"
    echo "   先跑 ./gradlew :fastcommic:assembleDebug（不要加 clean）"
    exit 1
fi
if [ ! -f "${D8_JAR}" ]; then
    echo "❌ 缺少 d8：${D8_JAR}"
    exit 1
fi
if [ ! -f "${SRC_API}" ]; then
    echo "❌ 缺少 api.json：${SRC_API}"
    exit 1
fi

# 2) 从 aar 取 classes.jar
echo "📌 解压 aar 取 classes.jar"
rm -rf "${WORK_DIR}"
mkdir -p "${WORK_DIR}/aar" "${WORK_DIR}/dex"
unzip -q -o "${AAR_PATH}" classes.jar -d "${WORK_DIR}/aar"
CLASSES_JAR="${WORK_DIR}/aar/classes.jar"

# 3) D8 → classes.dex（min-api 21）
echo "📌 D8 编译 dex"
java -cp "${D8_JAR}" com.android.tools.r8.D8 --min-api 21 \
    --output "${WORK_DIR}/dex" "${CLASSES_JAR}"

# 4) 打包最终 jar（只有 classes.dex）
echo "📌 打最终 jar"
rm -f "${OUT_JAR}"
jar cf "${OUT_JAR}" -C "${WORK_DIR}/dex" classes.dex

# 5) 同步 api.json（站点配置）
cp -f "${SRC_API}" "${OUT_API}"

# 6) 同步部署目录 ${PLUGIN_NAME}/（jar + api.json），再由它打 zip
#    这样 plugin/ 根目录、plugin/${PLUGIN_NAME}/、${PLUGIN_NAME}.zip 三处永远是同一份。
DEPLOY_DIR="${OUT_DIR}/${PLUGIN_NAME}"
echo "📌 同步部署目录 ${DEPLOY_DIR}"
mkdir -p "${DEPLOY_DIR}"
cp -f "${OUT_JAR}" "${DEPLOY_DIR}/spider-final.jar"
cp -f "${OUT_API}" "${DEPLOY_DIR}/api.json"

echo "📌 打 zip（Python zipfile：中文名 UTF-8 + 0x800 标志位，Android 解压不乱码）"
rm -f "${OUT_ZIP}"
python3 - "$OUT_DIR" "$PLUGIN_NAME" <<'PYEOF'
import os, sys, zipfile
out_dir, name = sys.argv[1], sys.argv[2]
d = os.path.join(out_dir, name)
zp = os.path.join(out_dir, name + '.zip')
if os.path.exists(zp):
    os.remove(zp)
with zipfile.ZipFile(zp, 'w', zipfile.ZIP_DEFLATED) as z:
    z.write(d, name + '/')
    z.write(os.path.join(d, 'api.json'), name + '/api.json')
    z.write(os.path.join(d, 'spider-final.jar'), name + '/spider-final.jar')
print('   %s (%d entries)' % (os.path.basename(zp), len(zipfile.ZipFile(zp).namelist())))
PYEOF

# 7) 收尾
rm -rf "${WORK_DIR}"

echo "✅ 完成（全部落在 ${OUT_DIR}）"
for f in "${OUT_JAR}" "${OUT_API}" "${DEPLOY_DIR}/spider-final.jar" "${DEPLOY_DIR}/api.json" "${OUT_ZIP}"; do
    printf "   %-28s %8s  %s  md5=%s\n" \
        "$(basename "$f")" \
        "$(du -h "$f" | awk '{print $1}')" \
        "$(date -r "$f" "+%Y-%m-%d %H:%M:%S")" \
        "$(md5 -q "$f" 2>/dev/null || md5sum "$f" | awk '{print $1}')"
done
echo
echo "⚠️  build/outputs/aar/ 下的 funCommic.zip、spider-final.jar 是迁移前的旧副本，"
echo "    本脚本不再更新它们；请以 ${OUT_DIR} 下的文件为准（别把旧副本当新版拷出去）。"
