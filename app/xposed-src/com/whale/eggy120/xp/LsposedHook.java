package com.whale.eggy120.xp;

import android.content.Context;

import java.io.File;
import java.io.RandomAccessFile;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * LSPosed 通道（在游戏进程内运行）—— 零落盘、与 Shizuku 通道共用同一套规则与同一个补丁开关：
 *
 *  1) 不在游戏目录写任何文件（旧版的 .eggy120_orig / .eggy120_cache / .eggy120_tmp 一并删掉）；
 *     备份不落盘，需要还原时用 unpatch（反向还原回官方原版字节）就地改回。
 *  2) 开关：连本机回环端口 127.0.0.1:47321 问 App「补丁开关开了没」（App 里点「开始补丁 / 停止补丁」控制）。
 *  3) 任何操作前先读游戏日志 NeoX/log.txt 判断更新流程：
 *     - 更新中：若脚本是补丁版先 unpatch 还原，等更新结束 +5 秒再注入；
 *     - 不在更新：开关开着就补丁，关着则确保是原版（是补丁版就还原）后退出。
 *  4) 守卫线程每 20 秒一轮：开关关掉立即退出；更新中同 3)；文件戳变了（热更替换）等 1.2 秒稳定后重打；
 *     4 个补丁点全丢 → 停手。
 */
public final class LsposedHook {

    private static final String PKG = "com.netease.party";
    /** 与 App 侧 LoopServer 约定的本机回环端口 */
    private static final int TCP_PORT = 47321;

    private static final String[] LEGACY = {".eggy120_orig", ".eggy120_cache", ".eggy120_tmp"};

    private static final long GUARD_INTERVAL_MS = 20000L;
    private static final long STABLE_WAIT_MS = 1200L;
    private static final long UPDATE_POLL_MS = 2000L;
    private static final long UPDATE_GRACE_MS = 5000L;
    private static final int LOG_TAIL_BYTES = 32768;

    private static volatile boolean done = false;
    private static volatile String guardStamp = null;
    /** 最近一次问到的调优参数串（t= 行，格式同 NpkPatcher.Tune.key()）；App 那边改了调优会变 */
    private static volatile String lastTuneSpec = null;
    /** App 回复的缓存戳（c= 行："v4 <mtime> <size> <tune>"）；与当前脚本文件戳+调优串一致时说明磁盘上已是最新补丁 */
    private static volatile String lastCs = null;
    /** 上一次实际应用的调优参数串：变了说明用户在 App 里改了调优，要重新 apply 一次 */
    private static volatile String guardTune = null;
    /** 最近一次成功问到的开关值；App 短暂失联（90 秒内）时沿用，避免守卫误判成「关」把补丁还原掉 */
    private static volatile int lastKnown = -1;
    private static volatile long lastOkAt = 0L;

    private LsposedHook() {}

    /**
     * 由 XposedEntry 在游戏进程 loadPackage 阶段调用：
     * 挂 Application.onCreate 的 after 钩子（Application 的 Context 已 attach 好），拿到 Context 后干活。
     * （注意 Application 本身没有声明 attachBaseContext —— 那是 ContextWrapper 的方法，挂 Application 上会 NoSuchMethodError）
     */
    public static void onLoad(ClassLoader cl) {
        try {
            XposedHelpers.findAndHookMethod("android.app.Application", cl, "onCreate",
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                XposedBridge.log("e120dbg hook fired this=" + (param == null ? "null" : String.valueOf(param.thisObject)));
                                if (param == null || !(param.thisObject instanceof Context)) return;
                                final Context ctx = (Context) param.thisObject;
                                synchronized (LsposedHook.class) {
                                    if (done) return;
                                    done = true;
                                }
                                // 这里还在游戏主线程（Application.onCreate 里），绝不做重活：
                                // 解析/改写 75MB 脚本要好几秒，同步跑会把游戏启动卡住（曾触发 Crash Hunter 事件、启动停滞）。
                                // 整段 run() 丢到后台线程；后台通常 1~3 秒内干完，仍赶在 NeoX native 初始化读脚本之前。
                                Thread boot = new Thread(new Runnable() {
                                    @Override public void run() {
                                        try {
                                            LsposedHook.run(ctx);
                                        } catch (Throwable t) {
                                            XposedBridge.log("e120dbg run err: " + t);
                                        }
                                    }
                                }, "e120boot");
                                boot.setDaemon(true);
                                boot.start();
                            } catch (Throwable t) {
                                XposedBridge.log("e120dbg hook err: " + t);
                            }
                        }
                    });
            XposedBridge.log("e120dbg hooked Application.onCreate");
        } catch (Throwable t) {
            XposedBridge.log("e120dbg hook reg err: " + t);
        }
    }

    // ------------------------------------------------------------------ 主流程

    private static void run(Context ctx) {
        try {
            File f = findScript();
            XposedBridge.log("e120dbg run script=" + f);
            if (f == null) return;
            cleanLegacy(f);
            int st = queryState(ctx);
            XposedBridge.log("e120dbg state=" + st);
            if (st < 0) return; // 查不到开关（App 没跑/端口不通）：什么都不动
            boolean en = st == 1;
            if (isBusy(f)) {
                if (looksPatched(f)) safeUnpatch(f);
                if (en) startWorker(ctx, true);
                return;
            }
            if (!en) {
                if (looksPatched(f)) safeUnpatch(f);
                return;
            }
            // 快路径：App 通道刚把脚本打成本调优对应的补丁（cs 戳 = 文件 mtime+size+调优串），
            // 磁盘上的补丁已经是最新结果，不用再整包解析 75MB 脚本，直接进守卫。
            if (cacheMatches(f)) {
                guardTune = lastTuneSpec;
                guardStamp = stamp(f);
                XposedBridge.log("e120dbg fastpath");
                startWorker(ctx, false);
                return;
            }
            int r = apply(f);
            if (r == 1) return; // 4 个补丁点全丢：停手
            guardTune = lastTuneSpec;
            startWorker(ctx, false);
        } catch (Throwable ignored) {
        }
    }

    private static void startWorker(final Context ctx, final boolean afterUpdate) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    if (afterUpdate) {
                        File f0 = findScript();
                        if (f0 != null) awaitUpdateEnd(f0);
                        if (queryState(ctx) != 1) return;
                        File f = findScript();
                        if (f != null) {
                            int r = apply(f);
                            if (r == 1) return;
                        }
                    }
                    guardLoop(ctx);
                } catch (Throwable ignored) {
                }
            }
        }, "g" + Integer.toHexString((int) (System.nanoTime() & 0xFFFF)));
        t.setDaemon(true);
        t.start();
    }

    // ------------------------------------------------------------------ 守卫

    private static void guardLoop(Context ctx) {
        while (true) {
            try {
                Thread.sleep(GUARD_INTERVAL_MS);
            } catch (InterruptedException e) {
                return;
            }
            try {
                int st = queryState(ctx);
                if (st == 0) return; // 用户点了「停止补丁」：App 已还原原版，守卫退出
                if (st < 0) continue;
                // App 里改了调优：强制下一轮 apply 按新参数重打一次（与 120 帧补丁同一套守卫/缓存逻辑）
                String ts = lastTuneSpec;
                if (ts != null && !ts.equals(guardTune)) {
                    guardTune = ts;
                    guardStamp = null;
                }
                File f = findScript();
                if (f == null) continue;
                if (isBusy(f)) {
                    if (looksPatched(f)) safeUnpatch(f);
                    awaitUpdateEnd(f);
                    if (queryState(ctx) != 1) return;
                    int r = apply(f);
                    if (r == 1) return;
                    continue;
                }
                String s = stamp(f);
                if (s.equals(guardStamp)) continue;
                Thread.sleep(STABLE_WAIT_MS);
                if (!stamp(f).equals(s)) continue;
                if (isBusy(f)) continue;
                int r = apply(f);
                if (r == 1) return;
            } catch (Throwable ignored) {
            }
        }
    }

    /** 原地补丁（无临时文件、无备份、无 cache）：0=完成/已是最新，1=4 点全失（停手），2=失败 */
    private static int apply(File f) {
        try {
            // 调优参数来自 App 的回环回复（t= 行）；拿不到就用默认（等于游戏原版行为）
            NpkPatcher.tune = NpkPatcher.Tune.fromKey(lastTuneSpec);
            NpkPatcher.Result dry = NpkPatcher.patchFile(f, true);
            if (dry == null) return 2;
            if (dry.foundPoints == 0) return 1;
            if (!(dry.renderOk && dry.settingOk)) return 2;
            if (!dry.changed) {
                guardStamp = stamp(f);
                return 0;
            }
            NpkPatcher.Result r = NpkPatcher.patchFile(f, false);
            if (r != null && r.renderOk && r.settingOk) {
                guardStamp = stamp(f);
                return 0;
            }
            return 2;
        } catch (Throwable t) {
            return 2;
        }
    }

    private static boolean looksPatched(File f) {
        try {
            return NpkPatcher.looksPatched(f);
        } catch (Throwable t) {
            return false;
        }
    }

    private static void safeUnpatch(File f) {
        try {
            NpkPatcher.unpatchFile(f);
        } catch (Throwable ignored) {
        }
    }

    private static void cleanLegacy(File script) {
        File dir = script.getParentFile();
        if (dir == null) return;
        for (String n : LEGACY) {
            try {
                File x = new File(dir, n);
                if (x.exists()) x.delete();
            } catch (Throwable ignored) {
            }
        }
    }

    // ------------------------------------------------------------------ 开关 / 路径 / 日志

    /**
     * 问 App 补丁开关是否打开：1=开 0=关 -1=未知。
     * 走本机回环 socket 127.0.0.1:47321（不受包可见性限制，还能顺手让 App 记下「最近触发」）。
     * 网络调用必须在子线程跑（主线程直接连 127.0.0.1 会触发 NetworkOnMainThreadException），主线程最多等 700ms。
     */
    private static int queryState(Context ctx) {
        final int[] box = new int[]{-1};
        try {
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    box[0] = queryViaSocket();
                }
            }, "e120q");
            t.setDaemon(true);
            t.start();
            t.join(700);
        } catch (Throwable ignored) {
        }
        int r = box[0];
        long now = System.currentTimeMillis();
        if (r >= 0) {
            lastKnown = r;
            lastOkAt = now;
            return r;
        }
        if (lastKnown >= 0 && now - lastOkAt < 90000L) return lastKnown;
        return -1;
    }

    private static int queryViaSocket() {
        java.net.Socket s = null;
        try {
            s = new java.net.Socket();
            s.connect(new java.net.InetSocketAddress("127.0.0.1", TCP_PORT), 300);
            s.setSoTimeout(400);
            String req = "q\n";
            s.getOutputStream().write(req.getBytes("UTF-8"));
            s.getOutputStream().flush();
            byte[] buf = new byte[512];
            int n = s.getInputStream().read(buf);
            if (n > 0) {
                String r = new String(buf, 0, n, "UTF-8");
                int e = -1;
                lastCs = null;
                for (String ln : r.split("\n")) {
                    ln = ln.trim();
                    if (ln.startsWith("e=")) {
                        e = "1".equals(ln.substring(2).trim()) ? 1 : 0;
                    } else if (ln.startsWith("t=")) {
                        String t = ln.substring(2).trim();
                        if (t.length() > 0) lastTuneSpec = t;
                    } else if (ln.startsWith("c=")) {
                        lastCs = ln.substring(2).trim();
                    }
                }
                return e;
            }
        } catch (Throwable t) {
        } finally {
            if (s != null) try {
                s.close();
            } catch (Throwable ignored) {
            }
        }
        return -1;
    }

    private static File findScript() {
        String[] cands = {
                "/sdcard/Android/data/" + PKG + "/files/NeoX/Documents/script.npk",
                "/storage/emulated/0/Android/data/" + PKG + "/files/NeoX/Documents/script.npk",
                "/mnt/sdcard/Android/data/" + PKG + "/files/NeoX/Documents/script.npk",
        };
        for (String p : cands) {
            File f = new File(p);
            if (f.exists()) return f;
        }
        return null;
    }

    private static String stamp(File f) {
        return f.lastModified() + " " + f.length();
    }

    /** App 的 cs 缓存戳（"v4 <mtime> <size> <tune>"）是否正好对应这个脚本文件与当前调优串 */
    private static boolean cacheMatches(File f) {
        try {
            String cs = lastCs, ts = lastTuneSpec;
            if (cs == null || ts == null || ts.length() == 0) return false;
            String[] p = cs.trim().split(" ");
            if (p.length < 4 || !"v4".equals(p[0])) return false;
            if (!p[1].equals(String.valueOf(f.lastModified()))) return false;
            if (!p[2].equals(String.valueOf(f.length()))) return false;
            return p[3].equals(ts);
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean isBusy(File script) {
        File log = new File(script.getParentFile().getParentFile(), "log.txt");
        if (!log.exists()) return false;
        byte[] tail = readTail(log, LOG_TAIL_BYTES);
        if (tail == null || tail.length == 0) return false;
        return GuardLogic.isPipelineBusy(GuardLogic.tailText(tail, LOG_TAIL_BYTES), log.lastModified(), System.currentTimeMillis());
    }

    private static void awaitUpdateEnd(File script) {
        try {
            while (true) {
                while (isBusy(script)) Thread.sleep(UPDATE_POLL_MS);
                Thread.sleep(UPDATE_GRACE_MS);
                if (!isBusy(script)) return;
            }
        } catch (InterruptedException e) {
        }
    }

    private static byte[] readTail(File f, int max) {
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(f, "r");
            long len = raf.length();
            int n = (int) Math.min(len, max);
            byte[] b = new byte[n];
            raf.seek(len - n);
            raf.readFully(b);
            return b;
        } catch (Throwable t) {
            return null;
        } finally {
            if (raf != null) try {
                raf.close();
            } catch (Throwable ignored) {
            }
        }
    }
}
