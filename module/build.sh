#!/usr/bin/env bash
# eggy120 模块构建脚本（Windows Git Bash / Linux 均可，路径用环境变量覆盖）
set -e
cd "$(dirname "$0")"

JDK="${JDK_HOME:-/d/jdk21/jdk-21.0.12.1+1/bin}"
BT="${BUILD_TOOLS:-D:/工作区/.build-tools/android-14}"
AJ="${ANDROID_JAR:-}"
KS="${KEYSTORE:-eggy120.jks}"
KSPASS="${KEYSTORE_PASS:-eggy120}"

if [ ! -f "$KS" ]; then
  "$JDK/keytool" -genkeypair -keystore "$KS" -alias eggy120 -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$KSPASS" -keypass "$KSPASS" -dname "CN=eggy120" >/dev/null 2>&1
  echo "generated keystore $KS"
fi

rm -rf build/classes build/dex
mkdir -p build/classes build/dex

# 模块源码没有 import android.*（stub 自带 Xposed API 最小接口），不依赖 android.jar
"$JDK/javac" -encoding UTF-8 --release 8 -nowarn -d build/classes $(find src stubs -name "*.java")
"$JDK/java" -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 26 --output build/dex $(find build/classes/com -name "*.class")

if [ -n "$AJ" ] && [ -f "$AJ" ] && [ -x "$BT/aapt2.exe" ]; then
  # 完整路径：有 android.jar 时用 aapt2 生成骨架 APK
  "$BT/aapt2.exe" link -o build/base.apk --manifest AndroidManifest.xml -I "$AJ" \
    --min-sdk-version 26 --target-sdk-version 34 --version-code 2 --version-name 1.1
  cp build/base.apk build/repack.apk
else
  # 精简路径：没有 android.jar 时复用 dist/eggy120.apk 的 manifest/资源，只换 classes.dex 重签
  cp ../dist/eggy120.apk build/repack.apk
fi

"D:/python/python.exe" - <<'PY'
import zipfile
base = 'build/repack.apk'
out = 'build/base.apk'
zin = zipfile.ZipFile(base)
zout = zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED)
for it in zin.infolist():
    n = it.filename
    if n.startswith('META-INF/') and not n.startswith('META-INF/xposed/'):
        continue  # 丢掉旧签名
    if n in ('classes.dex', 'META-INF/xposed/module.prop', 'assets/xposed_init',
             'META-INF/xposed/java_init.list', 'META-INF/xposed/scope.list'):
        continue
    zout.writestr(n, zin.read(n))
for f, arc in [('build/dex/classes.dex', 'classes.dex'),
               ('assets/xposed_init', 'assets/xposed_init'),
               ('META-INF/xposed/module.prop', 'META-INF/xposed/module.prop'),
               ('META-INF/xposed/java_init.list', 'META-INF/xposed/java_init.list'),
               ('META-INF/xposed/scope.list', 'META-INF/xposed/scope.list')]:
    zout.write(f, arc)
zout.close()
PY

# zipalign 可选（没有 native 库时不影响安装；有就对齐一下）
if "$BT/zipalign.exe" -f -p 4 build/base.apk build/aligned.apk 2>/dev/null; then
  SIGN_IN=build/aligned.apk
else
  SIGN_IN=build/base.apk
fi
"$JDK/java" -jar "$BT/lib/apksigner.jar" sign --ks "$KS" --ks-pass "pass:$KSPASS" --key-pass "pass:$KSPASS" \
  --out build/eggy120.apk "$SIGN_IN"
"$JDK/java" -jar "$BT/lib/apksigner.jar" verify --print-certs build/eggy120.apk | head -3
echo "OK: $(pwd)/build/eggy120.apk"
