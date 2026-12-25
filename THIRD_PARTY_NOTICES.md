# Third-Party Notices

本项目包含或借鉴以下第三方组件/项目；相应权利归原作者所有。

## Shizuku（RikkaApps）

- 项目：https://github.com/RikkaApps/Shizuku
- 许可：Apache License 2.0（全文见 https://www.apache.org/licenses/LICENSE-2.0 ）
- 使用方式：
  - `app/jniLibs/<abi>/libadb.so`：取自 Shizuku v13.6.0 发布 APK（`arm64-v8a / armeabi-v7a / x86 / x86_64`），
    用于 ADB 无线调试配对所需的 SPAKE2 原生实现（其 JNI 类名 `moe.shizuku.manager.adb.PairingContext` 保持不变）。
  - `app/src/moe/shizuku/manager/adb/PairingContext.java`：JNI 声明，对应上述库。
  - `AdbKey / AdbClient / AdbPairingClient / AdbMdns`（Java 改写）参考 Shizuku manager 的 Kotlin 实现
    （`moe.shizuku.manager.adb`），协议与编码逻辑保持一致。
- 说明：libadb.so 内含 BoringSSL（OpenSSL 派生，ISC 风格许可）与 AOSP adb 配对协议代码，均采用宽松许可。

## Android / AOSP adb 协议

- ADB 传输协议（CNXN/AUTH/OPEN/WRTE/OKAY/CLSE/STLS）、Android 公钥编码格式、
  Android 11+ 无线调试（TLS + SPARKE2 + pairing packet）来自 AOSP `platform/packages/modules/adb`
  （Apache License 2.0）。`AdbClient` 中的报文读写为独立 Java 实现。

## 仅参考设计、未使用代码

- LADB（tytydraco/LADB）：GPL-3.0，仅参考其“内置 ADB 连接本机无线调试”的产品形态与配对窗口说明，未复制代码。
- 悟空 Wukong（linkecoding/wukong）：许可证未声明，仅参考其 `内置 ADB → app_process → shell 进程` 的架构与令牌思路，未复制代码。

## 构建期工具（不随 APK 分发）

- R8 / D8（Google）：用于 Java 字节码混淆与 dex 生成。
- Android SDK Build-Tools（aapt2 / zipalign / apksigner）：打包、对齐、签名。
- JDK 21：编译与运行构建工具。
