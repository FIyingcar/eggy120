package com.whale.eggy120;

import android.content.Context;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * 本机回环查询通道（127.0.0.1:47321）：
 * 游戏进程里的 LSPosed 通道直接连这个端口问「补丁开关开了没」并报一次「最近触发」。
 * 用回环 socket 是因为跨应用 ContentProvider 会被 Android 11+ 的包可见性拦住（游戏进程里报 Unknown authority），
 * 而 127.0.0.1 不受这个限制。
 * 协议：客户端发 "q\n"，服务端回 "e=1\n" 或 "e=0\n"。
 */
final class LoopServer {

    static final int PORT = 47321;
    private static final Object LOCK = new Object();
    private static boolean started = false;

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
                                int e = EggProvider.queryEnabled(app) ? 1 : 0;
                                OutputStream out = s.getOutputStream();
                                out.write(("e=" + e + "\n").getBytes("UTF-8"));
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
}
