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

## 三、设备分档：默认画质从哪来

- **设备评分**：`get_android_score()`（0..100）→ `get_score_level()`，阈值 **93 / 88 / 78** → `ScoreLevelEnum` 0..3；另有 `get_device_abtype()`（`DeviceABType` 0/1/2，A/B 分组）。
- **内存分档**：`get_memery_default_render_quality()`（读 `ram_render_quality_data` / `ram_scale_quality_data`）+ `IS_SMALL_MEMORY_DEVICE` / `check_is_small_memory_device`。
- **分档→默认画质**：`get_android_default_render_quality()` 的 `(render, scale)` 映射为 0→(0,0)、1→(1,1)、2→(2,2)、3→(3,2)；`get_android_default_quality_by_device()` 读 `device_render_default_conf_data` 的 `render_quality_%d` / `scale_quality_%d`。
- **云推荐画质**：`request_recommend_device_conf()` 按 `udid/device_model/channel` 请求 `https://qaperf.nie.easebar.com/get_device_conf/u5na?...`（内网 `http://42.186.110.46:9998`），`on_cloud_device_conf_arrived` 回填 `render_quality_N` / `scale_quality_N`；`get_cloud_recommend_quality()` 读取。`on_device_performance_cb`（`CutoutScreenHelper` 回调，含 `no_quarity_device_type`）处理设备性能事件。
- **高端 GPU 名单**（`check_if_high_end_gpu` 常量）：Adreno 840/830/829/825/820/750、ARM Immortalis-G925、Mali-G720/G710、Apple M5/M4/M3/M2 GPU、Apple A19 Pro/A19/A18 Pro/A18/A17 Pro/A17/A16。
- **华为渠道低分**：`upload_huawei_device_quality`（`huawei_device_quality_low_data`，`is_very_low_score_level`）。

## 四、渲染侧「自动优化」清单（RenderManager.py）

**分辨率 / RT / MSAA / HDR**
- `set_redirect_scale`：分辨率档 → 目标渲染宽 1680 / 1280 / 1000。
- `apply_main_rt_detail_conf`：`render_scale`、`msaa_samples`（0 / 2 / 4）、`enable_hdr`。
- `get_msaa_num`：按 GPU 厂商（`Mali`/`Maleoon 910`/`Adreno (TM)`/`MUMU`）与型号/版本阈值决定 MSAA 采样（0/2/4 或关闭）。
- `apply_u5_hdr_config`（`enable_hdr`）、`enable_gl_separate_resolve`、`enable_gl_share_context`。
- `get_phone_target_render_quality`（注释：支持的画质，默认限制画质上一档）、`get_phone_target_scale`、`enable_set_render_quality`（含 Mali 型号解析：`-`/`MP`/`T`/`800` 等分支）。

**阴影**
- `apply_shadow_detail_conf`：`shadowmap_size`、`enable_vsm`。
- `apply_u5_csm_config`：`csm_config` 级联，`layerCount` 0..4，各层 `splitMode` / `startDistance` / `endDistance` / `useFixedZRange` / `fixedZRangeMinValue` / `uvScale` / `uvOffset`，`nearShadowFade`、`filterPixels`，常量 16.0 / 8.0 / 200.0 等。
- `update_shadow_distance`（`farShadowFade` 10.0 → 20.0）、`update_shadow_radius`。
- `apply_farm_shadow` / `set_farm_shadow_mode`：农场阴影 `off` / `near` / `layerCount` 1~2、`layers[0].endDistance`。
- `_disable_main_light_shadow`、`is_global_vsm_enable`（3500 阈值）、`decal_is_available`。
- `reapply_render_quality_in_scene`：切场景时重下 shader 宏 `RENDER_QUALITY`、`CSM_ENABLE`、`SHADOW_MAP_ENABLE(_SOFT)`。

**后处理**
- `apply_postprocess_detail_conf`：`enable_bloom`、`hdr`、`enable_godray`、`sun_shafts`。
- `set_postprocess_limit`。

**贴图 / 材质**
- `set_texture_skip_level`（贴图跳过/降档，0/1）、`set_unload_text_parems_before_loading`（加载前卸载纹理参数）。
- `_set_texture_budget`：`use_texture_budget`、`texture_budget`、`min_mip`、`min_size`、`extra_score_dist`；另有 `default_texture_budget_config`、`USE_TEXTURE_BUDGET`。
- `set_model_min_lod` / `get_render_quality_min_lod` / `set_min_lod_config`。

**剔除 / LOD / 视距**
- `get_model_culling_param`：按档位 `(0.003, 0.005, 30, 200)` / `(0.009, 0.01, 30, 50)` / `(0.0, 0.0, 30, 50)`。
- `get_sfx_culling_param`：`(0.0, 50, 50)`；`enable_obj_aabb_cull`（0.05 / 0.051 / 100 / 30 等阈值）；`enable_ratio_culling` / `enable_global_ratio_culling`；`set_foliage_batch_culling`（`FoliageCluster`）；`set_aabb_culling_enable`。
- `_update_skeleton_distances`：骨骼 LOD 距离（100 / 25 / 50 / 80 / 120 …）。
- `_update_visual_unit_lod_dist`：单位 LOD 距离组（100/150/300、250/500/1000、50/80/150、50/120/200、100/250/1000 等）；`SetPhyVUnitInvisableTickDists`（20/40）。
- `get_creature_far_cull`：`CreatureCullDistanceType` 倍率（1.2 / 1.0 / 0.8 / 0.6 / 1.4，基准 110/105）。
- `set_view_distance`（0.5 ~ 20 倍频）、`set_view_distance_params` / `recover_view_distance_params`、`randomize_view_distance_abtest`（视距 A/B 扰动）。

**特效**
- `SFX_RENDER_LEVEL`、`SFX_CULLING_LEVEL_DATA`、`enable_polytube_sfx_limit`、`open_sfx_transient_buffer`。
- `need_hide_role_sfx`：`Adreno (TM) 505` 等机型隐藏角色特效。

**管线 / 着色器**
- `check_use_render_graph`（`use_render_graph` / `use_new_render_pipeline` 灰度窗）、`check_use_new_shader_cache`、`check_csm_use_texture_array`。

**机型兼容特判 / 修复**
- `_try_enable_powervr_depth_attachment_fix`（PowerVR / Imagination，GL 版本阈值 `1.15` / `25.1` 等 + 补丁号）。
- `try_fix_adreno_830_screen_flickering`（`Adreno (TM) 830`，GL 版本分界 `800`→`13`，调 0.8）。
- `_try_enable_metal_background_resilience`（Metal 后台恢复）。
- `apply_gpu_skin_conf` / `check_gpu_skin_compatability`（GL 4/3、GLES 2、Mali-T/Mali-G、`disable_persist_mapping`）。

**光照**
- `apply_lightmap`、`_async_lightmap_timer_id`（lightmap 分帧加载，帧预算 0.033）、`import_lightmap_by_map_name(_async)`、`try_import_lightmap_for_single_model`。

**调试开关**
- `disable_all_optimize`（一键关优化，0.05/20/0）、`enable_pcss_for_debug`、`enable_csm_for_debug`、`debug_set_fps`。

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
