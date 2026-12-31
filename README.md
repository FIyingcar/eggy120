# egg120 — 蛋仔派对 120 帧补丁（LSPosed 模块 + 免 root 伴侣 App）

> # ⚠️ 免责声明 / DISCLAIMER（使用前必读，全文见 [DISCLAIMER.md](DISCLAIMER.md)）
>
> - **仅供个人学习、技术研究、交流与教育使用**，与《蛋仔派对》/ 网易公司**无任何关联、未获任何授权**。
> - 修改客户端可能违反游戏用户协议，存在**风控、限流、临时或永久封禁账号**的风险；**一切后果由使用者自行承担**。
> - 按「现状」提供（AS IS），不保证可用、不被检测、不损坏数据或持续适配更新；**作者概不负责**。
> - **禁止商用、禁止外挂/作弊用途**；转载/再分发必须完整保留 [DISCLAIMER.md](DISCLAIMER.md) 与 [LICENSE](LICENSE)。
> - 使用本项目的任何文件即视为已阅读并同意全部条款；不同意请立刻删除。
>
> 本项目**不记录、不上传任何数据**；脚本补丁只读写游戏自身外置目录下的 `script.npk`。

## 下载

只在本仓库的 [GitHub Releases](https://github.com/FIyingcar/eggy120/releases) 分发 APK，不走网盘、群文件等任何第三方渠道：

| Release | 文件 | 说明 |
|---|---|---|
| [`app-v1.4.4`](https://github.com/FIyingcar/eggy120/releases/tag/app-v1.4.4)（最新） | `egg120-1.4.4-com.lanternember.lantern.apk` | **随机包名正式版**，推荐直接用这个（与 v1.3 同包名，可直接覆盖升级） |
| 同上 | `egg120-1.4.4-default.apk` | **默认包名引导版**：包内已带随机版 APK 与签名私钥，安装打开后弹窗一键装随机版（适合不想自己找文件的人；能直接下随机版就不必用它） |

> v1.3 新增 App 内「性能调优」面板；v1.4/1.4.1 补上 LSPosed 通道调优、更新/备份安全修复与闪退修复；v1.4.2 修 LSPosed 通道启动卡顿与调优改参弹 Toast；v1.4.3/1.4.4 修调优改参并发互踩与连点排队（见下节）。`app-v1.2` 保留为更早版本。

每个 Release 都附文件 SHA-256。仓库 `main` 只放源码，`dist/` 是本地构建目录、不入库。

## 形态

本项目做两件事，核心是同一套纯 Java 补丁引擎：

| 形态 | 适合谁 | 说明 |
|---|---|---|
| `module/` **LSPosed 模块** | 已 root（LSPosed/Zygisk） | 游戏进程启动早期同步给 `script.npk` 打补丁，带日志感知的更新守卫 |
| `app/` **免 root 伴侣 App**（同时是 LSPosed 模块） | 不 root / 已 root 都能用 | 通过外部 **Shizuku 授权**（shell/root）→ 拉起常驻后端 → 改脚本；同一个 APK 也可作为 **LSPosed 模块** 在游戏进程内直接打补丁（双通道并存，幂等） |

> 两种形态共用 `module/src/com/whale/eggy120/` 的补丁引擎（`Tables/Rotor/Mode3/Marshal/NpkPatcher`），
> 同时启用也安全（幂等）。更新日志见 [Releases](https://github.com/FIyingcar/eggy120/releases)，源码以 `main` 为准。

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

## 性能调优（App 内可调）

App 首页的「性能调优」卡片可以在手机上直接改渲染与剔除参数（上下滑动可见全部 14 项）。
点一项循环切换取值；已开启补丁（`en=1`）时改动会立刻触发一次「还原原版 → 按新参数重打」（约 10 秒，期间不要启动游戏）。
参数存在 `.s` 的 `p.*` 键里，改动后缓存键变化会自动失效重打；**默认值全部等于游戏原版行为**，想恢复原样把每项切回默认即可。

| 项 | 键 | 可选值（默认在前） | 作用位置与含义 |
|---|---|---|---|
| HDR / 10-bit 渲染 | `p.hdr` | `1` / `0` | `apply_u5_hdr_config` 引擎版本门槛 20230712；`0` 改 99999999 强制 8-bit |
| 抗锯齿 MSAA | `p.msaa` | `-1` / `0` / `2` / `4` | `get_msaa_num` 开头覆盖成直接返回常量；`-1` 不接管 |
| VSM 软阴影 | `p.vsm` | `1` / `0` | `is_global_vsm_enable` 内存门槛 3500MB；`0` 改 99999999 恒不满足 → 关 VSM |
| 阴影级联距离 % | `p.sd` | `50/75/100/125/150` | `apply_u5_csm_config` 的 8/25/80/200 米按此倍率缩放（远距离可见性关键项） |
| 阴影淡出距离 % | `p.sf` | `50/75/100/125/150` | `apply_u5_csm_config` 的 10/20 米按此倍率缩放 |
| 贴图最小 LOD | `p.tl` | `-1` / `0` / `1` / `2` / `3` | `get_render_quality_min_lod` 开头覆盖成直接返回常量；`-1` 不接管 |
| 贴图流控预算 | `p.tb` | `1` / `0` | `_set_texture_budget` 开头强制 `return None`（关闭预算限制） |
| 模型剔除阈值 % | `p.cm` | `60/80/100/120/150` | `get_model_culling_param` 三组元组（0.003/0.005/30/200、0.009/0.01/30/50、0/0/30/50）按倍率绝对写入 |
| 特效剔除阈值 % | `p.cs` | `60/80/100/120/150` | `get_sfx_culling_param` 的 `(0,50,50)` 与 50 按倍率绝对写入 |
| 单位 LOD 距离 % | `p.lu` | `60/80/100/120/150` | `_update_visual_unit_lod_dist` 的 12 个距离常量（100/150/300/80/120/250/500/1000/50/200/400/60）按倍率缩放 |
| 骨骼 LOD 距离 % | `p.ls` | `60/80/100/120/150` | `_update_skeleton_distances` 的 6 个距离常量（100/50/25/80/20/120）按倍率缩放 |
| 隐藏角色特效 | `p.hr` | `0` / `1` | `need_hide_role_sfx` 开头改为 `LOAD_CONST True; RETURN_VALUE`（`1` 时隐藏角色身上的特效） |
| 特效瞬态缓冲 | `p.tr` | `1` / `0` | `open_sfx_transient_buffer` 开头强制 `return None` |
| 特效刷新距离 % | `p.st` | `50/75/100/125/150` | `_update_visual_unit_lod_dist` 末尾的 20/40 按倍率缩放 |

实现要点：全部是「原地改常量 / 覆盖函数头 3 字节」，发生在 `NpkPatcher.applyTune`（在 `patchRender` 成功之后执行，
`unpatchRender` 会按默认参数把调优一起还原）。改常量用 `Marshal` 记录的常量子对象在 pyc 缓冲区里的偏移；
调优后 deflate 变长超过原槽位时，`encodeWithTrim` 的第三级回退会把所有 code object 的 lnotab 清零腾空间（不改变执行逻辑）。
`GuardEngine.reapply(ctx)` 负责还原 → 清缓存戳 → 按 `.s` 里新参数重打，是本 App 内调优立即生效的入口。

### v1.4 / v1.4.1：调优完善 + 更新安全 + 加固

- **LSPosed 通道也吃调优参数**：回环查询（`127.0.0.1:47321`）回复从 `e=1` 扩成两行 `e=1` + `t=14个整数`（同 `Tune.key()`），
  `LsposedHook` 每次 apply 都按 `t=` 设 `NpkPatcher.tune`，并每轮守卫比对调优串——App 里改了调优，LSPosed 通道也会自动重打。
- **缓存戳从 SharedPreferences 挪进 `.s`（`cs` 键）**：本机 SP 不落盘，之前每次 App 重启缓存都 miss，更新期间还会每 20 秒把脚本写回一遍；
  现在持久化生效，同一文件戳不会反复复制/重写。更新中新增 `us` 键：同一个文件戳只检查/还原一次。
- **备份加「补丁后字节」校验（v2 格式）**：`patchFile` 的备份记录带上替换后的 `enc` 字节；还原前先比对当前文件 offset 处字节是否等于该
  `patched`，跨版本（游戏更新换了新脚本）或旧格式备份一律不用——旧版曾可能拿上一版备份按偏移写进新文件。
  首次从「已是补丁形态但没有备份」的文件开始时（换包/残留），先 `unpatch` 还原成原版再正常打，保证备份里存的是原版条目。
- **更新中不再乱写**：`looksPatched` 为假（原版/更新后的新原版）时还原函数直接返回、不写文件。
- **`.s` 防丢加固**：每次写入同时写镜像 `.t`；`.s` 丢失/为空/读异常时自动从镜像恢复；原子替换改成 renameTo 失败走 NIO `move(REPLACE_EXISTING)`，
  不再「先 delete 再 rename」；读失败时 `put/remove` 直接放弃，不会用空表把 `.s` 覆盖成只剩一个键。
- **修闪退（RejectedExecutionException）**：`MainActivity` 点「开始补丁/停止补丁/授权并启动」后若立刻返回/切走，Activity 销毁时 `exec.shutdownNow()`，
  后台任务完成后的回调仍调 `refresh() → exec.execute()` 直接把主线程崩掉。现在统一走 `runTask()`（吞 Rejected）与 `uiPost()`
  （`isFinishing()/isDestroyed()` 时丢弃回调），ticker 也加销毁判断；`onDestroy` 里把 `tvShizuku` 置空。
- 版本 1.4（versionCode 5）→ 1.4.1（versionCode 6），默认引导版与随机版证书指纹不变（`ca342147…`），随机版保持 `com.lanternember.lantern` 可覆盖升级。

### v1.4.2：LSPosed 通道不再阻塞游戏启动 + 调优改参静默

- **LSPosed 通道异步化**：入口原在游戏 `Application.onCreate` 主线程里同步查开关 + `apply`（整包解析 75MB 脚本，必要时还要就地改写），
  启动会被卡住数秒（实测一次启动日志停滞 1 分半并伴随游戏 Crash Hunter 事件）。现在 hook 回调只起后台线程 `e120boot`，
  主线程立刻返回；后台通常 1~3 秒完成，仍赶在游戏读取脚本前。
- **快路径（`c=` 行）**：回环回复追加 `c=<App 的缓存戳>`；脚本文件戳与调优串和 App 的 `cs` 戳一致时，LSPosed 通道直接跳过整包解析进守卫
  （实测 `state=1 → fastpath` 约 40ms）。仍保留原有整包校验/重打作为慢路径兜底。
- **调优改参不再弹 Toast**：点某项切换后自动重打静默完成（界面数值立即更新），只有重打异常才提示一次。
- 版本 1.4.2（versionCode 7），包名/签名不变，可直接覆盖升级。

### v1.4.3 / v1.4.4：修调优重打并发互踩 + 连点跳过

- **问题**：调优改参触发的重打（`reapply`，原本 `synchronized` 在 Class 上）与后台守卫（`tick`，同步在 `LOCK` 上）用的是两把不同的锁，
  用户连续点调优时多个重打排队，后台 tick 插入并发进入 `doTick`，双方都会改 static `NpkPatcher.tune`
  → 打出来的是默认调优的脚本，但缓存戳 `cs` 却记成新参数（表面"已生效"，实际文件是全默认）。
- **修复**：`reapply()` 与 `forceRestore()` 改为和 `tick()` 共用同一把 `LOCK`，重打从始至终串行，`tune` 不会被别的线程改动。
- **连点跳过**：连点调优时多个 `reapply` 会排队，后续请求在锁内发现脚本已按当前参数打好（缓存戳一致）就直接 `OK_CACHED` 返回，不再每下都还原重打一遍。
- 版本 1.4.3（versionCode 8）是并发修复；1.4.4（versionCode 9）加上连点跳过。包名/签名不变，可直接覆盖升级。

## LSPosed 模块

> 新版本起 **LSPosed 入口已并入伴侣 App**，且只走**经典（legacy）模块身份**：
> manifest 里带 `xposedmodule` / `xposedminversion` meta-data，APK 里放 `assets/xposed_init` 指向入口类。
> **不要再写 `META-INF/xposed/*`**（`java_init.list` / `scope.list` / `module.prop`）：LSPosed 2.x 见到它会把模块当
> modern libxposed API 102 模块去加载入口，而本模块入口是经典 `IXposedHookLoadPackage`，结果是静默不加载、日志一行都没有。
> 模块 id 就是 App 的随机包名；在 LSPosed 管理器里启用「egg120」并把作用域勾上「蛋仔派对」即可。
> `module/` 保留作共享补丁引擎源与旧独立模块（legacy，不再随 App 升级；新用户不用管它）。

### 旧独立模块（module/，legacy）

- 位置：`module/`，产物 `module/build/eggy120.apk`（模块 id `com.whale.eggy120`，不随 App 随机包名）。
- 新功能只在伴侣 App（`app/`）里迭代；`module/` 仅供已装旧模块的人与作为共享补丁引擎源码。
- 启动早期（`handleLoadPackage`）同步打补丁并缓存 `.eggy120_cache`，备份被改条目原始字节到 `.eggy120_orig`。
- 守卫：**任何操作前先读 `NeoX/log.txt`**；检测到资源更新阶段（`*Stage - INFO - enter/jump_next/goto_stage`）→
  先把补丁版还原成原版，等更新结束后**再宽限 5 秒**才注入；热更换包 20 秒轮询发现后自动重打；
  4 个补丁点全丢 → 停止且不写任何东西；已打补丁文件重跑零改动（幂等）。
- 构建：`bash module/build.sh`（详见脚本内环境变量）。

## 免 root 伴侣 App

### 它怎么免 root 拿到权限

1. **外部授权（Shizuku）**：App 通过 [Shizuku](https://github.com/RikkaApps/Shizuku) 官方 API（`dev.rikka.shizuku:api/provider`，MIT）向用户申请授权。
   Shizuku 服务以 shell（uid 2000）或 root（uid 0）身份运行，用户在 Shizuku 弹窗点「允许」后，本 App 即可借它的权限执行 shell 命令。
   不内置 ADB、不做无线调试配对、不需要电脑。
2. **shell 后端**：授权后把 `assets/b.jar` 里的后端用 `app_process` 拉起（uid 随 Shizuku 服务），
   监听 `127.0.0.1` 随机端口，256-bit 随机 token，只提供白名单文件操作（`STAT/TAIL/COPY/RM`，路径限定在游戏目录与本 App 外部 files 目录），
   不开放通用 shell；后端只做文件操作服务，不常驻看门狗、不拉起界面。
3. **保活**：授权后经 Shizuku shell 执行 `dumpsys deviceidle whitelist`、`cmd appops set ... RUN_ANY_IN_BACKGROUND allow`、
   `am set-standby-bucket active`、`pm grant WRITE_SECURE_SETTINGS` 等。
4. **开机自启 / 保活**：无障碍服务为主（开机自动绑定 + 进入游戏时触发检查），`BOOT_COMPLETED` + 前台服务为辅；
   后端掉线时守卫线程会自动经 Shizuku 重新部署拉起（若 Shizuku 授权仍在）。
5. **主动请求权限**：进入界面时自动请求通知权限（Android 13+）与 Shizuku 授权；激活成功后若未忽略电池优化，弹系统「忽略电池优化」请求；无障碍给跳转引导。
6. **电脑脚本启动** 已废弃（不需要了）。

### 启动链路（与 LSPosed 版相同的守卫）

- 界面按钮：「开始补丁」= 打开补丁开关 + 起前台服务与守卫线程 + 立刻打一次补丁（后端被停过会先自动重新部署）；
  「停止补丁」= 关开关 + 守卫退出 + 立刻还原原版 + 停掉 Shizuku 后端进程 + 停前台服务（通知一并消失）；开补丁后一直守着，直到用户点停止。
- 状态卡每 1.5 秒自动刷新（页面可见时），「LSPosed 最近触发」按时间实时更新；状态卡下方有说明：Shizuku 或 LSPosed 任一授权成功即可用，Shizuku 需额外权限（详见「权限与保活(lsposed用户不必要授权)」）。
- 守卫线程 20 秒一轮；游戏窗口出现（无障碍事件）立刻唤醒；读游戏 `log.txt` 判断更新中；
  更新中且当前文件是我们的补丁版 → 用备份还原原版；更新结束 +5 秒宽限再注入。
- 打补丁流程：`COPY` 脚本到 App 外部工作副本 → `NpkPatcher.patchFileSafe` → 把被改条目的原始字节
  加密写进私有目录 5 个随机文件 → 写回 `script.npk`（不落额外临时文件）→ 记戳缓存（戳命中不再搬运 60MB）。
- 重装/清数据后**没有备份但脚本已是补丁版**：从补丁形态反向还原出原版副本，重建备份后再缓存戳。
- 4 个补丁点全丢 → 停手并通知；4 点不完整 → 不写回。

### 保活（划掉最近任务不退出，且**不弹界面**）

- `GuardService` 是前台服务（常驻通知「egg120 守护中」）+ `START_STICKY` + `stopWithTask="false"`；
  `onStartCommand` 读 `.s` 的 `en` 判断（不再用 SharedPreferences —— 本机 SP 不落盘，重启后读出来是 false，服务会立刻自杀）。
- 划掉最近任务：`onTaskRemoved` 里尝试 `startForegroundService` 拉回服务并安排 1 秒后的闹钟兜底；
  被系统回收：`START_STICKY` 重建服务；另加 **AlarmManager 60 秒心跳**（`KeepReceiver`）与 **JobScheduler 15 分钟兜底**（`GuardJobService`）——
  只要 `en=1` 就把前台服务 + 回环端口 + 守卫线程拉回来，**全程不启动任何 Activity、不把界面拉到前台**。
- 复活锚点：无障碍服务（系统绑定后 `onServiceConnected` 里若 `en=1` 也会拉起前台服务）与开机广播 `BootReceiver`。
  系统「自启动」交给无障碍服务当入口，App 界面不再单独放自启动引导。
- Shizuku 后端（`app_process`，b.jar）**只做文件操作服务，不再跑 watchdog、不再用 monkey 拉 App 界面**。
- 用户点「停止补丁」：`en=0` + 取消闹钟/Job + `stopService` → 之后不再复活；系统里「强行停止」也会清掉闹钟和 Job，不会复活。
- 系统设置里只需给「耗电管理 → 允许应用后台行为（不限制后台行为）」；加上「忽略电池优化」与无障碍即可。
- LSPosed 通道的开关查询带 90 秒「上次已知值」粘性：App 短暂失联（被系统冻结/重启中）时沿用上次开关值，不会误判成「关」把补丁还原掉。

### 数据与隐蔽

- **每次构建随机包名**（`com.<词><词>.<词>`，`--random`），每次构建随机 Java 命名空间（manifest 组件类名随之随机）；
  仅图标/应用名固定（「egg120」）。默认（不带参数）构建是**默认包名引导版**（`com.whale.eggy120.helper` + 命名空间 `com.whale.eggy120`），
  内嵌随机包名版本 APK（`assets/r.apk`）与签名 keystore（`assets/k.jks`）；启动检测到自己是默认包名时弹窗提示安装
  「本机构建随机包名版本」以增强防特征：没有「安装未知来源应用」权限就先跳系统授权页，返回后自动用 PackageInstaller 安装内嵌随机版。
- **状态文件** `filesDir/.s`（每行 `k=v`，自研 `Kv`）：补丁开关 `en`、LSPosed 最近触发 `ls`、私有仓 5 文件路径、盐等。
  原因：本机 App 的 `SharedPreferences` 只进内存不落盘（进程一死就回滚），所以全部状态直接读写文件。
- **私有目录加密仓**（`Locker`，`/data/user/0/<pkg>/files/<随机目录>/`）：
  每次安装固定 5 个随机名文件（随机斜杠分层 + 驼峰 + 3 位随机后缀 + 随机扩展名），角色分别是
  加密索引、备份 A、备份 B（镜像）、主密钥碎片 A、主密钥碎片 B（藏在 2KB 噪声里）。
  备份内容 = 被改条目的原始加密字节（约 76KB），AES-256-GCM 加密；主密钥 `K = shareA XOR shareB` 仅运行时重组，
  分角色密钥 `SHA-256(K || role || salt)`；salt 存 `.s`。
- 清「清理备份数据」只删私有备份/工作副本，不影响正在运行的后端。
- 敏感字面量（补丁锚点、路径、密钥、socket、token）不放在主 dex；`core.dex` 明文不出现在 APK 中。
  例外：LSPosed 通道的 `xp` 包副本（补丁引擎 + 包名/路径）必须在主 dex（游戏进程只加载主 dex），这是双通道的固定代价。

### 加固（真壳 + 混淆 + 反重打包 + 反调试）

1. 构建期随机包名 + 随机 Java 命名空间（源码仓库里的 `com.whale.eggy120` 不进成品）；每次构建随机 16 字节 core 密钥。
2. R8 全量瘦身 + 重打包混淆（类/方法/字段名压成 `a/b/c`；core dex 的混淆类放在独立包 `q.*` 避免与主 dex 撞名）；源文件名已抹成 `SourceFile`。
3. 字符串 / 路径 / 协议常量在 `core.dex` 内（加密），主 dex 仅留壳、组件与 Shizuku API 适配层（+ LSPosed xp 包副本）。
4. **真 DEX 加密壳（内存加载）**：`core.dex` 用 AES-128-GCM 加密成 `assets/d.dat`；密钥 = `K1^K2^K3^签名证书SHA-256前16字节`
   （K1/K2/K3 每次构建随机生成、构建脚本注入；签名指纹也参与派生）。主 dex 的 `CoreBridge` 启动时校验签名 + 反调试，
   通过后解密并在 **`InMemoryDexClassLoader` 内存里加载**（不写 `code_cache`，无磁盘明文），失败才回退旧的临时文件 `DexClassLoader`。
5. **防二次打包**：运行时取自身签名证书 SHA-256 与构建期注入的期望值比对，不一致就不加载 core（功能静默失效）。
6. **重度反调试/反注入**：JDWP（`Debug.isDebuggerConnected`/`waitingForDebugger`）、`TracerPid`、`/proc/self/maps` 扫
   `frida`/`gadget`/`linjector`/`substrate`/`xposedbridge`/`gum-js`/`re.frida`/`dobby`/`libedxp`/`edxposed`/`yahfa`/`sandhook`/`epic.hook`、
   `/proc/self/task/*/comm` 扫 `gum-js-loop`/`pool-frida`/`gmain`/`frida`、`127.0.0.1:27042/27043`（frida 默认端口）探测；
   命中就不加载 core。加载后**每次调用**还会复核 JDWP + TracerPid + 签名，中途被附加调试器/重签也会立刻停摆。
7. R8 会保留行号（用于栈回溯），但源文件名已隐藏；异常统一吞掉不落敏感日志（`CoreBridge` 已去掉调试 tag 日志）。
8. 资源/资产名短化（`d.dat`、`b.jar`）——不保留语义文件名；导出组件只留 Launcher Activity 与系统绑定的无障碍服务（原 `EggProvider` 已删）。
9. 数据层：私有目录随机 5 文件 + AES-256-GCM + 分片密钥（见上）；通信：后端 `127.0.0.1` 随机端口、256-bit token 常数时间比较、白名单命令与路径前缀。
10. 运行卫生：release 不打印敏感日志；后端进程用随机 nice-name；临时 work 副本用完即删；LSPosed 通道无痕（不写 `.eggy120_*`）。

> 说明：以上对抗静态特征/顺手分析/重打包与常规调试器；root 级内存 dump 仍可提取，没有写任何破坏分析方环境的提示词。

### 权限

`INTERNET`（本机回环：回环查询端口与后端随机端口）、`POST_NOTIFICATIONS`（状态通知）、`RECEIVE_BOOT_COMPLETED`、`FOREGROUND_SERVICE(_SPECIAL_USE)`、
`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`、`WRITE_SECURE_SETTINGS`（经 Shizuku 给自己授）、
`moe.shizuku.manager.permission.API_V23`（Shizuku 客户端标识）。
无障碍服务 label「egg120自启动」，只在 `com.netease.party` 窗口出现时触发检查，不读取屏幕内容。

### 构建

依赖：JDK 21、Android build-tools（aapt2/zipalign/apksigner）、Android SDK `android.jar`（API 35 实测）、
R8 9.x（`R8_JAR`，本机放 `D:/工作区/.build-tools/r8-9.6.3.jar`）、
Shizuku API jar（`SHIZUKU_JAR`，本机 `D:/工作区/.build-tools/shizuku-13.1.5.jar`：由 `dev.rikka.shizuku:api/provider/aidl/shared` 13.1.5 四个 aar 的 `classes.jar` 合并而成）、
签名 keystore（默认 `module/eggy120.jks`，仓库不入库；仅默认包引导版按设计把 `k.jks` 打进其 `assets/`，供安装后转出随机版）。
可选私有词表 `tools/.words.local`（不入库；换机后需重建，不建则用内置通用词）。

```bash
ANDROID_JAR=/path/to/android-35/android.jar R8_JAR=/path/to/r8-9.6.3.jar SHIZUKU_JAR=/path/to/shizuku-13.1.5.jar bash app/build.sh
# 默认（不带参数）= 默认包名引导版：com.whale.eggy120.helper + 命名空间 com.whale.eggy120 → app/build/egg120-<ver>-default.apk
# 随机包名正式版：bash app/build.sh --random → app/build/egg120-<ver>-<随机包名>.apk
# 一次构建两个包（随机版 + 内嵌随机版与私钥的默认引导版）→ dist/：
ANDROID_JAR=/path/to/android-35/android.jar bash tools/build_bundle.sh
```

`app/build.sh` 步骤：生成命名空间副本 → javac（classpath 含 Shizuku jar）→ 拆 `core.jar`/`primary.jar` → 分别 R8（主 dex 把 Shizuku 类一起打包并 keep）→
`core.dex` 加密成 `assets/d.dat`（密钥每次构建随机 + 绑定签名指纹）→ 后端 R8 成 `assets/b.jar` → aapt2 打包+资源（引导版额外放入 `assets/r.apk`、`assets/k.jks`）→
合入主 dex 与 `b.jar`/`d.dat` → zipalign → apksigner（同 `module/eggy120.jks` 证书）。
权限补充：`REQUEST_INSTALL_PACKAGES`（默认包引导版安装内嵌随机版用）。

### LSPosed 通道（与 Shizuku 通道并存）

- App 的 APK 同时是 LSPosed 模块（经典 legacy 身份，见上）：`XposedEntry.handleLoadPackage` → `xp.LsposedHook.onLoad`
  只挂 `android.app.Application.onCreate` 的 after 钩子（Application 没声明 attachBaseContext，挂它会 NoSuchMethodError）；
  等 `StubApp` / `NtSdkApplication` 的 onCreate 回调后拿 Context 干活。
  - 构建坑：Xposed stub 的 `XposedHelpers.findAndHookMethod` 返回类型必须是 `XC_MethodHook.Unhook`
    （写 Object 运行期就是 `NoSuchMethodError`，且被 catch 吞掉像没触发）；`XC_MethodHook` 匿名子类的
    `afterHookedMethod` 保留原名（R8 不会改覆写库方法的名字）。
- **无痕**：不在游戏目录写 `.eggy120_orig` / `.eggy120_cache` / `.eggy120_tmp`（启动顺手删旧残留）；
  需要还原时用 `NpkPatcher.unpatchFile` 反向还原回官方原版字节。
- **开关与「最近触发」**：App 进程里 `LoopServer` 监听 `127.0.0.1:47321`（`GuardService.onCreate` 与 `MainActivity.onCreate` 各启动一次，幂等）。
  游戏进程里的模块连回环问 `q` → 回 `e=1`/`e=0`；App 同时把 `ls=时间戳` 写进 `.s`（3 秒节流），主界面
  「LSPosed 通道 · 最近触发 xx」就读它。走回环 socket 是因为跨应用 `ContentProvider` 在游戏进程里会被
  Android 11+ 包可见性拦成 `Unknown authority`（原 `EggProvider` 已删，少一个导出组件）。查询在子线程做
  （主线程直连 127.0.0.1 会 `NetworkOnMainThreadException`），主线程最多等 700ms。
- **开关三态**：1=开、0=关、-1=未知（App 没跑/端口不通）。未知时模块什么都不动（不补也不还原）；明确 0 才还原、明确 1 才补。
- 流程：`en=1` → 更新中？先还原、等更新结束 +5 秒再打；不在更新 → 同步 `apply`（dry 看 changed，已补过零改动）→ 起 20 秒守卫
  （每轮查开关；`en=0` 退出；文件戳变了等 1.2 秒稳定后重打；4 点全丢停手）。`en=0` 时启动若发现是补丁版也顺手还原。
- `xp` 包是补丁引擎（`Tables/Rotor/Mode3/Marshal/NpkPatcher`）+ `GuardLogic` 的 primary dex 副本，随主 dex 一起 R8 混淆
  （不与 core.dex 的 `q.*` 冲突）；`XposedEntry` 类名被 keep（构建期换成随机 Java 命名空间）。
- 双通道：LSPosed 在游戏进程里改、Shizuku 通道在 App 进程里改；两边共用同一个开关 `.s[en]`、同一套补丁引擎、都幂等（已补零改动、更新中先还原）。
- 不需要 LSPosed 也能用（Shizuku 通道）；不 root 也能用 LSPosed（LSPosed 需 root）。

### 已知限制 / 注意

- 需要手机已安装并启动 **Shizuku**（root 或无线调试启动均可）；Shizuku 服务重启/手机重启后需重新启动 Shizuku。
- **每次版本换随机包名 = 全新安装**：Shizuku 授权、LSPosed 启用与作用域、无障碍、电池优化、App 私有备份都要重新来一遍。
- 重装后备份为空：第一次开始补丁时若脚本已是补丁版，会反向还原重建备份。
- LSPosed 通道的开关要能问到 App：App 进程不在（没打开过 App，也没点「开始补丁」让前台服务保活）时查询结果是未知 → 不补不改；
  点「开始补丁」后前台服务保活 App 进程，回环端口常驻。旧独立模块 `module/` 仍按原包名 `com.whale.eggy120` 发布。
- 不包含任何网文原文；词表使用通用二次元/普通词/拼音，可在本地 `.words.local` 自行替换。

## 目录

```
module/                     （legacy）旧 LSPosed 独立模块 + 共享补丁引擎源码（Tables/Rotor/Mode3/Marshal/NpkPatcher）
  stubs/                    Xposed 编译期 stub（不打包；签名须与 LSPosed 运行时一致）
app/                        免 root 伴侣 App（同时是 LSPosed 模块）
  src/                      主 dex：MainActivity/服务/Receiver/CoreBridge(壳加载器)/XposedEntry(LSPosed 入口)
                            LoopServer(回环开关与最近触发，127.0.0.1:47321)
  core-src/                 加密 core.dex：补丁引擎、Locker、Guard、Activation(Shizuku 激活)、Kv(状态文件 .s)
  xposed-src/               LSPosed 通道的补丁逻辑（xp 包，随 primary dex 混淆；游戏进程内运行）
  backend/                  app_process 常驻后端（b.jar）
  core.pro / primary.pro    R8 规则（构建期替换包名）
  AndroidManifest.xml       package 占位 __PACKAGE__，构建期替换
  build.sh                  构建脚本（见上；默认 = 默认包名引导版，--random = 随机包名正式版）
docs/framework.html         当前框架图（组件总览 / 时序 / 技术细节表，双击即可打开）
docs/perf_reverse.md        蛋仔客户端内置性能/画质项逆向笔记（设置项、设备分档、RenderManager 优化清单）
tools/CryptTool.java        core.dex 加解密工具（构建期）
tools/build_bundle.sh       一次构建两个 APK 到 dist/（随机版 + 内嵌随机版/私钥的默认引导版）
tools/.words.local          私有词表（gitignore）
dist/                       本地构建产物（gitignore，不入库；发布走 GitHub Releases）
DISCLAIMER.md / LICENSE / THIRD_PARTY_NOTICES.md
```

## 第三方与许可

- 本仓库自有代码许可见 [LICENSE](LICENSE)（仅限个人学习研究，禁止商用/外挂）。
- 通过 [Shizuku](https://github.com/RikkaApps/Shizuku) 官方 API 库（`dev.rikka.shizuku:api/provider/aidl/shared` 13.1.5，MIT）对接外部授权；详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
- 仅参考设计、不取代码的项目：LADB（GPLv3）、悟空 Wukong（许可证未声明）。构建期工具 R8 仅用于构建，不随 APK 分发。
