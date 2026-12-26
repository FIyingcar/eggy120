package com.whale.eggy120;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;

import java.io.File;
import java.io.FileOutputStream;

/**
 * 只读状态查询通道：游戏进程里的 LSPosed 通道用它问「补丁开关开了没」。
 * 只有 "q" 一个方法：返回补丁开关状态，并顺带记录「LSPosed 通道最近触发时间」；不接受任何写操作。
 * 状态文件 = filesDir/.s（每行 k=v，和核心 Kv 同一份）：读 en，更新 ls。
 */
public final class EggProvider extends ContentProvider {

    private static final String STATE_NAME = ".s";
    private static volatile long lastSeenWrite = 0;

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Bundle b = new Bundle();
        if ("q".equals(method)) {
            try {
                Context c = getContext();
                if (c != null) {
                    b.putInt("e", queryEnabled(c) ? 1 : 0);
                }
            } catch (Throwable ignored) {
            }
        }
        return b;
    }

    /** 读补丁开关，并顺带把「最近触发时间」写进 .s（最多 60 秒一次） */
    static boolean queryEnabled(Context c) {
        try {
            File dir = c.getFilesDir();
            File f = new File(dir, STATE_NAME);
            java.util.LinkedHashMap<String, String> m = readMap(f);
            boolean en = "1".equals(m.get("en"));
            long now = System.currentTimeMillis();
            if (now - lastSeenWrite > 3000L) {
                lastSeenWrite = now;
                m.put("ls", String.valueOf(now));
                writeMap(dir, m);
            }
            return en;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static java.util.LinkedHashMap<String, String> readMap(File f) {
        java.util.LinkedHashMap<String, String> m = new java.util.LinkedHashMap<>();
        try {
            if (!f.exists()) return m;
            byte[] b = java.nio.file.Files.readAllBytes(f.toPath());
            for (String ln : new String(b, "UTF-8").split("\n")) {
                int i = ln.indexOf('=');
                if (i <= 0) continue;
                m.put(ln.substring(0, i), ln.substring(i + 1));
            }
        } catch (Throwable ignored) {
        }
        return m;
    }

    private static void writeMap(File dir, java.util.LinkedHashMap<String, String> m) {
        try {
            StringBuilder sb = new StringBuilder();
            for (java.util.Map.Entry<String, String> e : m.entrySet()) {
                sb.append(e.getKey()).append('=').append(e.getValue()).append('\n');
            }
            File f = new File(dir, STATE_NAME);
            File tmp = new File(dir, "." + STATE_NAME + "x");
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

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
