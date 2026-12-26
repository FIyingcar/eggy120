package com.whale.eggy120;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;

import java.io.File;

/**
 * 只读状态查询通道：游戏进程里的 LSPosed 通道用它问「补丁开关开了没」（备路；主路是 LoopServer 回环端口）。
 * 只有 "q" 一个方法：返回补丁开关状态，并顺带记录「LSPosed 通道最近触发时间」；不接受任何写操作。
 * 开关读 filesDir/.s 的 en；「最近触发」交给核心 Kv 去写（同一个写入口，避免两边各写各的把 .s 写坏）。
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

    /** 读补丁开关；顺带让核心把「最近触发时间」写进 .s（最多 3 秒一次） */
    static boolean queryEnabled(Context c) {
        try {
            boolean en = readEnabled(c);
            long now = System.currentTimeMillis();
            if (now - lastSeenWrite > 3000L) {
                lastSeenWrite = now;
                try {
                    CoreBridge.setSeenAt(c, now);
                } catch (Throwable ignored) {
                }
            }
            return en;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean readEnabled(Context c) {
        File f = new File(c.getFilesDir(), STATE_NAME);
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                if (f.exists()) {
                    byte[] b = java.nio.file.Files.readAllBytes(f.toPath());
                    for (String ln : new String(b, "UTF-8").split("\n")) {
                        int i = ln.indexOf('=');
                        if (i <= 0) continue;
                        if ("en".equals(ln.substring(0, i))) return "1".equals(ln.substring(i + 1).trim());
                    }
                    return false;
                }
            } catch (Throwable ignored) {
            }
            try {
                Thread.sleep(5);
            } catch (InterruptedException e) {
                break;
            }
        }
        return false;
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
