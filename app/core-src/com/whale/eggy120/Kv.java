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
 */
final class Kv {

    static final String FILE_NAME = ".s";
    private static final Object LOCK = new Object();

    private Kv() {}

    private static File file(Context ctx) {
        return new File(ctx.getApplicationContext().getFilesDir(), FILE_NAME);
    }

    private static Map<String, String> read(Context ctx) {
        Map<String, String> m = new LinkedHashMap<>();
        try {
            File f = file(ctx);
            if (!f.exists()) return m;
            byte[] b = java.nio.file.Files.readAllBytes(f.toPath());
            String s = new String(b, "UTF-8");
            for (String ln : s.split("\n")) {
                int i = ln.indexOf('=');
                if (i <= 0) continue;
                m.put(ln.substring(0, i), ln.substring(i + 1));
            }
        } catch (Throwable ignored) {
        }
        return m;
    }

    private static void write(Context ctx, Map<String, String> m) {
        try {
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, String> e : m.entrySet()) {
                sb.append(e.getKey()).append('=').append(e.getValue()).append('\n');
            }
            File f = file(ctx);
            File tmp = new File(f.getParentFile(), "." + FILE_NAME + "x");
            FileOutputStream fo = new FileOutputStream(tmp);
            try {
                fo.write(sb.toString().getBytes("UTF-8"));
                fo.getFD().sync();
            } finally {
                fo.close();
            }
            if (!tmp.renameTo(f)) {
                f.delete();
                tmp.renameTo(f);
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

    static void put(Context ctx, String k, String v) {
        synchronized (LOCK) {
            Map<String, String> m = read(ctx);
            m.put(k, v == null ? "" : v);
            write(ctx, m);
        }
    }

    static void remove(Context ctx, String... keys) {
        synchronized (LOCK) {
            Map<String, String> m = read(ctx);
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
