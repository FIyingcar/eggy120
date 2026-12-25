# Third-Party Notices

本项目包含或借鉴以下第三方组件/项目；相应权利归原作者所有。

## Shizuku（RikkaApps）

- 项目：https://github.com/RikkaApps/Shizuku
- 许可：MIT License（API 库）/ Apache License 2.0（Shizuku 应用本体）
- 使用方式：
  - 通过其官方 API 库（Maven：`dev.rikka.shizuku:api` / `provider` / `aidl` / `shared` 13.1.5，MIT）接入外部授权：
    本 App 声明 `rikka.shizuku.ShizukuProvider` 与 `moe.shizuku.manager.permission.API_V23`，
    经 Shizuku 服务（用户授权后）以 shell/root 身份执行后端部署与保活命令。
  - 不再内置 ADB 客户端或 `libadb.so`；`AdbKey/AdbClient/AdbPairingClient/AdbMdns/PairingContext` 已从仓库移除。
- 说明：Shizuku API 的 AAR 仅用于构建期链接，类随 APK 一起打包（`rikka.shizuku.*`、`moe.shizuku.*` 原样保留类名）。

## 仅参考设计、未使用代码

- LADB（tytydraco/LADB）：GPL-3.0，仅参考其“内置 ADB 连接本机无线调试”的产品形态与配对窗口说明，未复制代码。
- 悟空 Wukong（linkecoding/wukong）：许可证未声明，仅参考其 `内置 ADB → app_process → shell 进程` 的架构与令牌思路，未复制代码。

## 构建期工具（不随 APK 分发）

- R8 / D8（Google）：用于 Java 字节码混淆与 dex 生成。
- Android SDK Build-Tools（aapt2 / zipalign / apksigner）：打包、对齐、签名。
- JDK 21：编译与运行构建工具。
