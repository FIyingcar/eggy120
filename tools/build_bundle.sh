#!/usr/bin/env bash
# 一次构建两个包：
#  1) 随机包名版本（正式版）  → dist/egg120-<ver>-<随机包名>.apk
#  2) 默认包名引导版（内嵌随机版 APK + keystore 私钥）→ dist/egg120-<ver>-default.apk
# 需要环境变量 ANDROID_JAR（可选 R8_JAR / SHIZUKU_JAR / KEYSTORE / KEYSTORE_PASS / JDK_HOME）
set -e
cd "$(dirname "$0")/../app"
: "${ANDROID_JAR:?need ANDROID_JAR}"

echo "== [1/2] 随机包名版本 =="
bash build.sh --random 2>&1 | tail -3
RAPK=$(ls -t build/egg120-*-com.*.apk | head -1)
mkdir -p ../dist
cp "$RAPK" "../dist/$(basename "$RAPK")"
echo "random -> ../dist/$(basename "$RAPK")"

echo "== [2/2] 默认包名引导版（内嵌随机版 + 私钥）=="
EMBED_RANDOM="../dist/$(basename "$RAPK")" EMBED_KEY=1 bash build.sh 2>&1 | tail -3
cp build/egg120-*-default.apk ../dist/
ls -la ../dist/"$(basename "$RAPK")" ../dist/egg120-*-default.apk
