package com.whale.eggy120;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.RandomAccessFile;

/**
 * App 侧补丁守卫：经 shell 后端读写游戏目录，逻辑与 LSPosed 模块一致。
 *  - 读日志判更新中 → 若是我们补丁版先还原原版条目；返回等待
 *  - 不在更新：cache 戳命中即跳过；否则复制→NpkPatcher→（真正改了）存加密备份→写回
 *  - 4 个补丁点全丢 → 停手（DEAD）
 */
final class GuardEngine {

    static final String GAME_PKG = "com.netease.party";
    static final String SCRIPT = "/sdcard/Android/data/" + GAME_PKG + "/files/NeoX/Documents/script.npk";
    static final String GAME_LOG = "/sdcard/Android/data/" + GAME_PKG + "/files/NeoX/log.txt";
    static final String CACHE_VER = "v4";
    private static final int LOG_TAIL_BYTES = 32768;

    static volatile String lastState = "IDLE";
    private static final Object LOCK = new Object();

    /** 旧版 LSPosed / 独立模块在游戏目录留下的痕迹文件（新版不再产生，启动时清理） */
    static final String[] LEGACY_FILES = {
            "/sdcard/Android/data/" + GAME_PKG + "/files/NeoX/Documents/.eggy120_orig",
            "/sdcard/Android/data/" + GAME_PKG + "/files/NeoX/Documents/.eggy120_cache",
            "/sdcard/Android/data/" + GAME_PKG + "/files/NeoX/Documents/.eggy120_tmp"
    };

    private GuardEngine() {}

    /** 补丁总开关（用户点「开始补丁」/「停止补丁」控制；Shizuku 通道与 LSPosed 通道共用这一个开关） */
    static final String STATE_NAME = Kv.FILE_NAME;

    static boolean isEnabled(Context ctx) {
        return "1".equals(Kv.get(ctx, "en", "0"));
    }

    static long seenAt(Context ctx) {
        try {
            return Long.parseLong(Kv.get(ctx, "ls", "0"));
        } catch (Throwable t) {
            return 0;
        }
    }

    static void setEnabled(Context ctx, boolean en) {
        Kv.put(ctx, "en", en ? "1" : "0");
    }

    static void setSeenAt(Context ctx, long ts) {
        Kv.put(ctx, "ls", String.valueOf(ts));
    }

    /** 清掉旧版模块在游戏目录里留的痕迹文件（.eggy120_orig/.eggy120_cache/.eggy120_tmp）；需要后端可用 */
    static void cleanLegacy(Context ctx) {
        try {
            ctx = ctx.getApplicationContext();
            BackendClient bc = BackendClient.open(ctx);
            if (bc == null || !bc.ping()) return;
            for (String p : LEGACY_FILES) {
                try {
                    bc.rm(p);
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
    }

    static String stampOf(long[] st) {
        return st[1] + " " + st[0];
    }

    static String cachedStamp(Context ctx) {
        // 缓存戳存 .s（Kv）：SharedPreferences 在本机不落盘，App 进程一重起缓存就空了，
        // 会导致每轮 tick 都重新复制 60MB 解析、更新期间每 20 秒重写一次脚本。
        return Kv.get(ctx, "cs", "");
    }

    static boolean cacheHit(Context ctx, String stamp) {
        return (CACHE_VER + " " + stamp + " " + tuneOf(ctx).key()).equals(cachedStamp(ctx));
    }

    private static void saveStamp(Context ctx, String stamp) {
        Kv.put(ctx, "cs", CACHE_VER + " " + stamp + " " + tuneOf(ctx).key());
    }

    /** 记住「这个文件戳已经确认过（原版/无需再动）」，更新期间同一文件戳不再重复复制检查 */
    private static void rememberUntouched(Context ctx, BackendClient bc) {
        try {
            long[] st = bc.stat(SCRIPT);
            if (st != null) Kv.put(ctx, "us", stampOf(st));
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------ 性能调优参数（存 .s，前缀 p.）

    private static int kvInt(Context ctx, String key, int def) {
        try {
            return Integer.parseInt(Kv.get(ctx, key, String.valueOf(def)).trim());
        } catch (Throwable t) {
            return def;
        }
    }

    static NpkPatcher.Tune tuneOf(Context ctx) {
        NpkPatcher.Tune t = new NpkPatcher.Tune();
        t.hdr = kvInt(ctx, "p.hdr", t.hdr);
        t.msaa = kvInt(ctx, "p.msaa", t.msaa);
        t.vsm = kvInt(ctx, "p.vsm", t.vsm);
        t.shadowDist = kvInt(ctx, "p.sd", t.shadowDist);
        t.shadowFade = kvInt(ctx, "p.sf", t.shadowFade);
        t.texLod = kvInt(ctx, "p.tl", t.texLod);
        t.texBudget = kvInt(ctx, "p.tb", t.texBudget);
        t.cullModel = kvInt(ctx, "p.cm", t.cullModel);
        t.cullSfx = kvInt(ctx, "p.cs", t.cullSfx);
        t.lodUnit = kvInt(ctx, "p.lu", t.lodUnit);
        t.lodSkel = kvInt(ctx, "p.ls", t.lodSkel);
        t.hideRole = kvInt(ctx, "p.hr", t.hideRole);
        t.fxTransient = kvInt(ctx, "p.tr", t.fxTransient);
        t.sfxTick = kvInt(ctx, "p.st", t.sfxTick);
        return t;
    }

    static String tuneGet(Context ctx, String key, String def) {
        return Kv.get(ctx, key, def);
    }

    static void tuneSet(Context ctx, String key, String val) {
        Kv.put(ctx, key, val);
    }

    /**
     * 参数改了之后重新打补丁：先用备份/反向还原回原版 → 清缓存戳 → 立刻按新参数重打一次。
     * （unsing 备份里存的是原版条目，重打后备份仍是原版，不会把备份冲成“带调优的版本”）
     */
    static String reapply(Context ctx) {
        // 必须与 tick() 共用 LOCK：两者都会改 static NpkPatcher.tune 并重打脚本，
        // 若各用各的锁并发跑，会把 tune 互相覆盖（打出来是默认调优，缓存戳却记成新参数）
        synchronized (LOCK) {
            ctx = ctx.getApplicationContext();
            if (!isEnabled(ctx)) return "STOPPED";
            try {
                BackendClient bc = BackendClient.open(ctx);
                if (bc == null || !bc.ping()) return "NO_BACKEND";
                // 连点调优时多个 reapply 会排队：如果脚本已经按当前 .s 打好（缓存戳一致、文件未变），
                // 直接跳过还原/重打，别让后面的排队请求再折腾一遍
                try {
                    long[] st = bc.stat(SCRIPT);
                    if (st != null && cacheHit(ctx, stampOf(st))) return "OK_CACHED";
                } catch (Throwable ignored) {
                }
                try {
                    restoreFromBackup(ctx, bc);
                } catch (Throwable ignored) {
                }
                clearStamp(ctx);
                NpkPatcher.tune = tuneOf(ctx);
                return tick(ctx);
            } catch (Throwable t) {
                return "ERR:" + t.getClass().getSimpleName();
            }
        }
    }

    private static void clearStamp(Context ctx) {
        Kv.put(ctx, "cs", "");
    }

    /** 轻量状态（不复制整包）：PATCHED / UNPATCHED / STOPPED / NO_BACKEND / NO_SCRIPT */
    static String status(Context ctx) {
        ctx = ctx.getApplicationContext();
        try {
            BackendClient bc = BackendClient.open(ctx);
            if (bc == null || !bc.ping()) return "NO_BACKEND";
            if (!isEnabled(ctx)) return "STOPPED";
            long[] st = bc.stat(SCRIPT);
            if (st == null) return "NO_SCRIPT";
            return cacheHit(ctx, stampOf(st)) ? "PATCHED" : "UNPATCHED";
        } catch (Throwable t) {
            return "ERR";
        }
    }

    static String tick(Context ctx) {
        synchronized (LOCK) {
            ctx = ctx.getApplicationContext();
            if (!isEnabled(ctx)) {
                lastState = "STOPPED";
                return "STOPPED";
            }
            String res;
            try {
                res = doTick(ctx);
            } catch (Throwable t) {
                res = "ERR:" + t.getClass().getSimpleName();
            }
            lastState = res;
            maybeNotify(ctx, res);
            return res;
        }
    }

    private static void maybeNotify(Context ctx, String state) {
        if ("DEAD".equals(state)) {
            try {
                Notifier.info(ctx, "补丁点已失效", "游戏脚本结构变了，补丁已暂停，不会改动文件。");
            } catch (Throwable ignored) {}
        }
    }

    private static String doTick(Context ctx) {
        BackendClient bc = BackendClient.open(ctx);
        if (bc == null || !bc.ping()) return "NO_BACKEND";
        for (String p : LEGACY_FILES) {
            try {
                bc.rm(p);
            } catch (Throwable ignored) {
            }
        }

        long[] st = bc.stat(SCRIPT);
        if (st == null) return "NO_SCRIPT";
        String stamp = stampOf(st);

        byte[] tail = bc.tail(GAME_LOG, LOG_TAIL_BYTES);
        long logMtime = 0;
        try {
            long[] lgs = bc.stat(GAME_LOG);
            if (lgs != null) logMtime = lgs[1]; // STAT 返回的已经是毫秒
        } catch (Throwable ignored) {
        }
        boolean busy = tail != null && GuardLogic.isPipelineBusy(GuardLogic.tailText(tail, LOG_TAIL_BYTES), logMtime, System.currentTimeMillis());

        if (busy) {
            if (cacheHit(ctx, stamp)) {
                boolean ok = restoreFromBackup(ctx, bc);
                clearStamp(ctx);
                bc.rm(new File(bc.workRoot, "cur.bin").getAbsolutePath());
                rememberUntouched(ctx, bc);
                return ok ? "UPDATING_RESTORED" : "UPDATING_NO_BACKUP";
            }
            // 没有 cache 戳：可能是原版，也可能是 LSPosed 通道打的补丁（不走 App 的 cache）。
            // 对同一个文件戳只检查/还原一次（结果记在 .s 的 us 键），更新期间不反复复制 60MB；
            // 文件若是更新后的新原版，restoreFromBackup 看 looksPatched=false 直接返回，不写文件。
            if (stamp.equals(Kv.get(ctx, "us", ""))) return "UPDATING";
            boolean restored = restoreFromBackup(ctx, bc);
            rememberUntouched(ctx, bc);
            return restored ? "UPDATING_RESTORED" : "UPDATING";
        }

        if (cacheHit(ctx, stamp)) return "OK_CACHED";

        // 开始打补丁：复制到 App 工作目录（后端 COPY 到自己的外部 files 下随机路径）
        File cur = new File(bc.workRoot, "cur.bin");
        File tmp = new File(bc.workRoot, "." + cur.getName() + "x");
        readAndDel(bc, cur);
        readAndDel(bc, tmp);
        if (!bc.copy(SCRIPT, cur.getAbsolutePath())) return "COPY_FAIL";
        if (!cur.exists()) return "COPY_FAIL";

        Locker locker = new Locker(ctx);
        boolean keepBackup = false;
        try {
            // 副本已是补丁形态时：
            //  - 现有备份正好对应这个补丁文件（patched 字节校验通过）→ 保留备份（里面是原版条目），
            //    这次 patch 只是调优变了，绝不能拿补丁版条目覆盖备份；
            //  - 否则（无备份 / 旧版本备份 / 别处打的补丁）→ 先反向还原成原版再打，让本次记的备份条目是原版。
            if (NpkPatcher.looksPatched(cur)) {
                keepBackup = backupMatches(cur, locker.loadBackups());
                if (!keepBackup) {
                    NpkPatcher.tune = new NpkPatcher.Tune();
                    if (!NpkPatcher.unpatchFile(cur)) { cur.delete(); return "PATCH_ERR"; }
                }
            }
        } catch (Throwable t) {
            cur.delete();
            return "PATCH_ERR";
        }
        NpkPatcher.tune = tuneOf(ctx);
        NpkPatcher.Result r;
        try {
            r = NpkPatcher.patchFileSafe(cur);
        } catch (Throwable t) {
            cur.delete();
            return "PATCH_ERR";
        }

        if (r.foundPoints == 0) {
            cur.delete();
            return "DEAD";
        }
        if (!(r.renderOk && r.settingOk)) {
            cur.delete();
            return "PATCH_PARTIAL";
        }
        if (!r.changed) {
            // 已是补丁形态（例如重装后）：备份若空，反向还原副本重建原版条目备份，避免以后更新 md5 校验失败
            try {
                Locker lk = new Locker(ctx);
                if (!lk.hasBackup()) {
                    File inv = new File(bc.workRoot, "i.bin");
                    copyLocal(cur, inv);
                    if (NpkPatcher.unpatchFile(inv)) {
                        java.util.List<Object[]> be = NpkPatcher.collectTargetEntries(inv);
                        if (be != null && !be.isEmpty()) lk.storeBackups(stamp, be);
                    }
                    inv.delete();
                }
            } catch (Throwable ignored) {
            }
            saveStamp(ctx, stamp);
            cur.delete();
            return "ALREADY_PATCHED";
        }

        // 真正改了条目：先存加密备份（被改条目的原始加密字节）
        if (!keepBackup) {
            boolean backed = locker.storeBackups(stamp, r.backups);
            if (!backed) {
                cur.delete();
                return "BACKUP_FAIL";
            }
        }
        boolean wrote = bc.copy(cur.getAbsolutePath(), SCRIPT);
        cur.delete();
        if (!wrote) return "WRITE_FAIL";
        long[] st2 = bc.stat(SCRIPT);
        if (st2 == null) return "WRITE_UNCERTAIN";
        saveStamp(ctx, stampOf(st2));
        return "PATCHED";
    }

    /** 手动「还原原版」：用备份把脚本条目改回原版 */
    static String forceRestore(Context ctx) {
        synchronized (LOCK) {
            ctx = ctx.getApplicationContext();
            try {
                BackendClient bc = BackendClient.open(ctx);
                if (bc == null || !bc.ping()) return "NO_BACKEND";
                boolean ok = restoreFromBackup(ctx, bc);
                if (ok) clearStamp(ctx);
                lastState = ok ? "RESTORED" : "RESTORE_FAIL";
                return ok ? "OK" : "RESTORE_FAIL";
            } catch (Throwable t) {
                return "ERR:" + t.getClass().getSimpleName();
            }
        }
    }

    /**
     * 把脚本里的补丁回退成原版。
     *  - 先看当前文件是否还是补丁形态（looksPatched）：已是原版 / 更新后的新原版 → 不碰文件，直接 false；
     *  - 备份的 patched 字节校验通过（备份确实对应这个补丁文件）→ 按偏移写回原版条目（字节精确）；
     *  - 否则（无备份 / 旧版本备份 / LSPosed 通道打的补丁）→ unpatch 反向还原（逻辑等价，不保证行号表字节一致）。
     * 绝不能拿旧版本的备份去写新版本的脚本：所以备份必须先过 backupMatches 校验。
     */
    static boolean restoreFromBackup(Context ctx, BackendClient bc) {
        File rf = new File(bc.workRoot, "r.bin");
        readAndDel(bc, rf);
        if (!bc.copy(SCRIPT, rf.getAbsolutePath())) return false;
        try {
            if (!NpkPatcher.looksPatched(rf)) return false;
            Locker.BackupData bd = new Locker(ctx).loadBackups();
            if (backupMatches(rf, bd)) {
                RandomAccessFile raf = new RandomAccessFile(rf, "rw");
                try {
                    long len = raf.length();
                    for (Object[] e : bd.entries) {
                        int off = ((Integer) e[0]).intValue();
                        byte[] dat = (byte[]) e[1];
                        if (off < 0 || (long) off + dat.length > len) return false;
                        raf.seek(off);
                        raf.write(dat);
                    }
                } finally {
                    raf.close();
                }
                return bc.copy(rf.getAbsolutePath(), SCRIPT);
            }
            NpkPatcher.tune = new NpkPatcher.Tune();
            if (NpkPatcher.unpatchFile(rf)) {
                return bc.copy(rf.getAbsolutePath(), SCRIPT);
            }
            return false;
        } catch (Throwable t) {
            return false;
        } finally {
            rf.delete();
        }
    }

    /**
     * 备份是否对应当前文件：备份里每个被改条目在 offset 处的字节，必须等于打补丁后的字节（patched）。
     * 跨版本（游戏更新换了新脚本）或旧格式备份（没有 patched 字段）一律返回 false。
     */
    static boolean backupMatches(File f, Locker.BackupData bd) {
        if (bd == null || bd.entries.isEmpty()) return false;
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(f, "r");
            long len = raf.length();
            for (Object[] e : bd.entries) {
                if (e.length < 3 || !(e[2] instanceof byte[])) return false;
                int off = ((Integer) e[0]).intValue();
                byte[] orig = (byte[]) e[1];
                byte[] pat = (byte[]) e[2];
                if (orig == null || pat == null || pat.length != orig.length) return false;
                if (off < 0 || (long) off + pat.length > len) return false;
                byte[] cur = new byte[pat.length];
                raf.seek(off);
                raf.readFully(cur);
                if (!java.util.Arrays.equals(cur, pat)) return false;
            }
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            if (raf != null) try {
                raf.close();
            } catch (Throwable ignored) {
            }
        }
    }


    private static void copyLocal(File src, File dst) throws Exception {
        java.io.FileInputStream fi = new java.io.FileInputStream(src);
        java.io.FileOutputStream fo = new java.io.FileOutputStream(dst);
        try {
            byte[] buf = new byte[1 << 20];
            int n;
            while ((n = fi.read(buf)) > 0) fo.write(buf, 0, n);
            fo.getFD().sync();
        } finally {
            fi.close();
            fo.close();
        }
    }

    private static void readAndDel(BackendClient bc, File f) {
        try {
            if (f.exists()) f.delete();
        } catch (Throwable ignored) {
        }
        try {
            bc.rm(f.getAbsolutePath());
        } catch (Throwable ignored) {
        }
    }
}
