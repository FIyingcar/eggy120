package com.whale.eggy120.xp;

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

/**
 * LSPosed 通道的补丁逻辑（在游戏进程内运行，等价于旧 LSPosed 模块的 XposedEntry）：
 *  1) 游戏启动早期（Application 创建前）同步读 script.npk 打补丁并写条目级备份 .eggy120_orig；
 *  2) 任何操作前先读游戏日志 NeoX/log.txt 判断资源更新流程：
 *     - 更新中：不碰文件（若当前文件是我们的补丁版先还原原版条目，避免 NpkPostStage 校验 md5 失败），
 *       等更新结束 +5 秒再注入；
 *     - 不在更新：立即注入（cache 命中则跳过）。
 *  3) 守卫线程每 20 秒一轮：更新中先还原再等结束 +5 秒；文件戳变了（热更替换）重打；
 *     4 个补丁点全丢 → 停手退出。
 *
 * 只读写游戏自己的外置数据目录；不 hook 任何游戏业务方法。
 */
public final class LsposedHook {

    private static final String PKG = "com.netease.party";
    /** 补丁引擎版本：改补丁逻辑时 +1，旧缓存自动失效并重新适配 */
    private static final String CACHE_VER = "v3";
    private static final long GUARD_INTERVAL_MS = 20000L;
    private static final long GUARD_STABLE_WAIT_MS = 1200L;
    private static final long UPDATE_POLL_MS = 2000L;
    private static final long UPDATE_END_GRACE_MS = 5000L;
    private static final int LOG_TAIL_BYTES = 32768;

    private static final String CACHE_NAME = ".eggy120_cache";
    private static final String BACKUP_NAME = ".eggy120_orig";
    private static final int BACKUP_MAGIC = 0x45474231; // "EGB1"

    private static final String[] UPDATE_STAGES = {
            "PPKPrepareStage", "PPKPatchStage", "PPKPostStage",
            "NpkPrepareStage", "NpkPatchStage", "NpkPostStage",
            "DiffNpkPrepareStage", "DiffNPKPatchStage", "SmallPatchStage"
    };

    private static boolean done = false;
    private static volatile String guardStamp = null;

    private LsposedHook() {}

    public static void onLoad(String processName) {
        if (done) return;
        done = true;
        try {
            final File f = findScript();
            if (f == null) return;
            if (isPipelineBusy(f)) {
                holdIfOurs(f);
                startWorker(new DeferredTask(f));
                return;
            }
            NpkPatcher.Result r = doPatch(f, "startup");
            if (handleResult(r, f)) startWorker(new GuardTask());
        } catch (Throwable ignored) {
        }
    }

    private static final class DeferredTask implements Runnable {
        private final File f;

        DeferredTask(File f) {
            this.f = f;
        }

        @Override
        public void run() {
            try {
                awaitUpdateEnd(f);
                NpkPatcher.Result r = doPatch(f, "deferred");
                if (handleResult(r, f)) guardLoop();
            } catch (Throwable ignored) {
            }
        }
    }

    private static final class GuardTask implements Runnable {
        @Override
        public void run() {
            guardLoop();
        }
    }

    private static void startWorker(Runnable r) {
        Thread t = new Thread(r, "g" + Integer.toHexString((int) (System.nanoTime() & 0xFFFF)));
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
        }
        return false;
    }

    static void awaitUpdateEnd(File script) throws InterruptedException {
        while (true) {
            while (isPipelineBusy(script)) Thread.sleep(UPDATE_POLL_MS);
            Thread.sleep(UPDATE_END_GRACE_MS);
            if (!isPipelineBusy(script)) return;
        }
    }

    // ------------------------------------------------------------------ 备份 / 还原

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
        } catch (Throwable t) {
            try { tmp.delete(); } catch (Throwable ignored) {}
        }
    }

    static boolean restoreBackup(File script) {
        File b = new File(script.getParentFile(), BACKUP_NAME);
        if (!b.exists()) return false;
        DataInputStream in = null;
        RandomAccessFile raf = null;
        try {
            in = new DataInputStream(new BufferedInputStream(new FileInputStream(b)));
            if (in.readInt() != BACKUP_MAGIC) return false;
            int n = in.readInt();
            raf = new RandomAccessFile(script, "rw");
            for (int i = 0; i < n; i++) {
                int off = in.readInt();
                int len = in.readInt();
                if (len <= 0 || len > (1 << 24) || off < 0 || (long) off + len > raf.length()) return false;
                byte[] data = new byte[len];
                in.readFully(data);
                raf.seek(off);
                raf.write(data);
            }
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
            if (raf != null) try { raf.close(); } catch (Throwable ignored) {}
        }
    }

    private static void holdIfOurs(File f) {
        File cache = new File(f.getParentFile(), CACHE_NAME);
        boolean ours = false;
        try {
            ours = cache.exists() && (CACHE_VER + " " + stamp(f)).equals(readText(cache));
        } catch (Throwable ignored) {
        }
        if (!ours) return;
        restoreBackup(f);
        try { cache.delete(); } catch (Throwable ignored) {}
    }

    // ------------------------------------------------------------------ 打补丁

    private static NpkPatcher.Result doPatch(File f, String why) throws Exception {
        String s = stamp(f);
        File cache = new File(f.getParentFile(), CACHE_NAME);
        try {
            if (cache.exists() && (CACHE_VER + " " + s).equals(readText(cache))) {
                guardStamp = s;
                return null;
            }
        } catch (Throwable ignored) {
        }
        NpkPatcher.Result r = NpkPatcher.patchFileSafe(f);
        if (r.changed && !r.backups.isEmpty()) writeBackup(f, r.backups);
        return r;
    }

    private static boolean handleResult(NpkPatcher.Result r, File f) {
        if (r == null) return true;
        if (r.renderOk && r.settingOk) {
            try {
                writeText(new File(f.getParentFile(), CACHE_NAME), CACHE_VER + " " + stamp(f));
            } catch (Throwable ignored) {
            }
            guardStamp = stamp(f);
            return true;
        }
        if (r.foundPoints == 0) return false;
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
                if (isPipelineBusy(f)) {
                    holdIfOurs(f);
                    awaitUpdateEnd(f);
                    NpkPatcher.Result r = doPatch(f, "guard-after-update");
                    if (!handleResult(r, f)) return;
                    continue;
                }
                String s = stamp(f);
                if (s.equals(guardStamp)) continue;
                Thread.sleep(GUARD_STABLE_WAIT_MS);
                if (!stamp(f).equals(s)) continue;
                if (isPipelineBusy(f)) continue;
                NpkPatcher.Result r = doPatch(f, "guard");
                if (!handleResult(r, f)) return;
            } catch (Throwable t) {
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
