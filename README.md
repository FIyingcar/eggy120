# eggy120 — 蛋仔派对 120 帧补丁（LSPosed 模块 + 免 root 伴侣 App）

> # ⚠️ 免责声明 / DISCLAIMER（使用前必读，全文见 [DISCLAIMER.md](DISCLAIMER.md)）
>
> - **仅供个人学习、技术研究、交流与教育使用**，与《蛋仔派对》/ 网易公司**无任何关联、未获任何授权**。
> - 修改客户端可能违反游戏用户协议，存在**风控、限流、临时或永久封禁账号**的风险；**一切后果由使用者自行承担**。
> - 按「现状」提供（AS IS），不保证可用、不被检测、不损坏数据或持续适配更新；**作者概不负责**。
> - **禁止商用、禁止外挂/作弊用途**；转载/再分发必须完整保留 [DISCLAIMER.md](DISCLAIMER.md) 与 [LICENSE](LICENSE)。
> - 使用本项目的任何文件即视为已阅读并同意全部条款；不同意请立刻删除。
>
> 本项目**不记录、不上传任何数据**；脚本补丁只读写游戏自身外置目录下的 `script.npk`。

本项目做两件事，核心是同一套纯 Java 补丁引擎：

| 形态 | 适合谁 | 说明 |
|---|---|---|
| `module/` **LSPosed 模块** | 已 root（LSPosed/Zygisk） | 游戏进程启动早期同步给 `script.npk` 打补丁，带日志感知的更新守卫 |
| `app/` **免 root 伴侣 App** | 不 root（Android 11+） | 内建「类似 Shizuku 的迷你 ADB 激活」：无线调试配对一次 → 以 shell(uid 2000) 拉起常驻后端 → 改脚本；无需装任何第三方 App |

> 两种形态共用 `module/src/com/whale/eggy120/` 的补丁引擎（`Tables/Rotor/Mode3/Marshal/NpkPatcher`），
> 同时启用也安全（幂等）。**不写更新日志 / 变更记录**，以仓库源码为准。

## 补丁内容

脚本是 NeoX 魔改 Python 2.7 字节码，打包在
`/sdcard/Android/data/com.netease.party/files/NeoX/Documents/script.npk`
（条目 = ROTOR 加密 + zlib + 反转前 128 字节）。补丁**不改 NPK 索引、不改条目长度**，按内容特征定位：

| 位置 | 原逻辑 | 补丁后 |
|---|---|---|
| `RenderManager.__init__` | `self._high_fps_120 = False` | `True` |
| `RenderManager` 类属性 | `ALLOW_120_NON_PC = False` | `True` |
| `RenderManager._refresh_fps_set` | 两处 `return None` 早退（`8e 00 00`） | 改成不早退（`a1 00 00`，两处都改） |
| 设置项 `FPS_MODE` 选项表（`GameSettingHelper` 模块顶层） | 两项：`(2,120) (0,节能)`；`BUILD_TUPLE 2` | 在 120 与节能之间插入 `(1,高)`，`BUILD_TUPLE 3` → 三项「120帧 / 高 / 节能」 |

「纯 Hook 优先」的探索路径已删除（实测 Java 层无可用钩子点，逻辑全在 `libclient.so` 的 Python 虚拟机里）。

## LSPosed 模块

- 位置：`module/`，产物 `dist/eggy120.apk`（模块 id `com.whale.eggy120`，不随 App 随机包名）。
- 启动早期（`handleLoadPackage`）同步打补丁并缓存 `.eggy120_cache`，备份被改条目原始字节到 `.eggy120_orig`。
- 守卫：**任何操作前先读 `NeoX/log.txt`**；检测到资源更新阶段（`*Stage - INFO - enter/jump_next/goto_stage`）→
  先把补丁版还原成原版，等更新结束后**再宽限 5 秒**才注入；热更换包 20 秒轮询发现后自动重打；
  4 个补丁点全丢 → 停止且不写任何东西；已打补丁文件重跑零改动（幂等）。
- 构建：`bash module/build.sh`（详见脚本内环境变量）。

## 免 root 伴侣 App

### 它怎么免 root 拿到权限

1. **内建迷你 ADB 客户端**（`AdbClient/AdbKey/AdbPairingClient/AdbMdns`）：自己实现 ADB TLS 连接与
   Android 11+ 无线调试配对（TLS + SPAKE2，`libadb.so` 来自 Shizuku，Apache-2.0）。
2. **无线调试首次配对**：开发者选项 → 无线调试 → 「使用配对码配对设备」→ 下拉通知栏在
   「输入配对码」通知里填 6 位码（RemoteInput，系统配对窗口不关才有效）。
3. **shell 后端**：配对成功拿到 adb shell 后，把 `assets/b.jar` 里的后端用
   `app_process` 以 uid 2000 拉起，监听 `127.0.0.1` 随机端口，256-bit 随机 token，只提供白名单文件操作
   （`STAT/TAIL/COPY/RM`，路径限定在游戏目录与本 App 外部 files 目录），不开放通用 shell；
   后端带看门狗（每 45 秒看 App 进程在不在，不在就拉起）。
4. **固定端口**：激活后自动执行等价 `adb tcpip <37001>`（可在设置改端口/开关），之后直连
   `127.0.0.1:37001`，不依赖 Wi-Fi；探测顺序：上次端口 → 固定端口 → `/proc/net/tcp*` 本机监听端口扫描 → mDNS。
5. **开机自启 / 保活**：无障碍服务为主（开机自动绑定 + 进入游戏时触发检查），
   `BOOT_COMPLETED` + 前台服务为辅；通过 adb shell 一次性授权给自己：
   `WRITE_SECURE_SETTINGS`、Doze 白名单、`RUN_ANY_IN_BACKGROUND`、`set-standby-bucket active`；
   重启后后端失效时，靠 `WRITE_SECURE_SETTINGS` 自动打开无线调试 + 已配对密钥重连并切回固定端口（需 Wi-Fi）。
6. **电脑脚本启动（不走无线调试）**：`USB 调试`连接电脑后，在 App「电脑脚本」页复制 `adb shell "..."` 命令执行即可。
   UI 已把路径/token 拼好。

### 启动链路（与 LSPosed 版相同的守卫）

- 守卫线程 20 秒一轮；游戏窗口出现（无障碍事件）立刻唤醒；读游戏 `log.txt` 判断更新中；
  更新中且当前文件是我们的补丁版 → 用备份还原原版；更新结束 +5 秒宽限再注入。
- 打补丁流程：`COPY` 脚本到 App 外部工作副本 → `NpkPatcher.patchFileSafe` → 把被改条目的原始字节
  加密写进私有目录 5 个随机文件 → 写回 `script.npk`（不落额外临时文件）→ 记戳缓存（戳命中不再搬运 60MB）。
- 重装/清数据后**没有备份但脚本已是补丁版**：从补丁形态反向还原出原版副本，重建备份后再缓存戳。
- 4 个补丁点全丢 → 停手并通知；4 点不完整 → 不写回。

### 数据与隐蔽

- **每次构建随机包名**（`com.<词><词>.<词>`），每次构建随机 Java 命名空间（manifest 组件类名随之随机）；
  仅图标/应用名固定（「蛋仔120帧助手」）。
- 默认包名 `com.whale.eggy120.helper` 的 dev 构建（`--dev`）启动自检命中后**拒绝提供功能**，引导安装随机版。
- **私有目录加密仓**（`Locker`，`/data/user/0/<pkg>/files/<随机目录>/`）：
  每次安装固定 5 个随机名文件（随机斜杠分层 + 驼峰 + 3 位随机后缀 + 随机扩展名），角色分别是
  加密索引、备份 A、备份 B（镜像）、主密钥碎片 A、主密钥碎片 B（藏在 2KB 噪声里）。
  备份内容 = 被改条目的原始加密字节（约 76KB），AES-256-GCM 加密；主密钥 `K = shareA XOR shareB` 仅运行时重组，
  分角色密钥 `SHA-256(K || role || salt)`；salt 存私有 SharedPreferences。
- 清「清理数据」只删私有备份/工作副本，不影响正在运行的后端。
- 敏感字面量（补丁锚点、路径、密钥、socket、token）不放在主 dex；`core.dex` 明文不出现在 APK 中。

### 加固（1 层真壳 + 9 项）

1. 构建期随机包名 + 随机 Java 命名空间（源码仓库里的 `com.whale.eggy120` 不进成品）。
2. R8 全量瘦身 + 重打包混淆（类/方法/字段名压成 `a/b/c`；字典可用 `tools/.words.local` 扩展）。
3. 字符串 / 路径 / 协议常量在 `core.dex` 内（加密），主 dex 仅留壳与组件。
4. **真 DEX 加密壳**：`core.dex` 用 AES-128-GCM 加密成 `assets/d.dat`；主 dex 的 `CoreBridge` 启动时解密到
   `code_cache`（只读、随机文件名）用 `DexClassLoader` 加载，反射调用 `Bootstrap` 的 12 个保持名方法；
   密钥分两段异或藏在壳里（R8 后不直接出现明文 key）。
5. R8 删行号/调试信息；异常统一吞掉不落敏感日志。
6. 资源/资产名短化（`d.dat`、`b.jar`）——不保留语义文件名。
7. 无害诱饵：随机的 2KB 噪声文件、空壳随机数据占位（无任何破坏性“提示词”内容）。
8. 数据层：私有目录随机 5 文件 + AES-GCM + 分片密钥（见上）。
9. 通信：监听 `127.0.0.1` 随机端口、256-bit token 常数时间比较、白名单命令与路径前缀、组件不导出
   （除 Launcher Activity 与系统绑定的无障碍服务）、不开放通用 shell。
10. 运行卫生：release 不打印敏感日志；后端进程用随机 nice-name；临时 work 副本用完即删。

> 说明：壳与混淆只对抗静态特征/顺手机器分析，不防动态调试或 root 级提取；没有写任何破坏分析方环境的提示词。

### 权限

`INTERNET`（本机回环/无线调试）、`ACCESS_NETWORK_STATE`/`ACCESS_WIFI_STATE`、
`POST_NOTIFICATIONS`（配对输码通知/状态）、`RECEIVE_BOOT_COMPLETED`、`FOREGROUND_SERVICE(_SPECIAL_USE)`、
`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`、`WRITE_SECURE_SETTINGS`（由首次 adb shell `pm grant` 授予，用于开机自动开无线调试）。
无障碍服务只在 `com.netease.party` 窗口出现时触发检查，不读取屏幕内容。

### 构建

依赖：JDK 21、Android build-tools（aapt2/zipalign/apksigner）、Android SDK `android.jar`（API 35 实测）、
R8 9.x（`R8_JAR`，本机放 `D:/工作区/.build-tools/r8-9.6.3.jar`）、签名 keystore（默认 `module/eggy120.jks`，不入库）。
可选私有词表 `tools/.words.local`（不入库；换机后需重建，不建则用内置通用词）。

```bash
ANDROID_JAR=/path/to/android-35/android.jar R8_JAR=/path/to/r8-9.6.3.jar bash app/build.sh
# 每次执行自动随机 应用包名 + Java 命名空间；产物 app/build/eggy120-helper-<ver>-<pkg>.apk
# 仅开发/测试拦截路径：bash app/build.sh --dev
```

`app/build.sh` 步骤：生成随机命名空间副本 → javac → 拆 `core.jar`/`primary.jar` → 分别 R8 →
`core.dex` 加密成 `assets/d.dat` → 后端 R8 成 `assets/b.jar` → aapt2 打包+资源 →
合入主 dex 与 4 个 ABI 的 `libadb.so` → zipalign → apksigner（同 `module/eggy120.jks` 证书）。

### 已知限制 / 注意

- **每次版本换随机包名 = 全新安装**：需要重新走一次无线调试配对、重新开无障碍/电池优化；游戏目录脚本不受影响。
- 首次无线调试配对必须手动（系统硬性要求，普通 App 无法自行授予 shell）；手机重启后固定 `adb tcpip` 端口会失效，
  需 App 通过 `WRITE_SECURE_SETTINGS` 自动开无线调试 + Wi-Fi 重连（无 Wi-Fi 时需点一次激活）。
- 固定端口模式是明文 TCP ADB（经典 `adb tcpip`），监听所有网卡；在公共 Wi-Fi 建议在设置里关闭「自动切固定端口」。
- 反向还原（重装重建备份）与 `adb tcpip` 切换路径尚未在真机全量实测（等手机接入后验证）。
- LSPosed 模块仍按原包名 `com.whale.eggy120` 发布；App 的随机包名与它互不影响。
- 不包含任何网文原文；词表使用通用二次元/普通词/拼音，可在本地 `.words.local` 自行替换。

## 目录

```
module/                     LSPosed 模块（Xposed 入口 + 共享补丁引擎 + 守卫）
app/                        免 root 伴侣 App
  src/                      主 dex：MainActivity/服务/Receiver/CoreBridge(壳加载器)/PairingContext(JNI)
  core-src/                 加密 core.dex：补丁引擎、Locker、Guard、Activation、ADB 客户端
  backend/                  app_process 常驻后端（b.jar）
  jniLibs/<abi>/libadb.so   来自 Shizuku (Apache-2.0) 的 SPAKE2 配对库
  core.pro / primary.pro    R8 规则（构建期替换包名）
  AndroidManifest.xml       package 占位 __PACKAGE__，构建期替换
  build.sh                  构建脚本（见上）
tools/CryptTool.java        core.dex 加解密工具（构建期）
tools/.words.local          私有词表（gitignore）
DISCLAIMER.md / LICENSE / THIRD_PARTY_NOTICES.md
```

## 第三方与许可

- 本仓库自有代码许可见 [LICENSE](LICENSE)（仅限个人学习研究，禁止商用/外挂）。
- `libadb.so` 与 ADB TLS/配对协议实现思路来自 [Shizuku](https://github.com/RikkaApps/Shizuku)（Apache-2.0），
  `AdbKey/AdbClient/AdbPairingClient/AdbMdns/PairingContext` 为 Java 移植/改写；详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
- 仅参考设计、不取代码的项目：LADB（GPLv3）、悟空 Wukong（许可证未声明）。构建期工具 R8 仅用于构建，不随 APK 分发。
