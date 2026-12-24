# ⚠️ 免责声明 / DISCLAIMER

**在下载、安装、使用、复制、修改或分发本项目（下称「本项目」，包括 `eggy120` LSPosed 模块、
`module/` 与 `dist/` 下的源代码、构建产物、文档与脚本）之前，请逐字阅读本免责声明全文。
一旦你以任何方式获取、保留或使用本项目中的任何文件，即视为你已完整阅读、理解并不可撤销地
同意本免责声明的全部条款。如果你不同意其中任何一条（哪怕只是一句），请立刻停止使用并删除
你持有的全部副本。**

---

## 1. 仅供学习与研究

本项目仅供**个人学习、技术研究、交流与教育目的**使用，研究内容包括但不限于：游戏脚本文件
（NeoX 引擎的 `script.npk`）的格式结构分析、其自带字节码的解析、LSPosed 模块的开发与调试方法。
本项目**不提供任何游戏作弊、外挂、刷量、盗号、破解付费内容或破坏游戏公平性的能力**，也不
意图帮助任何人实施上述行为。

本项目作者与《蛋仔派对》及其开发商网易公司、发行运营方**没有任何关系**，不是官方工具，
也未获得官方任何形式的授权、认可或支持。

## 2. 第三方权利与知识产权

《蛋仔派对》、NeoX 引擎、`script.npk` 及其内所有脚本/资源/素材的著作权、商标权及其他一切合法权益
均归网易公司及相关权利人所有。本项目**不包含、不传播、不声称对上述游戏资源的任何权利**，
仅以技术研究的形式引用其公开可得的客户端文件的格式与结构。本项目对补丁脚本的演示仅用于说明
其实现原理。

若权利人认为本项目存在侵权之处，请通过仓库的 issue 或联系方式告知，作者将在核实后**第一时间
（通常 24 小时内）移除相关内容或整个仓库**。

## 3. 账号与使用风险（请务必知悉）

- 修改游戏客户端文件、使用 root、LSPosed / Xposed 等第三方框架修改游戏运行行为，**可能违反
  《蛋仔派对》的用户协议、服务条款与公平游戏规则**。
- 游戏方有权对检测到的异常环境或异常客户端采取包括但不限于**限制匹配、临时封禁、永久封禁
  账号**等措施。此类风险**由使用者本人独立承担**。
- 游戏每次更新、热更新、安全策略调整或检测手段升级，都可能使本项目的补丁失效、引发游戏崩溃、
  触发资源更新失败，甚至损坏本地脚本文件或存档。**作者不保证本项目在任何版本、任何设备、
  任何系统、任何环境下可用**。
- 本项目**没有经过**任何完整性测试或安全审计；请务必自行备份重要数据并对自己的账号负责。

## 4. 法律与合规

使用本项目可能受你所在国家或地区的法律、法规及游戏用户协议的约束。你应自行确认并遵守：
任何因违反当地法律法规、监管要求、游戏用户协议或第三方权利而产生的责任、损失或纠纷，
**均由使用者自行承担，作者不承担任何责任**。若相关法律法规禁止此类行为，请**不要使用本项目**。

## 5. 禁止商业化与滥用

未经作者书面许可，你**不得**：
1. 将本项目及其修改版用于任何商业用途、盈利活动、代练、工作室、售卖、付费下载、付费社群；
2. 将本项目用于制作、传播外挂、作弊工具、破解付费功能、绕过实名/防沉迷、破坏游戏公平性；
3. 删除、遮蔽或修改本免责声明及其他权利声明，或将其据为己有、冒充原创；
4. 以本项目名义对外声称获得任何官方授权、合作或认可。

转载、再分发本项目（含修改版）时，**必须完整保留本免责声明文件及 README 中的免责声明段落**。

## 6. 无任何担保（AS IS）

本项目按「现状」（AS IS）提供，不附带任何明示或默示的担保，包括但不限于：适销性、
特定用途适用性、不侵权、无错误、不中断、安全性、不损坏设备/数据/账号的担保。
作者不保证本项目能持续可用、不保证补丁一定生效、不保证你的账号/设备/数据不受影响。

## 7. 责任限制

在任何情况下，作者（含贡献者）均不对因使用或无法使用本项目而产生的任何直接、间接、偶然、
特殊、惩罚性或后果性损失（包括但不限于账号被封、虚拟财产损失、设备损坏、数据丢失、利润损失、
商誉损失、第三方索赔等）承担任何责任——**即使作者已被告知此类损害的可能性**。

## 8. 隐私与数据

本模块**不联网、不收集、不上传任何个人信息或设备信息**。它只会在检测到游戏启动时读取、并在需要时
改写游戏自身的外部数据目录（`/sdcard/Android/data/com.netease.party/files/NeoX/Documents/`）下的
`script.npk`，并在同目录写入 `.eggy120_cache`、`.eggy120_orig` 两个小文件用于缓存状态和恢复原始条目。
模块通过 LSPosed 框架加载，其日志由 LSPosed 自身的日志系统保存（`/data/adb/lspd/log/`）。

## 9. 未成年人

本项目不面向未成年人。未成年人**不得**独立使用本项目，监护人应当履行监护职责。
任何未成年人使用本项目产生的一切后果由其监护人承担。

## 10. 技术局限

本项目是一个**逆向分析的业余作品**，基于公开客户端版本的静态分析，没有源码、没有官方支持。
作者不对以下事项作任何承诺：补丁正确性、对系统稳定性无影响、随游戏更新持续适配、对
任何定制系统/内核/去广告模块的兼容性、绕过任何安全检测的能力（本项目**不提供**任何反检测
或绕过安全机制的功能，使用者自行配置的系统环境与本项目无关）。

## 11. 完整协议

本免责声明可能随项目更新而修订，最新版本以仓库内本文件为准。作者保留修改的权利。
若本免责声明的任何条款被认定为无效或不可执行，其余条款仍然完全有效。
作者对本免责声明拥有最终解释权——**但不必为此向你解释任何东西**。

---

## English Version (Summary)

**DISCLAIMER — READ CAREFULLY**

This project (`eggy120`, including its source code, build artifacts, documentation and scripts) is
provided **for personal study and technical research only**. It is **not affiliated with, endorsed
by, or supported by NetEase or the developers/publishers of "Eggy Party"**. It provides no cheating,
hacking, account theft, or paywall-bypass functionality and is not intended to undermine fair play.

**Risks**: Modifying client files, root, LSPosed/Xposed and similar frameworks may violate the game's
Terms of Service and may result in account restrictions or bans (temporary or permanent), game crashes,
update failures or data loss. **You assume all risks alone.** The project is provided **"AS IS"**,
with **no warranty of any kind** (express or implied), including merchantability, fitness for a
particular purpose, non-infringement, accuracy, availability or safety. In no event shall the authors
be liable for any damages of any kind, direct or indirect, arising out of or in connection with the
use of this project.

**Prohibited**: no commercial use, resale, paid distribution, boosting/account-services, gambling or
monetization; no use to build cheats, hacks, or to bypass real-name/anti-addiction or any safety
mechanism; no removal of this disclaimer or attribution.

**Legal**: You are solely responsible for complying with all applicable laws, regulations and
third-party rights in your jurisdiction. If such activities are illegal where you live, do not use it.
If you are a rights holder and believe this project infringes your rights, please contact the authors;
the content will be removed promptly (typically within 24 hours).

**Privacy**: This module does not connect to the network and does not collect or upload any personal
or device data. It only reads/writes the game's own external files (`script.npk` and two tiny cache
files next to it) and is loaded via LSPosed, whose logs are kept by LSPosed itself.

**By downloading, installing, using, copying, modifying or distributing this project, you acknowledge
that you have read, understood and irrevocably agreed to this entire disclaimer. If you disagree with
any part of it, stop using it immediately and delete all copies.**

---

*最后更新 / Last updated: 2026-12-24*
