package com.whale.eggy120;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Base64;

/** App 侧访问 shell 后端的客户端 */
final class BackendClient {

    final Context ctx;
    final SharedPreferences sp;
    final File workRoot;
    final String token;
    final int port;

    private BackendClient(Context ctx, SharedPreferences sp, File workRoot, String token, int port) {
        this.ctx = ctx;
        this.sp = sp;
        this.workRoot = workRoot;
        this.token = token;
        this.port = port;
    }

    /** 没有就绪时返回 null */
    static BackendClient open(Context ctx) {
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences("st", Context.MODE_PRIVATE);
        String rootRel = sp.getString("s5", null);
        if (rootRel == null) return null;
        File ext = ctx.getExternalFilesDir(null);
        if (ext == null) return null;
        File root = new File(ext, rootRel);
        // 端口以 shell 后端写出的 p 文件为准（SharedPreferences 落盘不可靠）
        int port = 0;
        try {
            String ps = readSmall(new File(root, "p"));
            if (ps != null) port = Integer.parseInt(ps.trim());
        } catch (Throwable ignored) {
        }
        if (port <= 0) port = sp.getInt("s9", 0);
        if (port <= 0) return null;
        File tf = new File(root, "t");
        try {
            String token = readSmall(tf);
            if (token == null || token.length() < 32) return null;
            return new BackendClient(ctx.getApplicationContext(), sp, root, token, port);
        } catch (Throwable t) {
            return null;
        }
    }

    private static String readSmall(File f) {
        try {
            if (!f.exists() || f.length() > 1024) return null;
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            byte[] b = new byte[(int) f.length()];
            int off = 0, n;
            while (off < b.length && (n = in.read(b, off, b.length - off)) > 0) off += n;
            in.close();
            return new String(b, 0, off, "UTF-8").trim();
        } catch (Throwable t) {
            return null;
        }
    }

    private String send(String cmd, int timeoutMs) {
        Socket s = null;
        try {
            s = new Socket();
            s.connect(new InetSocketAddress("127.0.0.1", port), 3000);
            s.setSoTimeout(timeoutMs);
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), "UTF-8"), 8192);
            PrintWriter out = new PrintWriter(new OutputStreamWriter(s.getOutputStream(), "UTF-8"), true);
            out.println("AUTH " + token);
            String auth = in.readLine();
            if (!"OK".equals(auth)) return null;
            out.println(cmd);
            return in.readLine();
        } catch (Throwable t) {
            return null;
        } finally {
            if (s != null) try { s.close(); } catch (Throwable ignored) {}
        }
    }

    boolean ping() {
        return "PONG".equals(send("PING", 4000));
    }

    /** 返回 {size, mtimeMs} 或 null */
    long[] stat(String path) {
        String r = send("STAT " + path, 4000);
        if (r == null || !r.startsWith("OK ")) return null;
        try {
            String[] p = r.trim().split(" ");
            return new long[]{Long.parseLong(p[1]), Long.parseLong(p[2])};
        } catch (Throwable t) {
            return null;
        }
    }

    byte[] tail(String path, int n) {
        String r = send("TAIL " + path + " " + n, 5000);
        if (r == null || !r.startsWith("OK ")) return null;
        try {
            return Base64.getDecoder().decode(r.substring(3).trim());
        } catch (Throwable t) {
            return null;
        }
    }

    boolean copy(String src, String dst) {
        String r = send("COPY " + src + " " + dst, 30000);
        return "OK".equals(r);
    }

    boolean rm(String path) {
        String r = send("RM " + path, 4000);
        return "OK".equals(r);
    }
}
