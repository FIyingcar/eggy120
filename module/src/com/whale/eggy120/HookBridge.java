package com.whale.eggy120;

import java.lang.reflect.Method;

import de.robv.android.xposed.XposedBridge;

/**
 * 纯 Hook 路径（优先尝试）+ 回退判定。
 *
 * 思路：不改写任何脚本文件，靠 Xposed 在运行时钩住游戏的帧率/设置逻辑。
 *
 * 实测结论（蛋仔 1.0.312 / 2026-12）：
 *  - APK 的 17 个 dex 里只有渠道 SDK（支付/广告/推送/统计）和壳，没有游戏逻辑类；
 *  - 游戏逻辑全部跑在 libclient.so 里的 NeoX 魔改 Python 虚拟机上（脚本在 script.npk）；
 *  - 全部 dex 字符串扫描：不存在任何 fps / frameRate / 设置相关的 Java 桥或 JNI 方法。
 *  => Xposed 的 Java 方法钩子够不到 Python 层的 RenderManager / GameSettingHelper，纯 Hook 不成立。
 *
 * 这里保留一次真实探测：万一未来版本把帧率/设置逻辑搬到 Java 层（出现带 fps / frameRate /
 * highFps / setting 之类命名的类或方法），就启用 hook 分支；否则如实返回 false，由入口回退到脚本补丁。
 */
final class HookBridge {

    static final class Attempt {
        boolean hooked;
        String detail;
    }

    /** 可能是 Java 桥的类（当前版本全部不存在，将来出现时自动进入 hook 分支） */
    private static final String[] CANDIDATE_CLASSES = {
            "com.netease.cc.player.CCPlayer",
            "com.netease.neox.GameEngine",
            "com.netease.party.game.GameEngine",
            "com.netease.party.GameApplication",
    };

    private static final String[] TARGET_KEYWORDS = {
            "fps", "framerate", "frame_rate", "highfps", "high_fps", "frame_limit", "framelimit"
    };

    static Attempt attempt(ClassLoader cl) {
        Attempt a = new Attempt();
        if (cl == null) {
            a.detail = "classLoader=null";
            return a;
        }
        StringBuilder found = new StringBuilder();
        for (String cn : CANDIDATE_CLASSES) {
            Class<?> c;
            try {
                c = Class.forName(cn, false, cl);
            } catch (Throwable ignored) {
                continue; // 正常情况：这个类根本不在 dex 里
            }
            found.append(cn).append(": ");
            boolean any = false;
            try {
                for (Method m : c.getDeclaredMethods()) {
                    String n = m.getName().toLowerCase();
                    for (String k : TARGET_KEYWORDS) {
                        if (n.contains(k)) {
                            found.append(m.getName()).append(' ');
                            any = true;
                            break;
                        }
                    }
                }
            } catch (Throwable t) {
                found.append("methods-err(").append(t.getClass().getSimpleName()).append(") ");
            }
            if (!any) found.append("no-fps-method ");
        }
        if (found.length() == 0) {
            a.detail = "no java-level game class in app dex (logic is native NeoX python vm)";
            return a;
        }
        // 未来版本若真的出现候选 Java 类/方法，这里属于"有钩子可下"——但当前没有可验证的语义，
        // 不盲钩（钩错会把游戏改坏），记录发现并继续走脚本补丁。
        a.detail = "candidate classes but no verified hook semantics: " + found;
        XposedBridge.log("eggy120 hook probe: " + a.detail);
        return a;
    }
}
