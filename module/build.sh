#!/usr/bin/env bash
# eggy120 模块构建脚本（Windows Git Bash / Linux 均可，路径用环境变量覆盖）
set -e
cd "$(dirname "$0")"

JDK="${JDK_HOME:-/d/jdk21/jdk-21.0.12.1+1/bin}"
BT="${BUILD_TOOLS:-C:/Windows/Temp/eggy/sdk/android-15}"
AJ="${ANDROID_JAR:-C:/Windows/Temp/eggy/sdk/android-35/android.jar}"
KS="${KEYSTORE:-eggy120.jks}"
KSPASS="${KEYSTORE_PASS:-eggy120}"

if [ ! -f "$KS" ]; then
  "$JDK/keytool" -genkeypair -keystore "$KS" -alias eggy120 -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$KSPASS" -keypass "$KSPASS" -dname "CN=eggy120" >/dev/null 2>&1
  echo "generated keystore $KS"
fi

rm -rf build/classes build/dex
mkdir -p build/classes build/dex

"$JDK/javac" -encoding UTF-8 --release 8 -nowarn -cp "$AJ" -d build/classes $(find src stubs -name "*.java")
"$JDK/java" -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --release --lib "$AJ" --output build/dex $(find build/classes/com -name "*.class")

"$BT/aapt2.exe" link -o build/base.apk --manifest AndroidManifest.xml -I "$AJ" \
  --min-sdk-version 26 --target-sdk-version 34 --version-code 1 --version-name 1.0

"D:/python/python.exe" - <<'PY'
import zipfile
z = zipfile.ZipFile('build/base.apk', 'a', zipfile.ZIP_DEFLATED)
for f, arc in [('build/dex/classes.dex', 'classes.dex'),
               ('assets/xposed_init', 'assets/xposed_init'),
               ('META-INF/xposed/module.prop', 'META-INF/xposed/module.prop'),
               ('META-INF/xposed/java_init.list', 'META-INF/xposed/java_init.list'),
               ('META-INF/xposed/scope.list', 'META-INF/xposed/scope.list')]:
    z.write(f, arc)
z.close()
PY

"$BT/zipalign.exe" -p -f 4 build/base.apk build/aligned.apk
"$JDK/java" -jar "$BT/lib/apksigner.jar" sign --ks "$KS" --ks-pass "pass:$KSPASS" --key-pass "pass:$KSPASS" \
  --out build/eggy120.apk build/aligned.apk
"$JDK/java" -jar "$BT/lib/apksigner.jar" verify --print-certs build/eggy120.apk | head -3
echo "OK: $(pwd)/build/eggy120.apk"
