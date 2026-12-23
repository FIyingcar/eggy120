# eggy120 — 蛋仔派对 120 帧补丁（LSPosed 模块）

给《蛋仔派对》安卓版解锁 120 帧设置项并真正生效的小工具，做成 **LSPosed 模块**：
游戏每次启动、在读取脚本包之前，自动检查并给 `script.npk` 打上 4 处字节码补丁。
网易只要不删掉脚本里的 120 帧逻辑，游戏热更/版本更新后补丁会**自动重新适配**，不需要人工再改。

> 仅供学习研究使用。修改游戏文件可能违反用户协议，风险自负。

## 它改了什么

《蛋仔派对》的脚本是 NeoX 自研的魔改 Python 2.7 字节码（3 字节指令），打包在
`/sdcard/Android/data/com.netease.party/files/NeoX/Documents/script.npk` 里（每一条目 = ROTOR 加密 + zlib + 字节反转）。
模块**不改 NPK 索引、不改条目长度**，把其中两个脚本（按内容特征自动定位，不依赖固定条目号）改 4 处：

| 位置 | 原逻辑 | 补丁后 |
|---|---|---|
| `RenderManager.__init__` | `self._high_fps_120 = False` | `= True` |
| `RenderManager` 类属性 | `ALLOW_120_NON_PC = False` | `= True` |
| `RenderManager._refresh_fps_set` | `if Globals.frame_rate != -1 and not force: return`（初始化调用时 force 不为真，120 分支根本走不到） | 去掉这个早退 |
| 设置项 `FPS_MODE` 的“高”选项 | value=1，文案 key `UI_SETTING_FPS_MODE_HIGH` | value=2（即 `FpsModeType.FPS_120`），文案 key 换成 `UI_SETTING_FPS_MODE_120` |

改完之后设置面板里原来的「帧率：高 / 节能」会变成「**120帧** / 节能」，选中即
`RenderManager` 走 120 分支：`get_phone_high_fps_limit()` 返回 120、
`game3d.set_vsync(False)` + `set_frame_limit(False)` 解开引擎帧率限制。

（字节码里 `_high_fps_120` 原本没有任何地方会置 True —— 这是 PC 端/云控才走的分支。
`True` 的索引、函数边界、常量表都在运行时从 pyc 里解析出来，所以不写死偏移。）

## 目录

```
module/                     LSPosed 模块（源码 + 构建脚本）
  src/com/whale/eggy120/
    XposedEntry.java        LSPosed 入口：handleLoadPackage 里同步打补丁（带 mtime 缓存）
    NpkPatcher.java         补丁引擎：NPK 解析/写入、pyc 定位、4 处补丁
    Marshal.java            pyc（marshal 流）解析器
    Mode3.java              NPK 索引区 mode3 分块解密（仅解密）
    Rotor.java              ROTOR 条目加解密
    Tables.java             AES / ROTOR 查找表（由 Python 侧生成）
    Main.java               PC 命令行测试入口
  stubs/                    编译期用的 Xposed API 最小 stub（不打包进 dex）
  AndroidManifest.xml
  assets/xposed_init
  META-INF/xposed/          LSPosed 模块元数据（module.prop / java_init.list / scope.list）
  build.sh                  构建脚本（javac → d8 → aapt2 → zipalign → apksigner）
dist/eggy120.apk            构建好的模块
```

## 用法

1. 手机需要已安装 **LSPosed**（Zygisk 或 Riru 版本均可）。
2. 安装 `dist/eggy120.apk`。
3. 在 LSPosed 管理器里启用「Eggy120」，作用域勾选「蛋仔派对」（`com.netease.party`）。
   （也可以用命令行：`lspctl module enable --user=0 com.whale.eggy120 && lspctl scope add --user=0 com.whale.eggy120 com.netease.party`）
4. 重新打开游戏。第一次启动模块会在进程早期同步重写 `script.npk`（约 5 秒，之后有缓存不再重复），
   进游戏后到 设置 → 界面 → 帧率，应能看到「120帧」。
5. 游戏热更后 `script.npk` 变了（lastModified/大小变化），下次启动模块会自动重新打补丁；
   如果网易把 120 帧相关逻辑删掉/大改，模块会在 LSPosed 日志里打 `eggy120 patch: ... note=...` 并跳过（不会把游戏改坏）。

日志查看：`logcat` 里 tag `LSPosed-Bridge`，或 `/data/adb/lspd/log/` 下搜索 `eggy120`。

### 有效果的前提

- 屏幕当前刷新率得能到 120Hz。部分 ColorOS/OxygenOS 版本会按应用锁刷新率
  （`/my_product/etc/refresh_rate_config.xml` 的 rateId 表），需要把系统刷新率切到 120Hz 模式 /
  或在 ColorOS 的“屏幕刷新率”里把这个应用设为高刷 / 开兼容模式。与本模块无关。
- 模块只对手机版 `script.npk` 生效；PC 版不适用。

## 自己构建

需要 JDK（17+）、Android build-tools（`aapt2` / `zipalign` / `lib/apksigner.jar`、`lib/d8.jar`）
和 platform 的 `android.jar`。用环境变量指定：

```bash
export JDK_HOME=/path/to/jdk/bin
export BUILD_TOOLS=/path/to/android-sdk/build-tools/35.0.0
export ANDROID_JAR=/path/to/android-sdk/platforms/android-35/android.jar
bash module/build.sh
```

产物在 `module/build/eggy120.apk`。首次构建会在 `module/eggy120.jks` 生成自签名证书
（可用 `KEYSTORE` / `KEYSTORE_PASS` 覆盖）。

### PC 上直接试引擎

```bash
cd module
javac -encoding UTF-8 -d out $(find src/com -name "*.java")
java -cp out com.whale.eggy120.Main /path/to/script.npk          # 就地打补丁
java -cp out com.whale.eggy120.Main /path/to/script.npk --dry    # 只检查不写
```

## 备注

- NPK 索引解密（mode3）与 ROTOR 算法参考了 [NeoXtractor](https://github.com/NeoXtractor/NeoXtractor) 的思路。
- 补丁只改脚本字节码，不 hook 任何游戏 Java 方法，也不在游戏里加载第三方 so；
  唯一的运行时 hook 是 LSPosed 入口本身。
- 条目重压缩后长度必须 ≤ 原条目长度（索引不能动而索引区我们没有加密实现）；
  极端情况下会清空该 pyc 根对象的 lnotab（只影响报错行号，不影响执行）来腾出空间。
