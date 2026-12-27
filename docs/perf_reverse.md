# 蛋仔派对内置性能 / 画质项逆向笔记

> 对象：`script.npk`（2026-12-27 从手机拉取，游戏 2026-12-26 更新后的版本）。
> 仅静态分析 NeoX 魔改 Python 2.7 字节码（`Marshal` 解析 code object 的常量表），没有运行时调试，也没有下结论到具体机型表（那部分是 bindict 二进制，见文末）。
> 本文档只记录「游戏里有哪些内置性能项、各自卡在哪」，**不包含任何修改**。

## 样本与解包

- `script.npk`：60,531,576 字节，sha1 `cc69300e3ab56d61f06204a0ed87da20e065251d`。
  该文件当前是 egg120 已打补丁态；补丁只动了 `RenderManager.py` 的 `_refresh_fps_set`/`_high_fps_120`/`ALLOW_120_NON_PC` 与 `GameSettingHelper.py` 帧率选项表 4 处，下面结论不受影响。
- NPK 头：`NXPK`，entry count = 12,497，索引偏移 60,181,660；索引 28 字节/条（Mode3 分块解密）。
- 条目解码：`Rotor`（6 轮）→ zlib inflate → 反转 + 前 128 字节异或 → pyc（marshal）。12,375 条解出合法 code object，122 条为其他数据或解析失败。
- 关键条目（entry id → 源文件）：
  - `1916` `custom\client\helper\RenderManager.py`（渲染/画质管理器，本笔记主角）
  - `9471` `GameSetting.py`（本地设置参数与枚举：`RenderQualityType`/`FpsModeType`/`ViewDistanceType`/`CreatureCullDistanceType`/`LocalSettingParam`）
  - `6973` `ui\view\setting\GameSettingHelper.py`（设置页选项与 UI key）
  - `9205` `custom\client\client_utils_modules\performance_monitor.py`（性能指标采集）
  - `3940` `custom\client\client_consts.py`（`FARM_FRAME_RATE_LIMIT_ANDROID_OPEN` 等常量）
  - `1317` `gag_render_quality_helper.py`（局内改画质弹确认框/农场重进逻辑）
  - `5996` `device_render_default_conf_data.py`、`1923` `ram_render_quality_data.py`、`5506` `android_fps_limit_data.py`、`4227` `ram_scale_quality_data.py`、`5888` `device_model_conf_data.py`、`10623` `ios_device_model_conf_data.py`、`9632` `device_andorid_cpu_conf_data.py` 等：只是 `bindict/<...>.bin` 的加载壳，数据本体是二进制。

## 一、设置页里与性能直接相关的项

| 设置项 | 配置 key | 档位 / 值 | 依据 |
|---|---|---|---|
| 画质 | `RENDER_QUALITY`（UI_SETTING_RENDER_QUALITY） | `RenderQualityType` 0..3 = HIGH / STANDARD / MIDDLE / LOW；常量表对应 `(1920,1080,5500)`、`(1280,720,2750)`、`(960,540,2500)`、`(960,540,2500)` | GameSetting.py |
| 分辨率 | `SCALE_QUALITY` | 3 档 0/1/2；`RenderManager.set_redirect_scale` 的渲染宽度基准 1680 / 1280 / 1000 | GameSetting.py / RenderManager.py |
| 帧率 | `FPS_MODE`（UI_SETTING_FPS_MODE） | 原版 LOW / HIGH 两档（`_refresh_fps_set` 里是 30 / 60）；`FPS_MODE_120` 是 egg120 补丁新增的第三档 | GameSettingHelper.py |
| 视距 | `VIEW_DISTANCE` | 5 档：超远 / 远 / 中 / 近 / 超近（0..4，`ViewDistanceType`） | GameSetting.py |
| 帧率/延迟显示 | `FPS_AND_PING_SHOW` / `fps_show` / `ping_show` | 开关（只显示，不影响性能） | GameSetting.py |
| 农场帧率 | `FARM_FRAME_SHOW_TYPE` | HIGH(高) / SAVING(节能) 两档（`UI_SETTING_FARM_FRAME_TYPE_HIGH/SAVING`） | GameSettingHelper.py |
| 农场阴影 | `FARM_SHADOW_DISTANCE` | FAR(远) / NEAR(近) / OFF(关) 三档（`FARM_SHADOW_FAR/NEAR/OFF`） | GameSettingHelper.py |
| 自走棋帧率 | `AUTO_CHESS_FPS_MODE` | 自动象棋（自走棋）模式单独帧率档 | GameSetting.py |
| 网络优化 | `NET_OPTIMIZATION`（UI_NET_OPTIMIZATION） | 开关 + 诊断入口；不是渲染性能 | GameSettingHelper.py |
| 游戏加速 | `GAME_ACCELERATE` | 开关（信息说明项，不是画质） | GameSettingHelper.py |
| 资源包下载优化 | `RESOURCE_PACKAGE_DOWNLOAD_OPTIMIZE` | 下载，不是性能 | GameSettingHelper.py |

`LocalSettingParam` 本地落盘字段：`render_quality`、`scale_quality`、`view_distance`、`high_fps_mode`、`fps_show`、`ping_show`、`fps_and_ping_show`、`see_through_switch` 等（`etc/game_setting_file_new.db`，`G$MZ` 加密）。

## 二、帧率上限（120 帧卡点所在）

- `RenderManager.get_phone_high_fps_limit()`：读 `bindict/client/android_fps_limit_data`（`can_high_fps`、`fps_limit`），默认上限 **120**；`MUMU` 有单独分支；`fps_limit` 还有 60/0 分支。
- `_refresh_fps_set`：低 30 / 高 60；`_high_fps_120` 开关；`ALLOW_120_NON_PC` 控制非 PC 是否允许 120。
- `FpsModeType`（帧率档位枚举）；`set_high_fps_enable` 支持 `force`；`check_high_fps_tips` 控制 `UI_HIGH_FPS_AND_QUAILTY_TIPS` 提示。
- 帧率默认档：`get_android_default_frame_quality`（`frame_quality_%d`）、`get_android_channel_default_frame_quality`（渠道默认 1）、`get_pc_default_frame_quality`（1）、`get_pc_default_render_quality`（0）。
- 农场另有 `FARM_FRAME_RATE_LIMIT_ANDROID_OPEN` / `..._IOS_OPEN`（`client_consts.py`）+ `check_farm_high_fps_mode`。
- 帧率显示组件（`CloudHallCityCustomUIComp`、`CommonWatermarkPanel`）也读 `fps_limit`/`high_fps_mode` 显示当前上限。

## 三、设备分档：默认画质从哪来（函数级展开）

> 证据口径：以下函数行号、入参/局部变量、常量与调用关系来自 `RenderManager.py`（条目 1916，82,641 B）、`GameSetting.py`（9471）、`GameSettingHelper.py`（6973）解析出的 `co_names` / `co_varnames` / `co_consts`。NeoX 的 CPython 2.7 改了 opcode 并带大量超指令（同一字节码槽位出现多种含义），逐指令反编译不可靠，所以“流程”部分标了“推断”的是从常量+符号组合还原的，未做运行时验证。

### 3.0 总链路

```
get_default_quality()  /  get_default_frame_quality()          按平台分发
  ├─ Android → get_android_default_render_quality()            RenderManager.py:732
  │              ├─ get_android_default_quality_by_device()    精确机型表（:613）
  │              │     ├─ device_model_conf_data                render_quality_%d / scale_quality_%d
  │              │     ├─ get_android_channel_default_render_quality()  抖音小游戏 / 云游戏
  │              │     └─ get_cloud_recommend_quality()        服务器下发（qaperf）
  │              ├─ get_android_score() → get_score_level()    评分 → 4 档
  │              │     HIGH(0)→(0,0) MID(1)→(1,1) LOW(2)→(2,2) VERY_LOW(3)→(3,2)
  │              └─ get_memery_default_render_quality()       内存兜底
  ├─ iOS → get_ios_default_render_quality() / get_ios_default_frame_quality()
  └─ 其他 → get_pc_default_render_quality()=(0,0) / get_pc_default_frame_quality()=1
```

### 3.1 `get_android_score(self)` — 设备评分（line 539，352 B）

- 局部变量：`short_gpu_name, cpu_name, short_cpu_name, ignore_char, gpu_cpu_check_data, cpu_and_gpu_score, check_data, check_names, check_temp_conf, check_name, result, score`。
- 引用：`gpu_name, profiling, get_cpu_name, ignore_chars, replace, lower, device_andorid_gpu_conf_data, data, device_andorid_cpu_conf_data, min, device_model, device_android_config`。
- 常量：`0, "", 100, 1, "rank", 4, "MuMu", -1`。
- 流程（推断）：
  1. 取 `self.gpu_name` 和 `profiling.get_cpu_name()`，去掉 `ignore_chars`、转小写得到 `short_gpu_name` / `short_cpu_name`；
  2. 读 `device_andorid_gpu_conf_data['data']`、`device_andorid_cpu_conf_data['data']` 两张表，遍历 `check_names / check_data / check_temp_conf` 去匹配并取 `"rank"`；
  3. GPU 与 CPU 分数取 `min`，上限常量 `100`；`"MuMu"`（模拟器）有独立分支（常量 `4`）；
  4. 无匹配时以 `-1` 表示未知；其他默认值 `0 / 1`。
- 输出：0–100 分或 `-1`。默认值里 `"rank"` 是表内字段名，具体各机型 rank 值在 bindict 二进制里，脚本层看不到。

### 3.2 `get_score_level(self, score)` — 分数换档（line 571，67 B）

| 条件（比较槽位 4，按 CPython 2.7 为 `>`） | 返回 | 枚举值 |
|---|---|---|
| score > 93 | `ScoreLevelEnum.HIGH` | 0 |
| score > 88 | `ScoreLevelEnum.MID` | 1 |
| score > 78 | `ScoreLevelEnum.LOW` | 2 |
| 其他 | `ScoreLevelEnum.VERY_LOW` | 3 |

`ScoreLevelEnum` 定义在 RenderManager 模块里，只有 4 个值 `0..3`。函数虽带 `self`，逻辑上只玩这两个常量表和 3 个阈值；`ScoreLevelEnum` 的 4 个档位也是机型分档的 4 档。

### 3.3 `get_memery_default_render_quality(self)` — 内存兜底（line 581，174 B）

- 局部变量：`render_quality, total_mem, render_quality_data, level, score_quality, score_quality_data`。
- 引用：`profiling.get_total_memory, ram_render_quality_data, sorted, keys, True, ram_scale_quality_data`。
- 常量：`3, "reverse", 2`。
- 流程（推断）：
  1. `total_mem = profiling.get_total_memory()`；
  2. 读 `ram_render_quality_data['data']`，把它的键按大小倒序（`sorted(..., reverse=True)`），找到 `total_mem` 对应的 `level` → `render_quality`（默认 `3`，即 LOW）；
  3. 同样从 `ram_scale_quality_data['data']` 取 `score_quality`（默认 `2`）；
  4. 返回 `(render_quality, score_quality)`。
- 边界：只读到“按内存档喂给 RAM 表”这一层，表里的阈值数字在 bindict。

### 3.4 `get_android_default_quality_by_device(self)` — 精确机型表（line 613，228 B）

- 局部变量：`device_model, channel_default_quality, cloud_quality, ab_type, d`。
- 引用：`device_model, raw_device_model, device_model_conf_data, data, lower, upper, get_android_channel_default_render_quality, None, get_cloud_recommend_quality, get_device_abtype`。
- 常量：`0, -1, "render_quality_%d", "scale_quality_%d", (None, None)`。
- 流程（推断）：
  1. 取 `raw_device_model`，分别用小写/大写去 `device_model_conf_data['data']` 里找机型键（函数里有 `lower` / `upper` 两次字符串规范化）；
  2. 命中后从该机型记录里读 `render_quality_%d` 与 `scale_quality_%d`（`%d` 与 `get_device_abtype()` 的 A/B 分组值相关，函数体里同时调用了 `get_device_abtype`）；
  3. 没配到机型 → `get_android_channel_default_render_quality()`（抖音 / 云游戏默认）；
  4. 再没有 → `get_cloud_recommend_quality()`（服务器推荐）；
  5. 都没有 → 返回 `(None, None)`，由上层继续走评分/内存兜底。

### 3.5 云推荐链路（4 个函数 + 3 个校验辅助）

| 函数（行号 / 字节数） | 关键引用 / 常量 | 做什么（推断） |
|---|---|---|
| `get_cloud_recommend_quality(self)`（635 / 353 B） | `CutoutScreenHelper.get_server_device_conf`、`"data"`、`"render_quality_%d"`、`"scale_quality_%d"`、`"RENDER_QUALITY"`、`"SCALE_QUALITY"`、`(RenderQualityType, LevelType)`、`_is_valid_cloud_conf`、多组 `(None, None)` | 读已落地的服务器报文 `data` → 按 `ab_type` 取 `render_quality_%d / scale_quality_%d`，用 `_is_valid_cloud_conf` 校验枚举范围（画质 0..3、分辨率档 0..2），任一不合法就丢弃；全部无效返回 `(None, None)`。 |
| `request_recommend_device_conf(self, cb, session)`（1640 / 440 B） | 测试 URL `http://42.186.110.46:9998/get_device_conf/u5na?`、正式 URL `https://qaperf.nie.easebar.com/get_device_conf/u5na?`；参数 `udid / device_model / channel / default_setting`；`"POST"`、`timeout=5`；`QaperfDeviceConfReply`、`json.loads`、`on_device_performance_cb`、`on_callback`、`mark_request_failed` | 拼参数发请求（`is_netease_globals` / `is_debug` 切测试或正式地址，`Use HttpsMicroServiceMgrAccount` 走微服务账号）。回包在 `on_callback(req, rep, callback)` 里 `json.loads(body)` → `QaperfDeviceConfReply` → `on_device_performance_cb`；本地已有 `cached_reply` 就直接喂回调。 |
| `on_device_performance_cb(self, req, rep, callback)`（1609 / 422 B） | `CutoutScreenHelper.set_server_device_conf`、`mark_request_failed`、`LocalSettingParam`、`get_platform`、`PLATFORM_ANDROID`、`PLATFORM_WIN32`、`"render_quality_%d"`、`"scale_quality_%d"`、`"no_quarity_device_type"`、`RENDER_QUALITY`、`SCALE_QUALITY`、`raw_device_model` | 收到服务器报文的回调：成功则 `set_server_device_conf` 落缓存，失败 `mark_request_failed`。Android 上读 `LocalSettingParam`，按 `ab_type` 拼键写入 `RENDER_QUALITY / SCALE_QUALITY`；Win32 用 `raw_device_model` + `get_default_quality()` 处理；遇到 `no_quarity_device_type` 走“无法判定机型”分支。 |
| `on_cloud_device_conf_arrived(self, setting, server_none_log)`（1679 / 392 B） | `GameSetting.game_setting_param_2_exec_func`、`FORCE_RENDER_QUALITY`、`_norm_conf_value`、`_is_valid_cloud_conf`、`iteritems`、`save_to_file`、`elklog`、`USNewbieCollect`、`"render_quality_was_none_at_boot"`、`"new_role"`、`"quality_confirmed"`、`"render_quality"` | 把服务器推荐写进设置：逐项归一化 + 校验，按 `forge` 标记决定是否覆盖 `FORCE_RENDER_QUALITY`，调用对应的执行函数生效、`save_to_file` 落盘；用 elklog/新手采集打点（开机无画质、新角色、画质确认等阶段）。 |
| `_norm_conf_value`（62 / 102 B） | `isinstance, bool, None, int, long, basestring, strip, ValueError` | 把云端值归一化：bool/None/整数/字符串 `strip()` 后转数字，`ValueError` 兜底。 |
| `_is_valid_cloud_conf(key, value)`（74 / 88 B） | `LocalSettingParam, RenderQualityType, LevelType, VALID_TYPES` | 只接受 `RENDER_QUALITY` / `SCALE_QUALITY`，并要求值落在对应枚举的 `VALID_TYPES` 内。 |
| `_is_render_conf_mapping(data)`（82 / 35 B） | `taggeddict, isinstance, dict` | 判断服务器 `csm_config` 之类的渲染配置是否为字典（taggeddict）结构。 |
| `QaperfDeviceConfReply`（86 / 16 B + `__init__`） | `json_body` | 报文包装类，只保存 `json_body`。 |

> 结论：默认画质是 **“精确机型表 → 评分 4 档 → 内存档 → 抖音/云游戏渠道默认 → 服务器云推荐”** 的优先级链，但精确表里具体机型的档位、评分表里的 `rank`、内存表的阈值都在 bindict 二进制里，脚本层只能看到键名和算法骨架。

### 3.6 渠道 / 平台兜底

| 函数（行号） | 常量 / 引用 | 行为（推断） |
|---|---|---|
| `get_android_channel_default_render_quality`（597） | `SocialHelper.is_douyin_mini_game / is_cloud_full_mode`、`-1, 0, (0, 0)` | 抖音小游戏或云游戏完整模式给 `(0, 0)`（HIGH 画质 + 最高分辨率档），否则返回 `None`/`-1` 兜底。 |
| `get_android_channel_default_frame_quality`（605） | 同上，常量 `1` | 同样两个渠道条件下默认帧率档给 `1`（高帧档），否则 `None`/`-1`。 |
| `get_android_default_frame_quality`（662） | `device_model_conf_data['data']`、`"frame_quality_%d"`、`lower / upper`、`get_android_channel_default_frame_quality`、`get_device_abtype` | 与画质同理但只查 `frame_quality_%d` 一项，查不到回退渠道默认。 |
| `get_default_quality`（511） | `game3d.get_platform`、`PLATFORM_ANDROID`、`PLATFORM_IOS`、三套 `get_*_default_*` | 按平台分发：Android→`get_android_default_render_quality`，iOS→`get_ios_default_render_quality`，其他→`get_pc_default_render_quality`。 |
| `get_default_frame_quality`（521） | 同上，常量 `0` | 按平台分发帧率档，兜底 `0`。 |
| `get_pc_default_render_quality`（793，3 B） | 常量 `(0, 0)` | 直接返回 `(0, 0)`。 |
| `get_pc_default_frame_quality`（790，3 B） | 常量 `1` | 直接返回 `1`。 |
| `get_ios_default_render_quality`（750，230 B） | `raw_device_model`、`ios_device_model_conf_data`、键 `render_quality / scale_quality / default / quality / scale` | iOS 机型表：小写匹配机型，读画质/分辨率两个键，缺失回 `default` 或 `-1`。 |

### 3.7 A/B 分组：`get_device_abtype(self)`（line 494，166 B）

- 引用：`UnisdkHelper.getPropStr("UDID")`、`hash`、`int`、`prepatch`、`DeviceABType(NONE_TYPE=0, A_TYPE=1, B_TYPE=2)`。
- 常量：`-1, "UDID", 16, 2, 1`。
- 行为（推断）：从 SDK 取 UDID → 字符串哈希（常量 `16` 个桶）→ 按 `2` 取模落成 `A_TYPE / B_TYPE`（`NONE_TYPE` 兜底）；`prepatch` 分支允许直接覆盖 `_device_ab_type`。上游 3.4 / 3.5 及云端点回调都用它拼 `%d` 键。

### 3.8 高端 GPU 名单：`check_if_high_end_gpu(self)`（line 335，83 B）

- 引用：`gpu_name`、`HIGH_END_IOS_GPU`、`HIGH_END_ADRENO_GPU`、`HIGH_END_MALI_GPU_PREFIX`、`startswith`、`True / False`。
- 匹配方式：名字精确等在 iOS/Adreno 两个集合中，Mali 用前缀 `startswith`。
- 模块常量里的完整名单（来自同条目字符串常量）：
  - Adreno：`Adreno (TM) 840 / 830 / 829 / 825 / 820 / 750`
  - ARM：`ARM Immortalis-G925`、`ARM Mali-G720`、`ARM Mali-G710`
  - Apple：`Apple M5 GPU / M4 GPU / M3 GPU / M2 GPU`、`Apple A19 Pro GPU / A19 GPU / A18 Pro GPU / A18 GPU / A17 Pro GPU / A17 GPU / A16 GPU`
- 用途：`check_use_render_graph` 走新渲染管线灰度时，高端 GPU 可绕开部分限制。

### 3.9 “限制档上一档”：`get_phone_target_render_quality` / `get_phone_target_scale`

| 函数（行号 / 字节） | 文档串 / 常量 | 引用 | 行为（推断） |
|---|---|---|---|
| `get_phone_target_render_quality(self, target_render)`（809 / 133 B） | 文档串 `" 支持的画质，在默认限制的画质上一档 "`；`ScoreLevelEnum.HIGH`、`max` | `game3d.get_platform`、`PLATFORM_IOS/ANDROID`、`get_android_default_render_quality` | 以 `get_android_default_render_quality()` 为“限制档”，允许把玩家可选画质上调一档但夹在 HIGH 以内（iOS/Android 分支）。 |
| `get_phone_target_scale(self, target_scale)`（824 / 133 B） | 文档串 `" 分辨率需要调整，则返回默认分辨率 "` | 同上 | 若目标分辨率需要改动则退回默认 `scale_quality`。 |
| `enable_set_render_quality(self, render_quality)`（842 / 199 B） | `"Mali"`、`"-"`、`"MP"`、`"T"`、`800`、`4`、`1`、`isdigit`、`IndexError` | `gpu_name, startswith, isdigit, int` | 判断这台机能否手动设这个画质：对 Mali GPU 解析型号字符串（去 `-`/`MP`/`T` 取数字），数值 ≥ 800 放行某些档位，否则拒绝；异常 `IndexError` 默认 `True/False`。 |

### 3.10 华为低分设备：`upload_huawei_device_quality(self)`（line 681，724 B）

- 常量 / 引用：`SocialHelper.ChannelName`、`HUAWEI`、`get_app_channel`、`huawei_device_quality_low_data`、`is_very_low_score_level`、`get_device_model`、`Globals.g_avatar`、`hotfix_common_map`、`server.client_report_is_very_low_score_level`、`get_android_default_render_quality`、`RenderQualityType.LOW`、`elklog` 字段 `huawei_device_quality / is_quality_low / upload_quality_error`、`TracebackHelper`。
- 行为（推断）：仅华为渠道且命中条件时执行：看 `huawei_device_quality_low_data` 里该机型和 `is_very_low_score_level`，把“是否极低分设备 / 当前画质是否低档”报给服务端（`client_report_is_very_low_score_level`）；异常带堆栈写 elklog（`upload_quality_error`），不阻断启动。

### 3.11 设置项的落盘与执行（`GameSetting.py` 9471、`GameSettingHelper.py` 6973）

**枚举对照**

| 枚举（行号） | 取值 | 含义 / 备注 |
|---|---|---|
| `RenderQualityType`（9471:263） | HIGH=0 / STANDARD=1 / MIDDLE=2 / LOW=3 | 文档串 `" 画质 "`；标题键 `GRAPHIC_SETTING_HIGH/STANDARD/MIDDLE/LOW`；三/四元组常量：`(1920,1080,5500)`、`(1280,720,2750)`、`(960,540,2500)`、`(960,540,2500)`；`MIN_LOD`、`TO_RECORD_QUALITY`（常量 800/600/2500）、`get_lower_quality`、`get_record_quality_params`、`get_min_lod`。 |
| `LevelType`（9471:240） | HIGH=0 / MIDDLE=1 / LOW=2 | 用于 `SCALE_QUALITY` 分辨率档（三档）；标题键 `UI_SETTING_HIGH/MIDDLE/LOW`。 |
| `FpsModeType`（9471:216） | OFF / LOW / ON / HIGH / FPS_120 | 文档串 `" 帧率档位 "`；原版两档 LOW/HIGH，`FPS_120` 是 egg120 补丁跟随 `GameSettingHelper` 新增的第三档。 |
| `ViewDistanceType`（9471:295） | VERY_FAR=0 / FAR=1 / MEDIUM=2 / CLOSE=3 / VERY_CLOSE=4 | 标题键 `VIEW_DIS_VERY_FAR/FAR/MEDIUM/CLOSE/VERY_CLOSE`；`exec_setting_view_distance` 日志里对应 `超远/远/中/近/超近`。 |
| `CreatureCullDistanceType`（9471:314） | 5 档 + `DEFAULT` | 文档串写明公式：`最终剔除距离 = 基准值 * 编辑档位倍率 * 游玩视野倍率`；`DESC_KEY="creature_cull_distance_level"`、`BASE_CULL_DIST=110`、`FADE_OFFSET=5`、`EDIT_MULT` 常量池 `1.5/1.2/1.0/0.8/0.5`、`VIEW_MULT` `1.4/0.6`；老图无字段时保留原固定值 `(110, 105)`。 |

**执行函数（改设置后立刻作用到渲染）**

| 执行入口 | 作用 |
|---|---|
| `exec_setting_render_quality`（1189） | 校验 `RenderQualityType.VALID_TYPES`，调 `Globals.render_mgr.set_render_quality`；同时通知 `_battle_video_mgr.on_set_game_quality`、`client_set_render_quality`；`CrashHunterHelper` 绑定；涉及 `RENDER_QUALITY`、`_battle_video_mgr`。 |
| `exec_setting_scale_quality`（1231） | 校验 `LevelType.VALID_TYPES`，调 `set_redirect_scale`。 |
| `exec_setting_high_fps_mode`（1316） | 校验 `FpsModeType.VALID_TYPES`，调 `set_high_fps_enable(..., "force")`（`force` 常量）。 |
| `exec_setting_view_distance`（1214） | 校验 5 档，调 `set_view_distance`，写 `_view_distance_set`、`view_distance_dirty`、`_battle_video_mgr.on_set_game_quality`，日志直接打中文档名 `超远/远/中/近/超近`。 |
| `exec_setting_auto_chess_fps_mode`（1734） | 自走棋帧率独立：`Globals.g_ui_manager.receive_msg(UIData.AUTO_CHESS_SETTING_FPS_MODE, ...)`。 |

**本地落盘**：`LocalSettingParam` / `etc/game_setting_file_new.db`（`G$MZ` 加密）保存 `render_quality、scale_quality、view_distance、high_fps_mode、fps_show、ping_show、fps_and_ping_show、see_through_switch` 等；`get_current_render_quality`（RenderManager:481）读的是 `GameSetting` 的 `render_quality / scale_quality / view_distance`，还会算 `device_score`、写 `view_distance_dirty / view_distance_abtest`，常量 `-999` 为未设置哨兵。`set_default_render_quality`（487）拿 `get_default_quality()` 后调 `set_render_quality`、`set_view_distance(min(..., 4))`、`set_redirect_scale`（常量 `2 / 4`）。

## 四、渲染侧“自动优化”清单（函数级展开）

> 同样来自条目 1916 的常量表与符号；数值都是脚本里写死的档位/阈值，运行时是否命中取决于机型、`render_quality`、内存、AB 分组和服务器配置。

### 4.0 启动时一次性优化（`RenderManager.__init__`，line 103，2020 B）

构造函数里写死的初始化项（按名字/常量归类）：

- 默认尺寸/帧率：`default_max_rt_width = 1920.0`、`redirect_scale` 初值链 `1920.0 / 1280.0 / 1000.0`、`DEFAULT_FRAME_RATE`、`render_fps`、`high_fps_mode`、`frame_quality`。
- 全局渲染能力：`set_global_hdr_format(NXIMAGE_B10fG11fR11f)`（引擎版本常量 `20230821`）、`set_shadow_hw_depth_bias`（常量 `3.0 / 2.0`）、`set_enable_compress_ibl_tex`、`enable_autoset_gim_prop`、`enable_ext_tech_instancing`、`set_device_flush_policy`、`enable_blit_fbo_cache`、`enable_sfx_update_child_node`、`enable_new_capture_screen`、`set_use_new_shadermacro_hash`、`enable_gl_share_context`、`enable_gl_separate_resolve`、`enable_shader_cache_preload`。
- GPU 识别：`gpu_name / driver_info / api_info`；`"Adreno (TM)"`、`"@"`、`315.0`、`32`、`18`、`"GL"`、`"Adreno"` 等用于 Adreno 驱动版本判断；`get_api_info`、`"%s-%s.%s"`。
- 子配置初值：`default_texture_budget_config`、`msaa_config`、`csm_shadowmap_size`、`csm_layers`、`ugc_shadow_distance_config`、`vsm_config`、`bloom_configs`、`default_postprocess_configs`、`detail_postprocess_configs`、`MODEL_CULLING_LEVEL_DATA`、`SFX_CULLING_LEVEL_DATA`、`min_lod_conf`；后处理默认名单 `hdr / rgb_split / dark_corner / image_block / radial_blur`。
- 启动即调：`set_default_texture_budget`、`reset_texture_skip_level`、`set_default_render_quality`、`set_high_fps_enable`、`apply_gpu_skin_conf`、`open_sfx_transient_buffer`、`check_use_render_graph`、`check_use_new_shader_cache`、`_try_enable_metal_background_resilience`、`_try_enable_powervr_depth_attachment_fix`。

### 4.1 分辨率 / RT / MSAA / HDR / GPU skin

| 函数（行号） | 常量 | 行为（推断） |
|---|---|---|
| `set_redirect_scale(self, scale_quality)`（1053，235 B） | `1680.0, 1280.0, 1000.0`, `1920.0`, `1.0`, `-1`；`ori_width / ori_height / default_max_rt_width / max`；`IS_SMALL_MEMORY_DEVICE / OPT32_RENDER_QUALITY` | `scale_quality` 0/1/2 → 目标渲染宽 1680/1280/1000；先与窗口原始尺寸、`default_max_rt_width` 取 `max`，小内存设备或 `OPT32_RENDER_QUALITY` 走额外覆盖分支；最终调 `render.set_redirect_scale`，并用 ElkLogger 记录 `scale_quality`。 |
| `apply_main_rt_detail_conf(self, data)`（1710，242 B） | `render_scale / msaa_samples / enable_hdr`，`msaa_samples` 表 `(0, 2, 4)`；`1` | 按当前 `render_quality` 从服务器/本地配置取 `render_scale → set_redirect_scale`、`msaa_samples → render.set_msaa_sample_nums / delay_set_msaa`（1 为兜底）、`enable_hdr → enable_hdr_rendering`。 |
| `get_msaa_num(self)`（416，298 B） | `"Mali"`, `"Maleoon 910"`, `"Maleoon"`, `"MUMU"`, `"Adreno (TM) "`, `12`, `650`, `1024`, `3072`, `20251020`, `-1`, `3` | 决定默认 MSAA 采样：按 GPU 厂商与型号（Adreno 型号数字、`Mali`、`Maleoon 910/ Maleoon`、`MUMU`）、驱动/引擎版本阈值 `20251020`、总内存阈值 `1024 / 3072`、`high_fps_enable`、`enable_gl_separate_resolve` 分支；输出 0/2/4 档。 |
| `apply_u5_hdr_config(self, scene, is_show_scene, options)`（1444，119 B） | `RENDER_ENGINE_VERSION` 阈值 `20230712`、`"enable_hdr"`、`NXIMAGE_B10fG11fR11f`、`NXIMAGE_A8B8G8R8`、`RuntimeError` | 引擎版本足够且场景开启 `enable_hdr` 时，HDR 渲染目标选 `B10fG11fR11f`（10-bit 通道），否则退回 `A8B8G8R8`；异常兜底防崩溃。 |
| `apply_gpu_skin_conf(self)`（1758，177 B） | `"GL"`、`"GLES"`、`(4, 3)`、`(3, 2)`、`20250723`、`disable_persist_mapping` | API 为 GL ≥4.3 或 GLES ≥3.2 且 `check_gpu_skin_compatability` 通过时 `render.set_enable_gpu_skin(True)`；引擎版本 ≥`20250723` 时设 `disable_persist_mapping`。 |
| `check_gpu_skin_compatability(self)`（2134，170 B） | `"Mali-T"`、`"Mali-G"`、`"OpenGL ES 3.2 v1.r"`、位置 `18`、`"p"`、`0`、`20` | 读 `render.get_driver_info()` 的 vendor/gpu/驱动版本；Mali-T/Mali-G 且驱动串以 `OpenGL ES 3.2 v1.r` 开头时，解析 `p` 后面的 revision 号（`int`），低于阈值 `20` 判为不兼容（其余返回 True）。 |

### 4.2 阴影（CSM / VSM / 农场）

| 函数（行号） | 常量 / 引用 | 行为（推断） |
|---|---|---|
| `apply_shadow_detail_conf(self, data)`（1732，169 B） | `"shadowmap_size"`、`"enable_vsm"`、`csm_shadowmap_size`、`csm_layers`、`vsm_config`、`world.set_global_vsm_enable` | 从当前画质配置取 `shadowmap_size`（CSM 贴图尺寸）与 `enable_vsm`，更新 `csm_shadowmap_size / csm_layers` 并按画质决定 `set_global_vsm_enable`。 |
| `apply_u5_csm_config(self, scene, is_show_scene, options)`（1279，2697 B） | 见下方字段表 | 拼出 `csm_config` 并 `world.set_u5_csm_config`（或 `enable_csm_with_refresh` / `enable_csm`），处理 4 层级联、草地/农场端距、UGC 覆盖、`ShadowMode` 限制等，是阴影配置的总入口。 |
| `update_shadow_distance(self, scene, far_distance)`（1533，220 B） | `"layers[0..3].splitMode"`、`2`、`farShadowFade`、`10.0`、`20.0` | 主光存在时重设各层 `splitMode`，`farShadowFade` 在 10.0/20.0 间按档切换，然后调 `set_u5_csm_config`。 |
| `update_shadow_radius(self, radius, scene)`（1526，48 B） | `"layers[0].radius"` | 写当前场景 `layers[0].radius` 并重新应用 CSM 配置。 |
| `apply_farm_shadow(self, scene)`（1257，249 B） | `gm_farm_shadow_mode` / `farm_shadow_mode`、`"layerCount"`、`near`、`off`、`"layers[0].endDistance"`、`FARM_SHADOW_NEAR_END_DISTANCE`、`FARM_SHADOW_FULL_END_DISTANCE`、`enable_shadow`、`enable_csm_with_refresh`、`sys.excepthook` | 农场阴影：`near` → 1 层，全开 → 2 层，`off` → `-1` 关闭；首层 `endDistance` 用近/全两个端距常量；主光 `enable_shadow` 按模式开关；异常吞掉并走 `sys.excepthook` 防崩。 |
| `set_farm_shadow_mode`（1254，12 B） / `set_gm_farm_shadow_mode`（1251，12 B） | 属性 `farm_shadow_mode` / `gm_farm_shadow_mode` | 只写成员变量（GM 版覆盖正式版）。 |
| `is_global_vsm_enable(self)`（1075，35 B） | `profiling.get_total_memory`、`3500`、`False`、`vsm_config`、`render_quality` | 总内存低于 `3500`（MB）直接返回 `False`，否则看当前画质的 `vsm_config` 开关。 |
| `_disable_main_light_shadow(scene)`（1573，119 B，staticmethod） | `"main_light"`、`get_light`、`enable_shadow=False` | 场景主光存在就关阴影；取灯异常全部吞掉。 |
| `on_scene_load(self, scene, is_show_scene, options)`（1456，196 B） | `"scene_type"`、`SceneType.PERSONAL`、`IS_SMALL_MEMORY_DEVICE`、`OPT32_NO_SHADOW_IN_PERSONAL`、`csm_layers`、`get_main_light`、`"enable_shadow"`、`99999` | 场景加载回调：个人空间在 `OPT32_NO_SHADOW_IN_PERSONAL` 命中时关阴影；按场景/画质决定 `enable_shadow`、主光阴影、`csm_layers`；`efx.set_global_far_cull_dist(99999)` 暂置大值。 |
| `reapply_render_quality_in_scene(self, render_quality, scene)`（1472，733 B） | `RENDER_QUALITY`、`CSM_ENABLE`、`SHADOW_MAP_ENABLE`、`SHADOW_MAP_ENABLE_SOFT`、`"1"`、`"0"`、`"g_vuproxy"`、`"_model"`、`_scene_reapplied`、`force`、`apply_shader_quality`、`set_model_material_macro`、`set_postprocess_limit`、`ModelSfxCache`、阈值 `3 / 2` | 局内重设画质：计算 `quality_index` 与 `render_quality_macro / shadow_macro`，给场景里所有模型（含 `ModelSfxCache`）重下 shader 宏 `RENDER_QUALITY / CSM_ENABLE / SHADOW_MAP_ENABLE(_SOFT)`；再调 `apply_render_detail_conf / refresh_render_setting / on_enter_scene / apply_u5_hdr_config / apply_u5_csm_config / on_scene_load / set_postprocess_limit`；`_scene_reapplied` 防重入。 |
| `_apply_ugc_shadow_override(self, scene, space)`（1430，148 B） / `udpate_ugc_map_shadow_distance`（1554，212 B） | `"space"`、`"ugc_map_shadow_distance_override"`、`ClientShadowModeType`、`CUSTOM`、`ugc_shadow_distance_config` | UGC 地图阴影覆盖：读 `space.ugc_map_shadow_distance_override`，模式 `CUSTOM` 时取 `distance` 改 `update_shadow_distance`，否则关主光阴影。 |
| `on_enter_scene(self, options)`（1867，313 B） | `GAMEPLAY_SCENE_OPTION_KEYS`、`"shadowmap_size"`、`"enable_hdr"`、`RenderGameplay.COMMON`、`_cur_conf_gameplay`、`get_gameplay_conf` | 进玩法场景按 `Gameplay` 类型取配置，对 `shadowmap_size / enable_hdr` 等键做类型归一（dict/tuple/list/int），再 `apply_render_detail_conf`。 |

**`apply_u5_csm_config` 的字段与常量（字符串/数值都来自常量表）**

- 基础：`csm_config`、`shadowmap_size`（取 `csm_shadowmap_size[render_quality]`）、`layerCount`、`filterPixels = 16.0`、`nearShadowFade`（附近常量 `-2.0 / -1.0`）、`farShadowFade`（`10.0 / 20.0`）、`atlasWidth / atlasHeight`、`csm_use_texture_array`、`enable_csm_with_refresh`；断言 `AssertionError` 防配置错；`RenderGameplay._cur_conf_gameplay` / `GAG.FARM_SHADOW_NEAR_END_DISTANCE` 有专门分支。
- 4 层通用键（`layers[0..3]`）：`splitMode`、`startDistance`、`endDistance`、`useFixedZRange`、`fixedZRangeMinValue`、`includeAllFlag`、`includeAnyFlag`、`includeNoneFlag`、`shadowDistanceStartScale`、`shadowDistanceEndScale`、`uvScale`、`uvOffset`；第 0 层另有 `center`、`radius`。
- 常量池：层间距离 `8.0 / 25.0 / 80.0 / 200.0`；范围相关 `5.0 / 100.0 / 200.0`；距离缩放 `0.4 / 1.0 / 1.8 / 3.0`；UV 缩放 `2.0 / 3 / 0.5 / 4 / 4.0`；`filterPixels=16.0`；`layers[%d].endDistance` 用于批量改层；`-1 / 0 / 1 / 2 / 3 / 4 / 22` 为总数/索引类常量。
- 结束后让 `_apply_ugc_shadow_override` 或 `enable_csm_with_refresh` 生效。

### 4.3 后处理

| 函数（行号） | 常量 / 引用 | 行为（推断） |
|---|---|---|
| `apply_postprocess_detail_conf(self, data)`（1749，107 B） | `"enable_bloom"`、`"hdr"`、`"enable_godray"`、`"sun_shafts"`、`detail_postprocess_configs.setdefault` | 读当前画质配置的 4 个开关，写进 `detail_postprocess_configs`（缺省用 `setdefault` 补默认）。 |
| `set_postprocess_limit(self, view_id)`（1080，159 B） | `detail_postprocess_configs`、`default_postprocess_configs`、`world.set_post_effect_active`、`iteritems`、`False` | 遍历后处理效果表，按当前画质对 `world` 逐个 `set_post_effect_active(name, bool)`（关闭/开启）；效果名来自初始化默认表 `hdr / rgb_split / dark_corner / image_block / radial_blur`。 |

### 4.4 贴图与纹理预算

| 函数（行号） | 关键字段 / 常量 | 行为（推断） |
|---|---|---|
| `_set_texture_budget(self, config)`（286，423 B） | 字段 `use_texture_budget / use_effect_texture_budget / texture_budget / extra_score_dist / min_mip / min_size`、`20251113`、`-1`、`1024`、`CrashHunterHelper/CrashHunterBindCondition`、`get_texture_budget_info`、`logger.info("get_texture_budget_info: %s")` | 把一份预算配置下发给 `render`：`set_use_texture_budget`、`set_use_effect_texture_budget`、`set_texture_budget`、`set_texture_budget_extra_score_dist`、`set_texture_budget_min_mip`、`set_texture_budget_min_size`；版本 `20251113` 向上做 CrashHunter 绑定，最后打日志。 |
| `set_default_texture_budget(self, config, apply)`（316，33 B） / `restore_default_texture_budget`（321，30 B） / `set_temprary_texture_budget`（325，15 B） | `default_texture_budget_config`、`apply` | 默认预算/恢复默认/临时预算三个包装，最终都走 `_set_texture_budget`。 |
| `set_texture_skip_level(self, force)`（460，72 B） | `IS_SMALL_MEMORY_DEVICE`、`OPT32_LOW_MIPMAP_ALWAYS`、`cur_texture_skip_level`、`render.set_texture_skip_level` | 小内存设备或 `OPT32_LOW_MIPMAP_ALWAYS` 命中时强制贴图跳过等级 `1`，否则用 `force`/当前值；记录 `cur_texture_skip_level`。 |
| `set_texture_skip_level_zero`（449，45 B） / `reset_texture_skip_level`（454，66 B） | `force` 常量 `0` / `cur_texture_skip_level` | 前者强制把跳过等级设 0；后者恢复成记录的 `cur_texture_skip_level`。 |
| `set_unload_text_parems_before_loading(self, map_id, match_type, btl_world_type)`（468，111 B） | `OPT32_NO_NORMAL_ALWAYS`、`is_run_on_editor`、`LOAD_TEXTURE_PARAMS`、`UNLOAD_TEXTURE_PARAMS`、`UNLOAD_TEXTURE_PARAMS_STRICT`、`UNLOAD_TEXTURE_PARAMS_STRICT_MAP_IDS` | 进图前按地图 id / 关卡类型决定卸载纹理参数策略（普通/严格/按 MapIds 白名单），调 `render.set_unload_texture_params`。 |
| `set_model_min_lod(self, lod_min)`（906，69 B） | `LODProfile`、`min_lod_conf`、`"set_min_level"`、`0`、`set_global_model_min_lod` | 写世界 LODProfile 的最小 LOD 等级并全局应用。 |
| `set_min_lod_config(self, lod_conf)`（912，36 B） | `RenderQualityType.MIN_LOD`、`min_lod_conf` | 按各 `RenderQualityType` 的 `MIN_LOD` 映射批量调用 `set_model_min_lod`。 |
| `get_render_quality_min_lod(self, render_quality)`（916，37 B） | `min_lod_conf.get`、默认 `0` | 取某画质档的最小 LOD。 |

### 4.5 剔除 / LOD / 视距

| 函数（行号） | 常量 / 引用 | 行为（推断） |
|---|---|---|
| `get_model_culling_param(self, map_id, map_data)`（943，253 B） | 三套四元组 `(0.003, 0.005, 30, 200)`、`(0.009, 0.01, 30, 50)`、`(0.0, 0.0, 30, 50)`；`MODEL_CULLING_PARAM_FIX_VERSION`、`"create_version"`、`desc_data.get`、`Globals.cur_match_map_id / c_hero / _battle_world`；内嵌 `get_value(list,index)` 做 `max(0, min(len-1, index))` | 按 `model_culling_level` 取模型距离剔除四元组；老/新地图用 `create_version` 与 `FIX_VERSION` 区分，地图 `desc_data` 可覆盖；内部对下标做越界钳制。 |
| `get_sfx_culling_param(self)`（933，76 B） | 默认 `(0.0, 50, 50)`；`view_distance`、`view_distance_randomized`、`getattr` | 特效剔除参数，受视距与 AB 随机化影响，默认值兜底。 |
| `enable_obj_aabb_cull(self, enable)`（998，288 B） | `default_render_quality`、`ScoreLevelEnum.VERY_LOW`、`is_in_hall`、`_is_tps_gameplay`、`10000 / 30 / 0.05 / 0.051 / 100`、`ModelFlag.CHAR / OMIT_MODEL_AABB_CULLING`、`enable_sfx_aabb_culling2 / enable_model_aabb_culling2` | 大厅/玩法/TPS、画质为 `VERY_LOW` 等分支下决定是否开模型/特效 AABB 剔除与角色剔除开关；用 `get_sfx_culling_param / get_model_culling_param` 取阈值。 |
| `set_foliage_batch_culling(self, enable)`（1014，225 B） | `FoliageCluster`、`enable_global_ratio_culling`、`0.05 / 0.051 / 100 / 30`、`0.0175`、`99999`、`ratio_culling_threshold`、`distance_culling_threshold`、`enable_ratio_culling` | 植被批量剔除：按画质（含 `VERY_LOW`、小内存）对 `FoliageCluster` 设置比例/距离阈值；默认阈值为 `0.05/0.051/100/30`，`0.0175`、`99999` 属特殊/关闭分支。 |
| `set_aabb_culling_enable(self, open)`（1044，66 B） | `disable_optimize`、`_update_skeleton_distances`、`world.set_skeleton_distances` | 总开关：`open=False` 时走 `disable_optimize`；否则 `enable_obj_aabb_cull(True)` 并重算骨骼距离。 |
| `_update_skeleton_distances(self)`（1165，329 B） | 常量池 `100 / 30 / 0 / 1 / 50 / 25 / 80 / 20 / 120 / 0.5 / 3`；元组 `(100)`、`(50,100)`、`(25,50)`、`(80,100)`、`(20,50)`、`(120)`、`(80)`、`(80,120)`、`(0,0)`；`PLATFORM_ANDROID`、`frame_rate`、`render_quality`、`default_render_quality`、`ScoreLevelEnum.HIGH`、`skeleton_invisible_gray_hit`、`random.set_skeleton_invisible_update_interval` | Android 上按帧率/画质/默认画质档挑骨骼 LOD 距离并 `world.set_skeleton_distances`；`skeleton_invisible_gray_hit` 开关与随机更新间隔。 |
| `_update_visual_unit_lod_dist(self)`（1198，459 B） | 三元组池：`(100,150,300)`、`(80,120,300)`、`(250,500,1000)`、`(50,80,150)`、`(100,200,400)`、`(30,60,150)`、`(60,150,300)`、`(80,120,200)`、`(100,250,1000)`、`(120,200,300)`、`(50,120,200)`、`(0,0,0)`；`VisualMgr.SetCharVUnitLodDists / SetPhyVUnitLodDists / SetPhyVUnitSkipOptimizingMask / SetPhyVUnitInvisableTickDists(20/40)`；`ModelFlag.OMIT_VUNIT_OPTIMIZATION`；`frame_rate`、`render_quality`、`default_render_quality`、`HIGH`；常量 `-1, 30, 0, 1, 2` | 角色/物理单位三档 LOD 距离，按平台（Android/iOS/PC）、帧率、画质选择不同三元组，支持 `OMIT_VUNIT_OPTIMIZATION` 跳过；额外设置不可见 tick 距离 `20/40`。 |
| `set_view_distance_params(self, mabca, lod_data, skeleton_dis)`（1034，101 B） | `ModelFlag.CHAR / OMIT_MODEL_AABB_CULLING`、`VisualMgr.SetCharVUnitLodDists`、`-1 / 0 / 1 / 2 / 3` | 直接把一组 AABB 参数/单位 LOD/骨骼距离下发给引擎，用于视距参数覆盖。 |
| `recover_view_distance_params`（1040，24 B） | `set_aabb_culling_enable(True)`、`_update_visual_unit_lod_dist` | 恢复默认：重开 AABB 剔除并重算单位 LOD 距离。 |
| `get_creature_far_cull(self)`（967，256 B） | `GameSetting.CreatureCullDistanceType`、`BASE_CULL_DIST`、`FADE_OFFSET`、`DESC_KEY`、`EDIT_MULT`、`VIEW_MULT`、`view_distance`、`max`、`_battle_world.map_data.desc_data` | 生物远距离剔除：基础距离 `110`、淡出偏移 `5`，按编辑档位倍率 × 游玩视距倍率计算，`max` 钳制；老地图无 desc 字段时用 `(110, 105)` 固定值。 |
| `set_view_distance(self, view_distance)`（921，63 B） | 范围 `0.5 ~ 20`；`randomize_view_distance_abtest`、`enable_obj_aabb_cull(True)`、`world.enable_sfx_static_bounding_box`、`enable_polytube_sfx_limit` | 视距倍率夹在 0.5–20；同步刷新 AABB 剔除、静态包围盒、polytube 特效上限。 |
| `randomize_view_distance_abtest(self)`（928，36 B） | `random.randint(0, 1)`、`-1`、`view_distance_randomized` | 按 AB 随机开关视距扰动（0/1 或 -1 关闭）。 |

### 4.6 特效开关 / 渲染管线 / 着色器缓存

| 函数（行号） | 关键引用 / 常量 | 行为（推断） |
|---|---|---|
| `check_use_render_graph(self)`（344，510 B） | `render.VERSION`、`use_render_graph`、`use_new_render_pipeline`、`20260319`、`-1`、`20260114 / 20260127 / 20260206`、`IS_PUBLISH_VERSION`、`OPEN_RDG`、`OPEN_NEW_RP`、`CrashHunterHelper`、`check_if_high_end_gpu` | 判断是否启用新渲染管线（Render Graph / New RP）：看引擎版本、两个开关属性、发布版标志、高端 GPU 白名单、CrashHunter 崩溃绑定与几个日期常量；返回布尔。 |
| `check_use_new_shader_cache(self)`（374，88 B） | `render.get_use_shader_cache_new_enable()`、`USE_NEW_SHADER_CACHE`、CrashHunter | 是否启用新着色器缓存开关，崩溃绑定后返回。 |
| `check_csm_use_texture_array(self)`（381，42 B） | `csm_use_texture_array`、`hasattr` | 检查引擎/渲染对象是否支持 CSM 纹理数组。 |
| `open_sfx_transient_buffer(self)`（386，36 B） | `client_consts.EFX_ENABLE`、`EFX_AVAILABLE`、`render.enable_sfx_use_transient_buffer` | EFX 可用时开启特效瞬态缓冲。 |
| `need_hide_role_sfx(self)`（2110，56 B） | `"Adreno (TM) 505"`、`"Adreno"`、`render_quality`、`3`、`True/False` | 特定 Adreno 505 + 画质档 3 时隐藏角色特效（规避机型问题）。 |
| `refresh_render_setting(self, apply_shader_quality)`（887，210 B） | `need_refresh_render_setting`、`_pending_shader_quality`、`csm_layers`、`is_ios_light_supported`、`set_max_shadow_quality`、`SHADOW_QUALITY_LEVEL`、`_pending_shader_quality`、`set_shader_render_quality`、`SHADER_RENDER_QUALITY`、`set_sfx_render_level`、`SFX_RENDER_LEVEL`、`enable_shadowmap`、常量 `0` | 按当前画质刷新引擎级后处理/特效/阴影/着色器档位（`SHADOW_QUALITY_LEVEL / SHADER_RENDER_QUALITY / SFX_RENDER_LEVEL`），`need_refresh_render_setting` 与 `_pending_shader_quality` 做延迟生效。 |
| `set_render_quality(self, render_quality)`（859，337 B） | `enable_set_render_quality`、`get_msaa_num`、`set_msaa_sample_nums`、`delay_set_msaa`、`need_refresh_render_setting`、`refresh_render_setting`、`VisualMgr.SetRenderQuality`、`_update_skeleton_distances`、`_update_visual_unit_lod_dist`、`set_render_condition`、`set_model_min_lod`、`set_texture_skip_level`、`"force"`、`20 / 10 / 2` | 改画质总入口：先问 `enable_set_render_quality`；重设 MSAA、渲染质量（VisualMgr）、刷新 shader/sfx/shadow、重算骨骼与单位 LOD、最小 LOD、贴图跳过档；ElkLogger 记录 `render_quality`；返回值钳制用 `min`（常量 2/10/20）。 |
| `set_high_fps_enable(self, val, force)`（1111，151 B） | `FpsModeType`、`FPS_120`、`_high_fps_120`、`PC_VERSION`、`ALLOW_120_NON_PC`、`HIGH`、`_refresh_fps_set`、`check_high_fps_tips`、`set_msaa_sample_nums(get_msaa_num())` | 帧率档切换：写 `high_fps_enable` / `_high_fps_120`，非 PC 看 `ALLOW_120_NON_PC`；随后刷新帧率并重设 MSAA（高帧时降采样数），必要时弹高帧提示。**egg120 补丁改的 `_high_fps_120` 在这里被引用。** |
| `_refresh_fps_set(self, force)`（1124，323 B） | `get_phone_high_fps_limit`、`DEFAULT_FRAME_RATE`、`_fps_limit_disabled`、`VisualMgr.SetFPS`、`set_vsync`、`set_frame_limit`、`dynamic_frame_interval`、`set_frame_rate`、`set_frame_interval`、`_update_skeleton_distances / _update_visual_unit_lod_dist`、常量 `30 / 1.0 / 60 / 0` | 按 `high_fps_enable` 与 `get_phone_high_fps_limit()` 得 `fps_limit`（30/60/120），`VisualMgr.SetFPS` + 帧率/帧间隔/动态帧间隔；开关 vsync 与帧上限；同步骨骼与 LOD。**现有补丁三处（低 30 / 高 60 / `_high_fps_120`）就落在这条链路。** |
| `check_high_fps_tips(self)`（390，213 B） | `is_run_on_pc_editor`、`can_check_high_fps_tips`、`_hasbeen_high_fps_tips`、`render_quality`、`high_fps_enable`、`NewbieMgr.in_newbie_mgr`、`UI_HIGH_FPS_AND_QUAILTY_TIPS`、`confirm_desc`、`cancel_desc`、`MSG_BOX_CONFIRM / CANCEL` | 玩家开高帧时弹“高帧与画质”确认框；新手/大厅限制；确认回调 `set_conf_value(GameSetting.LocalSettingParam.RENDER_QUALITY, ...)`（常量 `1`）。 |

### 4.7 机型兼容特判

| 函数（行号） | 常量 / 引用 | 行为（推断） |
|---|---|---|
| `_try_enable_powervr_depth_attachment_fix(self)`（267，246 B） | `"PowerVR"`、`"Imagination"`、`"GL"`、`"1.15"`、`"6133110"`、`"25.1"`、`"6715691"`、`enable_powervr_depth_attachment_fix`、`"@" / "." / split / find` | 识别 PowerVR/Imagination GPU 与驱动版本，按 `1.15`（build 6133110）/`25.1`（build 6715691）两个版本段决定开/关深度附件修复。 |
| `try_fix_adreno_830_screen_flickering(self)`（2115，194 B） | `"Adreno (TM) 830"`、`"@"`、`"."`、`800`、`13`、`0.8`；内嵌 `restore_main_rt()` | Adreno 830 驱动版本 ≥ 800.13 时把 `redirect_scale` 临时降到 `0.8` 规避闪屏，`delay_exec` 后再 `restore_main_rt` 还原。 |
| `_try_enable_metal_background_resilience(self)`（247，289 B） | iOS / `PLATFORM_IOS`、`"Metal"`、`SetMetalBackgroundResilienceEnabled`、`IsMetalBackgroundResilienceEnabled`、`PatchConfig`、`urid/udid` 哈希、`1000`、`1`、`METAL_BACKGROUND_RESILIENCE` | iOS Metal 下按设备/配置打后台恢复补丁（按 udid 哈希取模 `1000` 灰度），CrashHunter 绑定保护，异常走 `sys.excepthook`。 |
| `enable_pcss_for_debug(self, enable)`（1234，56 B） | 仅 `PLATFORM_WIN32`、`SHADER_RENDER_QUALITY`、`0` | PC 调试用 PCSS 开关。 |
| `enable_csm_for_debug(self, enable)`（1243，68 B） | `world.get_active_scene`、`enable_csm`、`csm_layers`、`render_quality`、常量 `4 / 0` | GM 调试开/关级联阴影（`4` 层）。 |
| `debug_set_fps(self, val)`（1153，123 B） | 文档串 `" 临时debug "`、`VisualMgr.SetFPS`、`_update_skeleton_distances / _update_visual_unit_lod_dist`、`set_frame_rate / set_frame_interval`、`dynamic_frame_interval`、常量 `30 / 1.0 / 60 / -1` | GM 改帧率：直接 SetFPS，重置帧间隔，刷新 LOD/骨骼。 |
| `disable_all_optimize(self)`（1597，134 B） | `disable_optimize=True`、`set_aabb_culling_enable(False)`、`enable_sfx_static_bounding_box`、`enable_polytube_sfx_limit`、`_update_skeleton_distances / _update_visual_unit_lod_dist`、`get_models`、`set_far_cull`、常量 `0.05 / 20 / 0` | 一键关优化（排障）：关 AABB/特效/剔除，重算 LOD，并清掉场景模型 far cull。 |

### 4.8 光照贴图（按帧分摊）

| 函数（行号） | 关键引用 / 常量 | 行为（推断） |
|---|---|---|
| `import_lightmap_by_map_name_async(self, map_name, ...)`（1904，761 B） | 文档串 `"分帧加载版本的光照贴图导入方法"`、`lightmap_apply_data.json`、`need_check_child_unit_list`、`main_model`、`_unit_merge_models`、`sub_model`、`0.033`、`CallBack.register_repeat_timer`、`_async_lightmap_timer_id`、内嵌 `set_model_lightmap / process_model_batch / process_irv_lightmaps` | 异步分帧导入光照贴图：读索引 json，模型任务队列按批（timer 0.033 s 级）消费，逐模型套 `lightmap_info / packed_encode_scale` 的 4 分量数据；同时处理 IRV 的 `.shv` 覆盖（版本 `5200100`）；可中途 `_stop_async_lightmap_timer`。 |
| `_stop_async_lightmap_timer(self)`（2002，51 B） | `_async_lightmap_timer_id`、`CallBack.cancel_callback`、`-1` | 取消分帧 timer。 |
| `import_lightmap_by_map_name(self, map_name, ...)`（2009，882 B） | 同上加 `"\\"`、`is_run_on_pc_editor`、`get_irvs`、`relate_unit_id` | 同步一次性版本（编辑器/非分帧路径）：同一套 json 与 `.shv` 逻辑，直接遍历所有模型应用。 |
| `try_import_lightmap_for_single_model`（2074，240 B） / `import_lightmap_from_file`（2093，181 B） | `cached_lightmap_index_data`、`cached_hash_map_name`、`"lightmap_config_data"`、`"light_map_path"`、`"res/lightmap"` | 单模型光照贴图与从文件导入（编辑器替换路径 `\\` → `/`），最终回落到按地图名导入。 |

### 4.9 `GameSetting.py` 侧的联动（渲染执行入口）

- `exec_setting_render_quality` → `Globals.render_mgr.set_render_quality`；
- `exec_setting_scale_quality` → `set_redirect_scale`；
- `exec_setting_high_fps_mode` → `set_high_fps_enable(force)`；
- `exec_setting_view_distance` → `set_view_distance`。
- 设置项变化还会触发 `_battle_video_mgr.on_set_game_quality`、`client_set_render_quality`、`CrashHunterHelper` 绑定，即**从设置页改任何画质项，最终都会走 4.1–4.8 的对应函数**。

### 4.10 与 egg120 的接口（现状与候选）

| 方向 | 已在补丁中使用 / 仍是候选 | 说明 |
|---|---|---|
| 帧率 120 | 已用：`_high_fps_120`、`ALLOW_120_NON_PC`、`_refresh_fps_set`、`GameSettingHelper` 的 `FPS_MODE` 选项表 | 现有补丁的 4 个补丁点。 |
| 画质上限 | 候选：`get_phone_target_render_quality / get_phone_target_scale`、`enable_set_render_quality`、`get_android_default_render_quality` | 放开“只能比默认高一档”和非 Mali 等限制。 |
| 分辨率缩放 | 候选：`set_redirect_scale`（1680/1280/1000） | 强设渲染分辨率，可配合 `apply_main_rt_detail_conf`。 |
| 阴影 | 候选：`apply_shadow_detail_conf`、`apply_u5_csm_config`、`update_shadow_distance`、`apply_farm_shadow`、`is_global_vsm_enable` | 调层数/级联距离/贴图尺寸或全关。 |
| MSAA / HDR / 后处理 | 候选：`get_msaa_num`、`apply_main_rt_detail_conf`、`apply_u5_hdr_config`、`apply_postprocess_detail_conf`、`set_postprocess_limit` | 强制 0 采样、开关 bloom/godray。 |
| 视距 / 剔除 / LOD | 候选：`set_view_distance`、`ViewDistanceType`、`_update_visual_unit_lod_dist`、`_update_skeleton_distances`、`get_model_culling_param`、`get_creature_far_cull` | 视距上限 20 倍，或重算 LOD/剔除阈值。 |
| 贴图 | 候选：`_set_texture_budget`、`set_texture_skip_level`、`set_unload_text_parems_before_loading` | 预算、跳过等级、进图前卸载策略。 |
| 农场 | 候选：`FARM_FRAME_SHOW_TYPE`、`FARM_SHADOW_DISTANCE`、`apply_farm_shadow`、`FARM_FRAME_RATE_LIMIT_*` | 农场独立帧率/阴影档。 |
| 管线 / 缓存 | 候选：`check_use_render_graph`、`check_use_new_shader_cache`、`reapply_render_quality_in_scene` | 新渲染管线/着色器缓存开关（风险较高，崩溃绑定多）。 |

**边界与未验证项**

- 只到脚本（Python 字节码）层：bindict 的 `.bin` 数据（各机型推荐档、`rank` 评分表、`ram_*` 阈值、`android_fps_limit_data`）没有解码，具体某台设备拿到的默认档位需要运行时读 bindict 或 `qaperf` 返回。
- NeoX Python 使用自定义 opcode + 超指令，`uncompyle6` 无法直接反编译（遇到 `179/187/170` 等未知码），因此上面行为是按 `co_names / co_varnames / co_consts` 与调用关系推断的，**没有逐条反汇编验证分支顺序与边界条件**。
- 122 条非 pyc 条目未分析（推测是二进制资源）。

## 五、性能监控埋点（performance_monitor.py）

`cpu_ms`、`gpu_ms`、`get_gpu_frame_time`、`get_logic_exec_time`、`get_render_exec_time`、`draw_calls`、`unit_count`、`creature_count`、`sfx_count`、`model_faces`、`physic_faces`、`memory_bytes` / `memory_used`、`server_memory_bytes`、`ping_ms`、`network_quality`、`download/upload_bytes_per_second`、`LOSS_WINDOW_SEC` 等（用于性能上报，不是优化本身）。

## 六、egg120 后续可能用到的候选点（本次未改）

| 方向 | 函数 / 常量 | 说明 |
|---|---|---|
| 帧率 | `_high_fps_120`、`ALLOW_120_NON_PC`、`_refresh_fps_set`、`get_phone_high_fps_limit`、`FPS_MODE` 选项表 | 120 帧已由现有补丁实现；其余为框架入口 |
| 画质上限 | `get_phone_target_render_quality`、`get_phone_target_scale`、`enable_set_render_quality`、`get_android_default_render_quality` | 默认画质与「可上一档」的设备限制 |
| 分辨率缩放 | `set_redirect_scale`（1680 / 1280 / 1000） | 对应 SCALE_QUALITY 三档 |
| 阴影质量 | `apply_shadow_detail_conf`、`apply_u5_csm_config`、`update_shadow_distance`、`apply_farm_shadow` | shadowmap 尺寸 / VSM / 级联层数与距离 |
| MSAA / HDR / 后处理 | `get_msaa_num`、`apply_main_rt_detail_conf`、`apply_postprocess_detail_conf` | MSAA 0/2/4、bloom、godray 等 |
| 视距 | `set_view_distance`、`ViewDistanceType` 5 档 | 超远/远/中/近/超近 |
| 剔除 / LOD | `_update_visual_unit_lod_dists`、`get_model_culling_param`、`get_sfx_culling_param` | 单位 LOD、模型/特效剔除阈值 |
| 农场 | `FARM_FRAME_SHOW_TYPE`、`FARM_SHADOW_DISTANCE`、`FARM_FRAME_RATE_LIMIT_*` | 农场独立帧率/阴影 |

**边界与未验证项**
- 只到脚本（Python 字节码）层：bindict 的 `.bin` 数据（各机型推荐档、fps_limit 表、device score 表）没有解码，具体某台设备拿到的默认档位需要运行时读 `qaperf` 返回或 bindict。
- 未用动态调试核对每个函数运行时是否被调用/实际生效值；同名设置项的展示文案由游戏本地化文件决定，本报告不逐条翻译 UI 文案。
- 122 条非 pyc 条目未分析（推测是二进制资源）。
