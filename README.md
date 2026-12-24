# eggy120 — 蛋仔派对 120 帧补丁（LSPosed 模块）

> # ⚠️ 免责声明 / DISCLAIMER（使用前必读，全文见 [DISCLAIMER.md](DISCLAIMER.md)）
>
> **本项目仅供个人学习、技术研究、交流与教育目的使用。**
>
> - **无官方关联**：本项目与《蛋仔派对》、网易公司及任何官方团队**没有任何关系**，未获任何授权、认可或支持。
> - **可能违反用户协议**：修改游戏客户端文件、使用 root / LSPosed / Xposed 等框架修改游戏行为，**可能违反游戏用户协议与服务条款**，游戏方有权采取包括**限制匹配、临时封禁、永久封禁账号**在内的措施。**由此产生的一切后果由使用者本人承担。**
> - **按「现状」提供（AS IS）**：作者**不作任何明示或默示的担保**，不保证补丁正确、可用、安全、不损坏数据/设备/账号，也不保证随游戏更新持续适配。
> - **责任限制**：任何因使用或无法使用本项目导致的直接、间接、偶然、后果性损失（账号封禁、虚拟财产损失、设备损坏、数据丢失等），作者**概不负责**——即使已被告知此类损害的可能性。
> - **禁止商用**：禁止将本项目用于任何商业用途、盈利活动、代练、工作室、售卖、付费分发；禁止用于制作外挂/作弊/破坏公平性的工具或绕过任何安全机制。
> - **合规自担**：请自行确认所在国家或地区的法律法规与游戏协议，若相关行为被当地法律禁止，请勿使用。
> - **隐私**：模块不联网、不收集、不上传任何数据，只读写游戏自身外置目录下的 `script.npk` 与两个小缓存文件。
> - **未成年人**：不得使用；如使用，一切后果由其监护人承担。
> - **转载/再分发必须完整保留 [DISCLAIMER.md](DISCLAIMER.md) 与本段声明**；权利方如认为侵权请告知，将第一时间（通常 24 小时内）移除。
>
> **下载、安装、使用、复制、修改或分发本项目的任何文件，即视为你已完整阅读、理解并不可撤销地同意本免责声明的全部条款。如果你不同意其中任何一条（哪怕只是一句），请立刻停止使用并删除全部副本。**

给《蛋仔派对》安卓版解锁 120 帧设置项并真正生效的小工具，做成 **LSPosed 模块**：
游戏每次启动、在读取脚本包之前，优先尝试纯 Hook（运行时内存修改，不动文件），
实测 Java 层没有可钩的目标，**自动回退**为给 `script.npk` 打字节码补丁。
网易只要不删掉脚本里的 120 帧逻辑，游戏热更/版本更新后补丁会**自动重新适配**，不需要人工再改。

任何操作之前都会先看游戏自己的运行日志（`NeoX/log.txt`）判断是否正在走资源更新流程：
**正在更新就不碰脚本文件，等更新流程结束后再宽限 5 秒才注入**；并且更新前会先把我们改过的条目
还原成原版（否则更新收尾 `NpkPostStage` 校验本地 npk 条目 md5 会失败，报「更新游戏资源失败」）。

> 仅供学习研究使用。修改游戏文件可能违反用户协议，风险自负。

## 它改了什么

《蛋仔派对》的脚本是 NeoX 自研的魔改 Python 2.7 字节码（3 字节指令），打包在
`/sdcard/Android/data/com.netease.party/files/NeoX/Documents/script.npk` 里（每一条目 = ROTOR 加密 + zlib + 字节反转）。
模块**不改 NPK 索引、不改条目长度**，把其中两个脚本（按内容特征自动定位，不依赖固定条目号）改 5 处（4 个位置 + 选项表补一项）：

| 位置 | 原逻辑 | 补丁后 |
|---|---|---|
| `RenderManager.__init__` | `self._high_fps_120 = False` | `= True` |
| `RenderManager` 类属性 | `ALLOW_120_NON_PC = False` | `= True` |
| `RenderManager._refresh_fps_set` | 两处 `if Globals.frame_rate != -1 and not force: return` 早退（初始化调用时 force 不为真，120 分支根本走不到） | 两处 `return None` 都改成不早退（`8e` → `a1`；旧 59MB 包只有低帧块一处，新 60.5MB 包把高帧块那处也改成了 return，两处都要改才和旧版生效形态一致） |
| 设置项 `FPS_MODE` 的选项表（`GameSettingHelper` 模块顶层） | 只有两项：`(0, 节能)`、`(1, 高)` | 在「高」前面插入 `(1, 高)`，变成三项：`(2, 120帧)`、`(1, 高)`、`(0, 节能)`；并把 `BUILD_TUPLE 2` 改成 `BUILD_TUPLE 3` |

改完之后设置面板里的「帧率」会变成 **120帧 / 高 / 节能** 三项，选中 120 即
`RenderManager` 走 120 分支：`get_phone_high_fps_limit()` 返回 120、
`game3d.set_vsync(False)` + `set_frame_limit(False)` 解开引擎帧率限制。
（`FpsModeType.VALID_TYPES` 在 `GameSetting.py` 里本来就包含 `FPS_120 = 2`，
`exec_setting_high_fps_mode` 也按 `VALID_TYPES` 放行，缺的只是 UI 选项表这一项。）

（字节码里 `_high_fps_120` 原本没有任何地方会置 True —— 这是 PC 端/云控才走的分支。
`True` 的索引、函数边界、常量表都在运行时从 pyc 里解析出来，所以不写死偏移。）

## 更新守卫（避免「更新游戏资源失败」）

改过的 `script.npk` 如果一直留着，游戏走资源更新时收尾的 `NpkPostStage` 会校验本地 npk 条目的 md5，
对不上就报「更新游戏资源失败」（`_write_npk_item error md5 not same ...`）。所以模块在**任何操作之前**
都先看游戏自己的运行日志 `NeoX/log.txt`，再决定要不要动手：

- 读日志尾部 32KB，找**最后一条更新阶段的状态行**。更新阶段名：
  `PPKPrepareStage / PPKPatchStage / PPKPostStage / NpkPrepareStage / NpkPatchStage / NpkPostStage /
  DiffNpkPrepareStage / DiffNPKPatchStage / SmallPatchStage`。
  - 状态是 `enter / jump_next / goto_stage` → **更新进行中**；
  - 状态是 `exit` → 该阶段已结束；窗口里根本没有这些阶段 → 不在更新。
- 判定在更新中时：
  1. 若当前 `script.npk` 正是我们打的补丁版（缓存命中），先把被改的两个条目按 `.eggy120_orig`
     备份**原地还原**（条目级备份，只 76KB；文件大小/偏移/权限/其它字节都不变）；
  2. 等更新结束：每 2 秒轮询一次日志，更新流程结束后**再宽限 5 秒**（期间又开始更新就继续等），
     确认彻底结束了才注入补丁。
- 启动时就在更新：不能在进程早期阻塞游戏（会把更新流程卡死），改为起后台线程 defer，等结束 +5 秒再注入。
- 注入成功后写 `.eggy120_cache`（`v3 <lastModified> <length>`），之后启动直接跳过；
  守卫每 20 秒看一次：日志显示更新 → 同上等结束后再注入；文件戳变了（热更换了新包）→ 等 1.2 秒写稳后重打；
  4 个补丁点全找不到 → 自刎归天（不写任何东西，守卫线程退出）。
- 补丁是幂等的：对已打过的包重跑一次是零改动（不会反复重写、也不会污染 `.eggy120_orig` 备份）。

真机实测时间线（模拟热更 / 模拟更新中启动）：

```
18:22:06  用原版 script.npk 覆盖（模拟热更换包）
18:22:14  guard: script.npk changed -> repatch
18:22:17  guard: changed=true ... foundPoints=4 note=setting: 3 options   （自动重打）

18:22:56  启动，日志尾部为 NpkPostStage enter（模拟更新中）
          startup: update pipeline active -> defer injection (wait finish +5s)
          hold: restored original entries before update, ok=true          （还原回原版，sha1 一致）
18:23:07  日志回到常规启动阶段 → deferred: update finished +5s grace -> inject
18:23:12  deferred: changed=true ... foundPoints=4 note=setting: 3 options（注入完成）
```

## 目录

```
module/                     LSPosed 模块（源码 + 构建脚本）
  src/com/whale/eggy120/
    XposedEntry.java        LSPosed 入口：Hook 探测 → 日志判断更新（等结束+5s）→ 补丁/还原备份 → 20 秒守卫
    HookBridge.java         纯 Hook 探测：Java 层有没有可钩的帧率/设置逻辑（当前版本没有，见下文）
    NpkPatcher.java         补丁引擎：NPK 解析/写入、pyc 定位、5 处补丁、三项选项表插入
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
4. 重新打开游戏。第一次启动模块会在进程早期同步重写 `script.npk`（约 3~5 秒，之后有缓存不再重复），
   进游戏后到 设置 → 界面 → 帧率，应能看到「120帧 / 高 / 节能」三项。
   同目录会多两个小文件：`.eggy120_cache`（状态戳）与 `.eggy120_orig`（被改条目的原字节备份，76KB）。
   旧版本模块打过两项表的包不用还原，新版会自动做「补第三项」迁移（缓存带版本号，旧缓存自动失效）。
5. 游戏热更后 `script.npk` 变了（lastModified/大小变化），下次启动模块会自动重新打补丁；
   如果网易把 120 帧相关逻辑删掉/大改，模块会在 LSPosed 日志里打 `eggy120 patch: ... note=...` 并跳过（不会把游戏改坏）。

日志查看：`logcat` 里 tag `LSPosed-Bridge`，或 `/data/adb/lspd/log/` 下搜索 `eggy120`。

### 有效果的前提

- 屏幕当前刷新率得能到 120Hz。部分 ColorOS/OxygenOS 版本会按应用锁刷新率
  （`/my_product/etc/refresh_rate_config.xml` 的 rateId 表），需要把系统刷新率切到 120Hz 模式 /
  或在 ColorOS 的“屏幕刷新率”里把这个应用设为高刷 / 开兼容模式。与本模块无关。
- 模块只对手机版 `script.npk` 生效；PC 版不适用。

## 关于「纯 Hook 优先，失败回退脚本补丁」

模块入口 `XposedEntry.handleLoadPackage` 先调 `HookBridge.attempt(classLoader)` 尝试纯 Hook
（运行时内存修改，不落盘），成功就直接返回；失败才调 `NpkPatcher` 改脚本。实际运行日志：

```
eggy120 hook attempt: hooked=false detail=no java-level game class in app dex (logic is native NeoX python vm)
eggy120 patch: changed=true ... renderOk=true settingOk=true note=setting: 3 options cost=2928ms
```

纯 Hook 不成立的原因（已实测）：

- 蛋仔 APK 的 17 个 dex 全是渠道 SDK（支付/广告/推送/统计）、壳类和 `R` 资源类，
  **没有任何游戏逻辑类**；全 dex 字符串扫描也没有 `fps` / `frameRate` / `setFrameLimit` 之类的 JNI 桥。
- 游戏设置与渲染逻辑全在 `libclient.so`（约 148MB）里的 NeoX 魔改 Python 虚拟机上执行，
  脚本是 `script.npk` 里的 pyc。Xposed 的 Java 方法钩子只能钩 Java 方法，够不到 Python 层。
- 理论上唯一能"钩"到引擎的层级是 native inline hook（要 NDK 写 so 去钩 libclient 内部函数），
  风险与维护成本远高于改脚本字节码，因此不做。
- `HookBridge` 保留了一次真实探测：若未来版本把帧率逻辑搬到 Java 层、出现带
  `fps / frameRate / highFps` 之类命名的类或方法，探测会发现并提示，届时再实现对应 hook。

## 补丁点的牢固性（网易删这些代码会牵扯什么）

全包 11038 个脚本条目按符号扫描的结果：

| 符号 | 出现范围 | 说明 |
|---|---|---|
| `_high_fps_120` | 仅 `RenderManager.py`（1674） | `__init__` 里初始化；`set_high_fps_enable`、`get_phone_high_fps_limit`、`_refresh_fps_set` 三个方法都读它；`ALLOW_120_NON_PC` 的降级判断也依赖它 |
| `ALLOW_120_NON_PC` | 仅 `RenderManager.py` | 类属性，和 `client_consts.PC_VERSION` 成对出现在 `set_high_fps_enable` 的降级条件里（PC/非 PC 共用一份代码） |
| `_refresh_fps_set` | 仅 `RenderManager.py` | 函数内有两处完全相同的 `frame_rate != -1 and not force: return` 早退（高帧块 / 默认块各一处）；旧包只有默认块是 `return`（高帧块那处原本不 return），新包把两处都写成了 `return`——两处都改成不早退才和旧版生效形态一致；`Globals.frame_rate` 是跨模块全局状态 |
| `get_phone_high_fps_limit` | 4 个文件（1674、SettingUtils、CloudHallCityCustomUIComp、CommonWatermarkPanel） | 除渲染外被设置页显示判断、云大厅、水印等引用 |
| `FPS_MODE` | 7 个文件（HttpsMicroServiceMgr、SettingUtils、MainBattleSettingPanel、EditorProfileAnchoringPanel、GameSettingHelper、GameSetting 等） | 配置 key，设置页、战斗页、相机/录制、云端服务都用 |
| `FpsModeType.VALID_TYPES` | `GameSetting.py`（8347） | 本来就是 `(LOW, HIGH, FPS_120)` 三项，`exec_setting_high_fps_mode` 按它放行——手机版从数据层到 `RenderManager` 的 120 链路本来就是通的，缺的只是 UI 选项表 |

结论：P1/P2/P3 都在 `RenderManager` 同一个类里，和 PC 端 120 逻辑共用代码，删改会动到
`__init__ → set_high_fps_enable → _refresh_fps_set → get_phone_high_fps_limit` 整条链、
以及 PC 版的 `PC_VERSION` 分支，属于牵一发动全身；UI 选项表那一处最独立，但改它要动
`GameSettingHelper` 里 3 万字节日志式的内联常量构造，而且删了「高」也属于 UI 回归，
预计网易不会为这点事重排设置表。整体上这套补丁点算"牢固"：只要 120 帧枚举和
`RenderManager` 分支还在，模块的按结构定位就能继续适配。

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

- **再次提醒：本项目仅供学习研究使用（详见 [DISCLAIMER.md](DISCLAIMER.md)）。修改客户端文件、root、LSPosed 等均可能违反游戏用户协议并带来账号封禁风险，一切后果自负；作者不作任何担保、不承担任何责任，且与网易公司无任何关联。禁止任何商业用途；转载须保留免责声明全文。**
- NPK 索引解密（mode3）与 ROTOR 算法参考了 [NeoXtractor](https://github.com/NeoXtractor/NeoXtractor) 的思路。
- 补丁只改脚本字节码，不 hook 任何游戏 Java 方法，也不在游戏里加载第三方 so；
  唯一的运行时 hook 是 LSPosed 入口本身。
- 条目重压缩后长度必须 ≤ 原条目长度（索引不能动而索引区我们没有加密实现）；
  极端情况下会清空该 pyc 根对象的 lnotab（只影响报错行号，不影响执行）来腾出空间。
