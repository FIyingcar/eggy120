#!/usr/bin/env bash
# eggy120 免 root 伴侣 App 构建脚本（R8 混淆 + core.dex 加密壳 + 随机包名/随机 Java 命名空间 + 同时是 LSPosed 模块）
# 用法：ANDROID_JAR=/path/android.jar bash app/build.sh [--dev] [--pkg com.x.y] [--jpkg com.a.b] [--version-name 1.0] [--version-code 1]
set -e
cd "$(dirname "$0")"

JDK="${JDK_HOME:-/d/jdk21/jdk-21.0.12.1+1/bin}"
BT="${BUILD_TOOLS:-D:/工作区/.build-tools/android-14}"
AJ="${ANDROID_JAR:-}"
R8JAR="${R8_JAR:-../../.build-tools/r8-9.6.3.jar}"
SHIZUKU_JAR="${SHIZUKU_JAR:-../../.build-tools/shizuku-13.1.5.jar}"
KS="${KEYSTORE:-$(cd .. && pwd)/module/eggy120.jks}"
KSPASS="${KEYSTORE_PASS:-eggy120}"
DEV_PKG="com.whale.eggy120.helper"
PKG=""
JPKG=""
RANDOM_PKG=0
VER_NAME="1.4.2"
VER_CODE="7"

while [ $# -gt 0 ]; do
  case "$1" in
    --dev) PKG="$DEV_PKG"; JPKG="com.whale.eggy120"; shift ;;
    --random) RANDOM_PKG=1; shift ;;
    --pkg) PKG="$2"; shift 2 ;;
    --jpkg) JPKG="$2"; shift 2 ;;
    --version-name) VER_NAME="$2"; shift 2 ;;
    --version-code) VER_CODE="$2"; shift 2 ;;
    *) echo "unknown arg $1"; exit 2 ;;
  esac
done

if [ -z "$AJ" ] || [ ! -f "$AJ" ]; then echo "need ANDROID_JAR (android.jar)"; exit 2; fi
if [ ! -f "$R8JAR" ]; then echo "need R8_JAR ($R8JAR)"; exit 2; fi
if [ ! -f "$SHIZUKU_JAR" ]; then echo "need SHIZUKU_JAR ($SHIZUKU_JAR)"; exit 2; fi
if [ ! -f "$KS" ]; then echo "need KEYSTORE ($KS)"; exit 2; fi
# 签名证书 SHA-256 指纹（防重打包校验用，也参与 core.dex 密钥派生）
CERT_SHA256=$("$JDK/keytool" -list -v -keystore "$KS" -storepass "$KSPASS" -alias eggy120 2>/dev/null | tr -d '\r' | awk '/SHA256:/{print $2; exit}' | tr -d ':' | tr 'A-F' 'a-f')
if [ ${#CERT_SHA256} -ne 64 ]; then echo "cert sha256 fail: [$CERT_SHA256]"; exit 2; fi

gen_pkg() {
  "D:/python/python.exe" - <<'PY'
import random, re, os
words = ["aurora","lumen","cedar","maple","harbor","nimbus","quiver","zephyr","atlas","prism","orbit","velvet","solace","pixel","dune","ember","cobalt","willow","saffron","falcon","meadow","lantern","ripple","quartz"]
wl = os.path.join("..","tools",".words.local")
if os.path.exists(wl):
    for ln in open(wl, encoding="utf-8", errors="ignore"):
        w = re.sub(r"[^a-z]", "", ln.strip().lower())
        if 3 <= len(w) <= 12: words.append(w)
r = random.SystemRandom()
print("com.%s.%s" % (r.choice(words) + r.choice(words), r.choice(words)))
PY
}

# 默认（不带 --random/--pkg）构建 = 默认包名版本：包名 com.whale.eggy120.helper，Java 命名空间 com.whale.eggy120
if [ -z "$PKG" ]; then
  if [ "$RANDOM_PKG" = "1" ]; then PKG=$(gen_pkg); else PKG="$DEV_PKG"; fi
fi
if [ -z "$JPKG" ]; then
  if [ "$RANDOM_PKG" = "1" ]; then JPKG=$(gen_pkg); else JPKG="com.whale.eggy120"; fi
fi

echo "package=$PKG jpkg=$JPKG"
rm -rf build
mkdir -p build/classes build/stub-classes build/r8-core build/r8-primary build/r8-backend build/backend-classes build/assets build/tool

# 1) 生成构建副本：把 Java 包名 com.whale.eggy120 全部替换成随机 JPKG（源码仓库里不变）
"D:/python/python.exe" - <<PY
import os, re
SHARED = {"Tables.java","Rotor.java","Mode3.java","Marshal.java","NpkPatcher.java"}
JP = "$JPKG"
def cp(src, dst):
    os.makedirs(os.path.dirname(dst), exist_ok=True)
    s = open(src, encoding="utf-8").read().replace("com.whale.eggy120", JP)
    open(dst, "w", encoding="utf-8").write(s)
os.makedirs("build/gen/src", exist_ok=True)
os.makedirs("build/gen/backend", exist_ok=True)
for root in ("src", "core-src"):
    for dp, dn, fns in os.walk(root):
        for fn in fns:
            if not fn.endswith(".java"): continue
            cp(os.path.join(dp, fn), os.path.join("build/gen/src", fn))
for fn in SHARED:
    cp(os.path.join("../module/src/com/whale/eggy120", fn), os.path.join("build/gen/src", fn))
for dp, dn, fns in os.walk("backend/src"):
    for fn in fns:
        if fn.endswith(".java"):
            cp(os.path.join(dp, fn), os.path.join("build/gen/backend", fn))
PY

# 1b) LSPosed 通道副本（xp 包）：补丁引擎 + GuardLogic + LsposedHook，编进 primary dex，由游戏进程里的 LSPosed 调用
"D:/python/python.exe" - <<PY
import os
JP = "$JPKG"
PKG = "$PKG"
SHARED = ["Tables.java","Rotor.java","Mode3.java","Marshal.java","NpkPatcher.java"]
os.makedirs("build/gen/xp", exist_ok=True)
for fn in SHARED:
    s = open(os.path.join("../module/src/com/whale/eggy120", fn), encoding="utf-8").read()
    s = s.replace("package com.whale.eggy120;", "package com.whale.eggy120.xp;")
    s = s.replace("com.whale.eggy120", JP)
    open(os.path.join("build/gen/xp", fn), "w", encoding="utf-8").write(s)
gl = open(os.path.join("core-src/com/whale/eggy120", "GuardLogic.java"), encoding="utf-8").read()
gl = gl.replace("package com.whale.eggy120;", "package com.whale.eggy120.xp;").replace("com.whale.eggy120", JP)
open("build/gen/xp/GuardLogic.java", "w", encoding="utf-8").write(gl)
for dp, dn, fns in os.walk("xposed-src"):
    for fn in fns:
        if fn.endswith(".java"):
            s = open(os.path.join(dp, fn), encoding="utf-8").read()
            s = s.replace("com.whale.eggy120", JP).replace("__APP_PKG__", PKG)
            open(os.path.join("build/gen/xp", fn), "w", encoding="utf-8").write(s)
PY

# 1c) 每次构建随机 16 字节 core.dex 密钥：K1^K2^K3^证书指纹前16字节 = 真实密钥，填进 CoreBridge 占位符
"D:/python/python.exe" - "$CERT_SHA256" <<'PY'
import sys, os
cert = sys.argv[1].strip().lower()
cb = bytes.fromhex(cert)[:16]
key = os.urandom(16)
a = os.urandom(16)
b = os.urandom(16)
c = bytes(x ^ y ^ z ^ w for x, y, z, w in zip(key, a, b, cb))
p = "build/gen/src/CoreBridge.java"
s = open(p, encoding="utf-8").read()
for k, v in (("__K1__", a.hex()), ("__K2__", b.hex()), ("__K3__", c.hex()), ("__CERT_SHA256__", cert)):
    if k not in s:
        raise SystemExit("placeholder missing: " + k)
    s = s.replace(k, v)
open(p, "w", encoding="utf-8").write(s)
open("build/core.key", "w").write(key.hex())
print("core key rotated")
PY

# 2) 编译（Xposed stubs + app+core+xp + backend）
"$JDK/javac" -encoding UTF-8 --release 8 -nowarn -d build/stub-classes $(find ../module/stubs -name "*.java")
"$JDK/javac" -encoding UTF-8 --release 8 -nowarn -cp "$AJ;$SHIZUKU_JAR;build/stub-classes" -d build/classes $(find build/gen/src build/gen/xp -name "*.java")
"$JDK/javac" -encoding UTF-8 --release 8 -nowarn -d build/backend-classes $(find build/gen/backend -name "*.java")

# 3) 拆分 core.jar（之后加密进 assets）与 primary.jar（壳/组件/LSPosed 入口 + xp 副本）
JP_PATH=$("D:/python/python.exe" -c "print('$JPKG'.replace('.','/'))")
"D:/python/python.exe" - <<PY
import os, zipfile
CORE = {"Tables","Rotor","Mode3","Marshal","NpkPatcher","GuardLogic","Locker","BackendClient","Kv",
        "GuardEngine","Activation","Paths","GuardRuntime","Bootstrap"}
root = "build/classes"
pre = "$JP_PATH/"
core, prim = [], []
for dp, dn, fns in os.walk(root):
    for fn in fns:
        if not fn.endswith(".class"): continue
        rel = os.path.relpath(os.path.join(dp, fn), root).replace("\\\\", "/")
        if rel.startswith(pre + "xp/"):
            prim.append(rel)
            continue
        if rel.startswith(pre):
            base = fn.split("\$")[0].replace(".class", "")
            (core if base in CORE else prim).append(rel)
        else:
            prim.append(rel)
def mk(jar, files):
    with zipfile.ZipFile(jar, "w", zipfile.ZIP_DEFLATED) as z:
        for f in files:
            z.write(os.path.join(root, f), f)
mk("build/core.jar", core)
mk("build/primary.jar", prim)
print("core classes:", len(core), "primary classes:", len(prim))
PY

# 4) 生成 proguard 规则（替换成 JPKG）并 R8 混淆两个 dex
sed "s/com\\.whale\\.eggy120/$JPKG/g" core.pro > build/core.pro
sed "s/com\\.whale\\.eggy120/$JPKG/g" primary.pro > build/primary.pro
"$JDK/java" -cp "$R8JAR" com.android.tools.r8.R8 --release --min-api 30 --lib "$AJ" \
  --classpath build/primary.jar --classpath "$SHIZUKU_JAR" --pg-conf build/core.pro --output build/r8-core build/core.jar
"$JDK/java" -cp "$R8JAR" com.android.tools.r8.R8 --release --min-api 30 --lib "$AJ" \
  --classpath build/core.jar --classpath build/stub-classes --pg-conf build/primary.pro --output build/r8-primary build/primary.jar "$SHIZUKU_JAR"

# 5) core.dex 加密进 assets/d.dat（密钥 = 本次构建随机 key）
"$JDK/javac" -encoding UTF-8 -d build/tool ../tools/CryptTool.java
CORE_KEY=$(cat build/core.key)
"$JDK/java" -cp build/tool CryptTool enc "$CORE_KEY" build/r8-core/classes.dex build/assets/d.dat

# 6) 后端 -> R8 -> assets/b.jar
cat > build/backend.pro <<EOF
-keep class $JPKG.backend.Backend { public static void main(java.lang.String[]); }
-dontwarn **
-allowaccessmodification
EOF
"$JDK/java" -cp "$R8JAR" com.android.tools.r8.R8 --release --min-api 30 --lib "$AJ" \
  --pg-conf build/backend.pro --output build/r8-backend $(find build/backend-classes -name "*.class")
"D:/python/python.exe" - <<'PY'
import zipfile
with zipfile.ZipFile("build/assets/b.jar", "w", zipfile.ZIP_DEFLATED) as z:
    z.write("build/r8-backend/classes.dex", "classes.dex")
PY

# 7) 资源 + manifest
"D:/python/python.exe" - <<PY
s = open("AndroidManifest.xml", encoding="utf-8").read()
s = s.replace("__PACKAGE__", "$PKG").replace("com.whale.eggy120", "$JPKG")
open("build/AndroidManifest.xml", "w", encoding="utf-8").write(s)
PY
# 默认包名引导版内嵌：随机包名版本 APK（r.apk）与签名 keystore（k.jks，私钥留在包里）
if [ -n "$EMBED_RANDOM" ] && [ -f "$EMBED_RANDOM" ]; then cp "$EMBED_RANDOM" build/assets/r.apk; fi
if [ "$EMBED_KEY" = "1" ]; then cp "$KS" build/assets/k.jks; fi
"$BT/aapt2.exe" compile --dir res -o build/res.zip
"$BT/aapt2.exe" link -o build/base.apk --manifest build/AndroidManifest.xml -I "$AJ" \
  --min-sdk-version 30 --target-sdk-version 34 --version-code "$VER_CODE" --version-name "$VER_NAME" \
  -A build/assets build/res.zip

# 8) 合入 classes.dex + 资源 + LSPosed 模块元数据（xposed_init / META-INF/xposed）
"D:/python/python.exe" - <<PY
import zipfile, os
base = zipfile.ZipFile("build/base.apk")
names = set(base.namelist())
with zipfile.ZipFile("build/unsigned.apk", "w", zipfile.ZIP_DEFLATED) as out:
    for it in base.infolist():
        if it.filename.startswith("META-INF/"):
            continue
        if it.filename == "classes.dex":
            continue
        out.writestr(it, base.read(it.filename))
    out.write("build/r8-primary/classes.dex", "classes.dex")
    for an in ("b.jar", "d.dat"):
        if ("assets/" + an) not in names:
            out.write("build/assets/" + an, "assets/" + an)
    # LSPosed：只走经典（legacy）入口。不要写 META-INF/xposed/*，否则模块同时带 modern 身份，
    # LSPosed 2.x 会按 libxposed API 102 去加载入口（本模块入口是 IXposedHookLoadPackage），结果静默不加载。
    out.writestr("assets/xposed_init", "$JPKG.XposedEntry")
PY

# 9) 对齐 + 签名
"$BT/zipalign.exe" -f -p 4 build/unsigned.apk build/aligned.apk
if [ "$PKG" = "$DEV_PKG" ]; then OUT="build/egg120-${VER_NAME}-default.apk"; else OUT="build/egg120-${VER_NAME}-${PKG}.apk"; fi
"$JDK/java" -jar "$BT/lib/apksigner.jar" sign --ks "$KS" --ks-key-alias eggy120 \
  --ks-pass "pass:$KSPASS" --key-pass "pass:$KSPASS" --out "$OUT" build/aligned.apk
"$JDK/java" -jar "$BT/lib/apksigner.jar" verify --print-certs "$OUT" | head -3
echo "OK: $(cd .. && pwd)/app/$OUT"
