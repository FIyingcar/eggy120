package com.whale.eggy120;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.List;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * LSPosed 入口。
 *
 * 流程：
 *  1) 游戏启动早期（Application 创建前）尝试纯 Hook；当前版本没有 Java 层钩子点，回退到脚本补丁。
 *  2) 任何操作之前，先读游戏自己的运行日志（NeoX/log.txt）判断是否正在走资源更新流程：
 *     - 正在更新：不碰 script.npk（若当前文件是我们打过的补丁版，先还原成原版条目，否则更新收尾
 *       NpkPostStage 校验本地 npk 条目 md5 会失败）；起后台线程每 2 秒看一次日志，
 *       等更新流程结束后再等 5 秒（期间又开始更新就继续等），然后才注入补丁。
 *     - 不在更新：立即注入（写条目级备份 .eggy120_orig，写 .eggy120_cache）。
 *  3) 注入完成后起守卫线程，每 20 秒看一次：
 *     - 日志显示在更新 → 同上：先还原、等结束 +5 秒再注入；
 *     - 文件戳变了（热更替换了 script.npk）→ 等波形稳定后重打补丁；
 *     - 4 个补丁点全找不到 → 自刎归天（不写任何东西，线程退出）。
 *
 * 只读写游戏自己的外置数据目录，不需要 root，不 hook 任何游戏业务方法。
 */
public class XposedEntry implements IXposedHookLoadPackage {

    private static final String PKG = "com.netease.party";
    private static final String TAG = "eggy120";
    /** 补丁引擎版本：改补丁逻辑时 +1，旧缓存自动失效并重新适配 */
    private static final String CACHE_VER = "v3";
    /** 守卫轮询周期 */
    private static final long GUARD_INTERVAL_MS = 20000L;
    /** 发现文件变化后再等 1.2 秒复查大小/mtime，确认不是下载中途的半个文件 */
    private static final long GUARD_STABLE_WAIT_MS = 1200L;
    /** 等待更新结束期间的日志轮询间隔 */
    private static final long UPDATE_POLL_MS = 2000L;
    /** 更新流程结束后再宽限 5 秒才注入 */
    private static final long UPDATE_END_GRACE_MS = 5000L;
    /** 只读日志尾部这么多字节判断更新状态 */
    private static final int LOG_TAIL_BYTES = 32768;

    private static final String CACHE_NAME = ".eggy120_cache";
    private static final String BACKUP_NAME = ".eggy120_orig";
    private static final int BACKUP_MAGIC = 0x45474231; // "EGB1"

    /** 资源更新流程里的阶段名：日志里这些阶段还没 exit，就说明更新还在跑 */
    private static final String[] UPDATE_STAGES = {
            "PPKPrepareStage", "PPKPatchStage", "PPKPostStage",
            "NpkPrepareStage", "NpkPatchStage", "NpkPostStage",
            "DiffNpkPrepareStage", "DiffNPKPatchStage", "SmallPatchStage"
    };

    private static boolean done = false;
    /** 守卫已处理/见过的文件戳 "lastModified length" */
    private static volatile String guardStamp = null;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) throws Throwable {
        if (!PKG.equals(lp.packageName)) return;
        if (lp.processName != null && !PKG.equals(lp.processName)) return; // 只处理主进程
        if (done) return;
        done = true;
        // 优先尝试纯 Hook（运行时内存修改，不动任何文件）；当前版本没有 Java 层钩子点，
        // 如实返回 false，随后回退到脚本补丁。
        try {
            HookBridge.Attempt ha = HookBridge.attempt(lp.classLoader);
            XposedBridge.log(TAG + " hook attempt: hooked=" + ha.hooked + " detail=" + ha.detail);
            if (ha.hooked) return;
        } catch (Throwable t) {
            XposedBridge.log(TAG + " hook attempt err: " + t);
        }
        try {
            final File f = findScript();
            if (f == null) {
                XposedBridge.log(TAG + ": script.npk not found");
                return;
            }
            // ★ 任何操作之前先看日志：正在走资源更新流程就不碰文件，等更新结束 +5 秒再注入
            if (isPipelineBusy(f)) {
                XposedBridge.log(TAG + " startup: update pipeline active -> defer injection (wait finish +5s)");
                holdIfOurs(f);
                startWorker("eggy120-deferred", new DeferredTask(f));
                return;
            }
            NpkPatcher.Result r = doPatch(f, "startup");
            if (handleResult(r, f)) {
                startWorker("eggy120-guard", new GuardTask());
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + " err: " + t);
        }
    }

    /** 启动时正在更新：等更新结束 +5 秒后再注入，然后接守卫 */
    private static final class DeferredTask implements Runnable {
        private final File f;

        DeferredTask(File f) {
            this.f = f;
        }

        @Override
        public void run() {
            try {
                awaitUpdateEnd(f);
                XposedBridge.log(TAG + " deferred: update finished +5s grace -> inject");
                NpkPatcher.Result r = doPatch(f, "deferred");
                if (handleResult(r, f)) guardLoop();
            } catch (Throwable t) {
                XposedBridge.log(TAG + " deferred err: " + t);
            }
        }
    }

    private static final class GuardTask implements Runnable {
        @Override
        public void run() {
            guardLoop();
        }
    }

    private static void startWorker(String name, Runnable r) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        t.start();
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

    // ------------------------------------------------------------------ 更新流程检测

    /** 游戏自己的运行日志（NeoX/log.txt）里有更新阶段的状态行 */
    private static File gameLog(File script) {
        return new File(script.getParentFile().getParentFile(), "log.txt");
    }

    private static String readTail(File f, int max) {
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(f, "r");
            long len = raf.length();
            int n = (int) Math.min(len, max);
            byte[] b = new byte[n];
            raf.seek(len - n);
            raf.readFully(b);
            return new String(b, StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "";
        } finally {
            if (raf != null) try { raf.close(); } catch (Throwable ignored) {}
        }
    }

    private static boolean isUpdateStage(String stage) {
        for (String s : UPDATE_STAGES) {
            if (s.equals(stage)) return true;
        }
        return false;
    }

    /**
     * 日志尾部「最后一条更新阶段的记录」是什么状态：
     *  - enter / jump_next / goto_stage → 该阶段还在跑，更新进行中；
     *  - exit → 更新阶段已经走完；
     *  - 日志尾部窗口内根本没有更新阶段记录 → 不在更新。
     * 日志行格式：
     *   [18:05:40.434] M [SCRIPT] 2026-12-24 18:05:40,434 -  - NpkPostStage - INFO - enter
     *   [18:05:13.072] M [SCRIPT] ... - PPKPatchStage - INFO - exit
     */
    static boolean isPipelineBusy(File script) {
        File log = gameLog(script);
        if (!log.exists()) return false;
        String tail = readTail(log, LOG_TAIL_BYTES);
        if (tail.length() == 0) return false;
        String[] lines = tail.split("\n");
        for (int i = lines.length - 1; i >= 0; i--) {
            String l = lines[i];
            int p = l.indexOf(" - INFO - ");
            if (p < 0) continue;
            String before = l.substring(0, p);
            int sp = before.lastIndexOf(" - ");
            if (sp < 0) continue;
            String stage = before.substring(sp + 3).trim();
            if (!isUpdateStage(stage)) continue;
            String action = l.substring(p + " - INFO - ".length()).trim();
            if (action.startsWith("enter") || action.startsWith("jump_next") || action.startsWith("goto_stage")) {
                return true;
            }
            if (action.startsWith("exit")) {
                return false;
            }
            // 其它是阶段内部的数据日志（base_ppk_item / diff npk cached bytes 之类），跳过往前找
        }
        return false;
    }

    /** 阻塞等待更新流程结束；结束后再等 5 秒，期间若又开始更新则继续等 */
    static void awaitUpdateEnd(File script) throws InterruptedException {
        while (true) {
            while (isPipelineBusy(script)) Thread.sleep(UPDATE_POLL_MS);
            Thread.sleep(UPDATE_END_GRACE_MS);
            if (!isPipelineBusy(script)) return;
        }
    }

    // ------------------------------------------------------------------ 备份 / 还原

    /** 条目级备份：把这次真正改写的条目的原始字节存到 .eggy120_orig，更新前好还原 */
    static void writeBackup(File script, List<Object[]> backups) {
        File dir = script.getParentFile();
        File b = new File(dir, BACKUP_NAME);
        File tmp = new File(dir, BACKUP_NAME + ".tmp");
        try {
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(tmp)));
            try {
                out.writeInt(BACKUP_MAGIC);
                out.writeInt(backups.size());
                for (Object[] e : backups) {
                    int off = ((Integer) e[0]).intValue();
                    byte[] data = (byte[]) e[1];
                    out.writeInt(off);
                    out.writeInt(data.length);
                    out.write(data);
                }
            } finally {
                out.close();
            }
            if (!tmp.renameTo(b)) {
                if (b.exists()) b.delete();
                if (!tmp.renameTo(b)) {
                    tmp.delete();
                    throw new IOException("backup rename failed");
                }
            }
            XposedBridge.log(TAG + " backup written: " + backups.size() + " entries");
        } catch (Throwable t) {
            XposedBridge.log(TAG + " backup err: " + t);
            try { tmp.delete(); } catch (Throwable ignored) {}
        }
    }

    /** 用备份的原字节把被改的条目原地写回去（长度/偏移/其它字节都不变） */
    static boolean restoreBackup(File script) {
        File b = new File(script.getParentFile(), BACKUP_NAME);
        if (!b.exists()) {
            XposedBridge.log(TAG + " restore: backup missing");
            return false;
        }
        DataInputStream in = null;
        RandomAccessFile raf = null;
        try {
            in = new DataInputStream(new BufferedInputStream(new FileInputStream(b)));
            if (in.readInt() != BACKUP_MAGIC) {
                XposedBridge.log(TAG + " restore: bad backup magic");
                return false;
            }
            int n = in.readInt();
            raf = new RandomAccessFile(script, "rw");
            for (int i = 0; i < n; i++) {
                int off = in.readInt();
                int len = in.readInt();
                if (len <= 0 || len > (1 << 24) || off < 0 || (long) off + len > raf.length()) {
                    XposedBridge.log(TAG + " restore: bad entry off=" + off + " len=" + len);
                    return false;
                }
                byte[] data = new byte[len];
                in.readFully(data);
                raf.seek(off);
                raf.write(data);
            }
            return true;
        } catch (Throwable t) {
            XposedBridge.log(TAG + " restore err: " + t);
            return false;
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
            if (raf != null) try { raf.close(); } catch (Throwable ignored) {}
        }
    }

    /**
     * 更新流程中若当前 script.npk 正是我们打过的补丁版（cache 命中），先还原原版条目再让游戏去更新，
     * 否则游戏收尾阶段校验本地 npk 条目 md5 会对不上。
     */
    private static void holdIfOurs(File f) {
        File cache = new File(f.getParentFile(), CACHE_NAME);
        boolean ours = false;
        try {
            ours = cache.exists() && (CACHE_VER + " " + stamp(f)).equals(readText(cache));
        } catch (Throwable ignored) {
        }
        if (!ours) return;
        boolean ok = restoreBackup(f);
        try { cache.delete(); } catch (Throwable ignored) {}
        XposedBridge.log(TAG + " hold: restored original entries before update, ok=" + ok);
    }

    // ------------------------------------------------------------------ 打补丁

    private static String logResult(String prefix, NpkPatcher.Result r, long cost) {
        return TAG + " " + prefix + ": changed=" + r.changed + " foundRender=" + r.foundRender
                + " foundSetting=" + r.foundSetting + " renderOk=" + r.renderOk + " settingOk=" + r.settingOk
                + " foundPoints=" + r.foundPoints + " note=" + r.note + " cost=" + cost + "ms";
    }

    /**
     * 打一次补丁：cache 命中直接跳过；否则 patchFileSafe（copy→patch→rename 原子替换），
     * 成功真正改写了条目就把被改条目的原始字节记进备份。返回 null 表示跳过。
     */
    private static NpkPatcher.Result doPatch(File f, String why) throws Exception {
        String s = stamp(f);
        File cache = new File(f.getParentFile(), CACHE_NAME);
        try {
            if (cache.exists() && (CACHE_VER + " " + s).equals(readText(cache))) {
                guardStamp = s;
                XposedBridge.log(TAG + " " + why + ": cache hit, skip");
                return null;
            }
        } catch (Throwable ignored) {
        }
        long t0 = System.currentTimeMillis();
        NpkPatcher.Result r = NpkPatcher.patchFileSafe(f);
        long cost = System.currentTimeMillis() - t0;
        XposedBridge.log(logResult(why, r, cost));
        if (r.changed && !r.backups.isEmpty()) writeBackup(f, r.backups);
        return r;
    }

    /** 处理一次补丁结果；返回 false 表示 4 个补丁点全没了，守卫该自裁退出 */
    private static boolean handleResult(NpkPatcher.Result r, File f) {
        if (r == null) return true;
        if (r.renderOk && r.settingOk) {
            try {
                writeText(new File(f.getParentFile(), CACHE_NAME), CACHE_VER + " " + stamp(f));
            } catch (Throwable t) {
                XposedBridge.log(TAG + " cache write err: " + t);
            }
            guardStamp = stamp(f);
            return true;
        }
        if (r.foundPoints == 0) {
            XposedBridge.log(TAG + " self-terminate: all 4 patch anchors missing after update (nothing written)");
            return false;
        }
        guardStamp = stamp(f);
        return true;
    }

    // ------------------------------------------------------------------ 守卫

    private static void guardLoop() {
        while (true) {
            try {
                Thread.sleep(GUARD_INTERVAL_MS);
            } catch (InterruptedException e) {
                return;
            }
            try {
                File f = findScript();
                if (f == null) continue;
                // ① 先看日志：游戏在走更新流程 → 还原我们的补丁、等更新结束 +5 秒再注入
                if (isPipelineBusy(f)) {
                    XposedBridge.log(TAG + " guard: update pipeline detected");
                    holdIfOurs(f);
                    awaitUpdateEnd(f);
                    XposedBridge.log(TAG + " guard: update finished +5s grace -> inject");
                    NpkPatcher.Result r = doPatch(f, "guard-after-update");
                    if (!handleResult(r, f)) return;
                    continue;
                }
                // ② 不在更新：文件戳没变就什么都不做
                String s = stamp(f);
                if (s.equals(guardStamp)) continue;
                // 文件变了（热更替换了 script.npk）：等 1.2 秒确认写稳，再确认一次不在更新
                Thread.sleep(GUARD_STABLE_WAIT_MS);
                if (!stamp(f).equals(s)) continue;
                if (isPipelineBusy(f)) continue; // 交给下一轮按更新流程处理
                XposedBridge.log(TAG + " guard: script.npk changed -> repatch");
                NpkPatcher.Result r = doPatch(f, "guard");
                if (!handleResult(r, f)) return;
            } catch (Throwable t) {
                XposedBridge.log(TAG + " guard err: " + t);
            }
        }
    }

    private static String readText(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[256];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), "UTF-8").trim();
        } finally {
            in.close();
        }
    }

    private static void writeText(File f, String s) throws Exception {
        FileOutputStream out = new FileOutputStream(f);
        try {
            out.write(s.getBytes("UTF-8"));
            out.getFD().sync();
        } finally {
            out.close();
        }
    }
}
