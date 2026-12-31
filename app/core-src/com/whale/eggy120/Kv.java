package com.whale.eggy120;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 极简状态文件：filesDir/.s，每行 k=v（UTF-8）。
 * 原因：这台机器上 App 的 SharedPreferences 落盘不可靠（只进内存，进程一死就回滚），
 * 所以补丁开关 / 最近触发时间 / 私有仓的 5 个随机路径与盐全部放这里，每次读写都直接落到文件。
 *
 * 防丢加固（2026-12-31）：
 *  - 每次写入同时写一份镜像 .t（同样原子替换）；.s 丢失/为空/读失败时自动从镜像恢复；
 *  - 原子替换先用 renameTo，失败再用 NIO move(REPLACE_EXISTING)，不再「先 delete 目标再 rename」留空窗；
 *  - 读失败（IO 异常）时 put/remove 直接放弃写入，绝不能用「读到的空表」把 .s 覆盖成只剩一个键。
 */
final class Kv {

    static final String FILE_NAME = ".s";
    private static final String MIRROR_NAME = ".t";
    private static final Object LOCK = new Object();

    private Kv() {}

    private static File file(Context ctx) {
        return new File(ctx.getApplicationContext().getFilesDir(), FILE_NAME);
    }

    private static File mirrorFile(Context ctx) {
        return new File(ctx.getApplicationContext().getFilesDir(), MIRROR_NAME);
    }

    /** 读单个文件：不存在返回空表；读/解析异常返回 null（区别于「合法的空表」） */
    private static Map<String, String> readFile(File f) {
        try {
            if (!f.exists()) return new LinkedHashMap<>();
            byte[] b = java.nio.file.Files.readAllBytes(f.toPath());
            Map<String, String> m = new LinkedHashMap<>();
            String s = new String(b, "UTF-8");
            for (String ln : s.split("\n")) {
                int i = ln.indexOf('=');
                if (i <= 0) continue;
                m.put(ln.substring(0, i), ln.substring(i + 1));
            }
            return m;
        } catch (Throwable t) {
            return null;
        }
    }

    /** .s 为空/损坏时用镜像自愈；两者都空才返回空表 */
    private static Map<String, String> read(Context ctx) {
        Map<String, String> m = readFile(file(ctx));
        if (m != null && !m.isEmpty()) return m;
        Map<String, String> b = readFile(mirrorFile(ctx));
        if (b != null && !b.isEmpty()) {
            write(ctx, b); // 顺手修回 .s 与镜像
            return b;
        }
        return m == null ? new LinkedHashMap<String, String>() : m;
    }

    private static void write(Context ctx, Map<String, String> m) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : m.entrySet()) {
            sb.append(e.getKey()).append('=').append(e.getValue()).append('\n');
        }
        byte[] data = sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        writeAtomic(file(ctx), data);
        writeAtomic(mirrorFile(ctx), data);
    }

    private static void writeAtomic(File f, byte[] data) {
        try {
            File tmp = new File(f.getParentFile(), "." + f.getName() + "x");
            FileOutputStream fo = new FileOutputStream(tmp);
            try {
                fo.write(data);
                fo.getFD().sync();
            } finally {
                fo.close();
            }
            if (!tmp.renameTo(f)) {
                // 覆盖式 rename 失败：走 NIO 原子替换（不删目标，不留空窗）
                try {
                    java.nio.file.Files.move(tmp.toPath(), f.toPath(),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                } catch (Throwable t2) {
                    f.delete();
                    tmp.renameTo(f);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    static String get(Context ctx, String k, String def) {
        synchronized (LOCK) {
            String v = read(ctx).get(k);
            return v == null ? def : v;
        }
    }

    static boolean has(Context ctx, String k) {
        synchronized (LOCK) {
            return read(ctx).containsKey(k);
        }
    }

    /** 读取当前表给写入路径用：.s 读失败/为空 → 镜像；都失败且异常 → null（调用方放弃写入） */
    private static Map<String, String> forUpdate(Context ctx) {
        Map<String, String> m = readFile(file(ctx));
        if (m == null || m.isEmpty()) {
            Map<String, String> b = readFile(mirrorFile(ctx));
            if (b != null && !b.isEmpty()) return b;
        }
        return m;
    }

    static void put(Context ctx, String k, String v) {
        synchronized (LOCK) {
            Map<String, String> m = forUpdate(ctx);
            if (m == null) return; // 读不了 → 绝不拿空表覆盖原文件
            m.put(k, v == null ? "" : v);
            write(ctx, m);
        }
    }

    static void remove(Context ctx, String... keys) {
        synchronized (LOCK) {
            Map<String, String> m = forUpdate(ctx);
            if (m == null) return;
            for (String k : keys) m.remove(k);
            write(ctx, m);
        }
    }

    static void clear(Context ctx) {
        synchronized (LOCK) {
            write(ctx, new LinkedHashMap<String, String>());
        }
    }
}
