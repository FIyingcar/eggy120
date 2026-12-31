package com.whale.eggy120;

import android.content.Context;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.HashMap;
import java.util.Map;

/**
 * 本机回环查询通道（127.0.0.1:47321）：
 * 游戏进程里的 LSPosed 通道直接连这个端口问「补丁开关开了没 / 性能调优参数是什么」并报一次「最近触发」。
 * 用回环 socket 是因为跨应用 ContentProvider 会被 Android 11+ 的包可见性拦住（游戏进程里报 Unknown authority），
 * 而 127.0.0.1 不受这个限制。
 * 协议：客户端发 "q\n"，服务端回两行：
 *   e=1\n                        补丁开关（1 开 / 0 关）
 *   t=1,-1,1,100,...\n           14 项调优参数（格式同 NpkPatcher.Tune.key()）
 * 开关/调优读 filesDir/.s；「最近触发」交给核心 Kv 写（同一个写入口，避免把 .s 写坏）。
 */
final class LoopServer {

    static final int PORT = 47321;
    private static final Object LOCK = new Object();
    private static boolean started = false;
    private static volatile long lastSeenWrite = 0;

    /** 与 NpkPatcher.Tune 字段顺序一致的键与默认值（primary dex 不直接引核心的 Tune，写常量） */
    private static final String[] TUNE_K = {
            "p.hdr", "p.msaa", "p.vsm", "p.sd", "p.sf", "p.tl", "p.tb",
            "p.cm", "p.cs", "p.lu", "p.ls", "p.hr", "p.tr", "p.st"};
    private static final int[] TUNE_D = {1, -1, 1, 100, 100, -1, 1, 100, 100, 100, 100, 0, 1, 100};

    private LoopServer() {}

    static void start(Context ctx) {
        synchronized (LOCK) {
            if (started) return;
            started = true;
        }
        final Context app = ctx.getApplicationContext();
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                ServerSocket ss = null;
                while (true) {
                    try {
                        if (ss == null) {
                            ss = new ServerSocket();
                            ss.setReuseAddress(true);
                            ss.bind(new InetSocketAddress(InetAddress.getByAddress(new byte[]{127, 0, 0, 1}), PORT));
                        }
                        Socket s = ss.accept();
                        try {
                            s.setSoTimeout(1000);
                            InputStream in = s.getInputStream();
                            byte[] buf = new byte[16];
                            int n = in.read(buf);
                            String req = n > 0 ? new String(buf, 0, n, "UTF-8").trim() : "";
                            if (req.startsWith("q")) {
                                int e = queryEnabled(app) ? 1 : 0;
                                StringBuilder sb = new StringBuilder();
                                sb.append("e=").append(e).append('\n');
                                try {
                                    sb.append("t=").append(tuneSpec(app)).append('\n');
                                } catch (Throwable ignored) {
                                }
                                try {
                                    // c= 行：App 的缓存戳（"v4 <mtime> <size> <tune>"）。游戏进程里的 LSPosed 通道用它判断
                                    // 「磁盘上的补丁已经是最新调优结果」，命中就跳过对 75MB 脚本的整包解析。
                                    sb.append("c=").append(readKv(app).getOrDefault("cs", "")).append('\n');
                                } catch (Throwable ignored) {
                                }
                                OutputStream out = s.getOutputStream();
                                out.write(sb.toString().getBytes("UTF-8"));
                                out.flush();
                            }
                        } catch (Throwable ignored) {
                        } finally {
                            try { s.close(); } catch (Throwable ignored) {}
                        }
                    } catch (Throwable t) {
                        try {
                            if (ss != null) ss.close();
                        } catch (Throwable ignored) {}
                        ss = null;
                        try {
                            Thread.sleep(3000);
                        } catch (InterruptedException e) {
                            return;
                        }
                    }
                }
            }
        }, "e120loop");
        t.setDaemon(true);
        t.start();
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
        return "1".equals(readKv(c).get("en"));
    }

    /** 调优参数串（与 NpkPatcher.Tune.key() 同格式），给游戏进程里的 LSPosed 通道读 */
    static String tuneSpec(Context c) {
        Map<String, String> m = readKv(c);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < TUNE_K.length; i++) {
            if (i > 0) sb.append(',');
            int v = TUNE_D[i];
            String sv = m.get(TUNE_K[i]);
            if (sv != null) {
                try {
                    v = Integer.parseInt(sv);
                } catch (Throwable ignored) {
                }
            }
            sb.append(v);
        }
        return sb.toString();
    }

    private static Map<String, String> readKv(Context c) {
        Map<String, String> m = readKvFile(new File(c.getFilesDir(), ".s"));
        if (m.isEmpty()) {
            Map<String, String> b = readKvFile(new File(c.getFilesDir(), ".t"));
            if (!b.isEmpty()) return b;
        }
        return m;
    }

    private static Map<String, String> readKvFile(File f) {
        Map<String, String> m = new HashMap<>();
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                if (!f.exists()) return m;
                byte[] b = java.nio.file.Files.readAllBytes(f.toPath());
                m.clear();
                for (String ln : new String(b, "UTF-8").split("\n")) {
                    int i = ln.indexOf('=');
                    if (i <= 0) continue;
                    m.put(ln.substring(0, i).trim(), ln.substring(i + 1).trim());
                }
                return m;
            } catch (Throwable ignored) {
            }
            try {
                Thread.sleep(5);
            } catch (InterruptedException e) {
                break;
            }
        }
        return m;
    }
}
