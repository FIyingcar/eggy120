package com.whale.eggy120.backend;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

/**
 * 以 shell（uid 2000）身份常驻的后端（由 App 通过 adb shell app_process 拉起）。
 * 仅监听 127.0.0.1 的随机端口；token 校验；只提供白名单文件操作（stat/tail/copy/rm）。
 */
public final class Backend {

    private static final int MAX_TOKEN_LINE = 256;
    private static String token = "";
    private static final List<String> allowedPrefixes = new ArrayList<>();

    public static void main(String[] args) {
        String tokenFile = null, portFile = null, workDir = null, pkg = null, game = null;
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (a.equals("--tokenfile") && i + 1 < args.length) tokenFile = args[++i];
            else if (a.equals("--portfile") && i + 1 < args.length) portFile = args[++i];
            else if (a.equals("--dir") && i + 1 < args.length) workDir = args[++i];
            else if (a.equals("--pkg") && i + 1 < args.length) pkg = args[++i];
            else if (a.equals("--game") && i + 1 < args.length) game = args[++i];
        }
        if (tokenFile == null || portFile == null || workDir == null || pkg == null) {
            System.err.println("missing args");
            System.exit(2);
        }
        if (game == null) game = "com.netease.party";
        try {
            token = new String(readAll(new File(tokenFile)), StandardCharsets.UTF_8).trim();
        } catch (Throwable t) {
            System.err.println("token read fail");
            System.exit(3);
        }
        if (token.length() < 32) System.exit(3);

        allowedPrefixes.add(canon(workDir));
        for (String p : new String[]{
                "/sdcard/Android/data/" + game + "/",
                "/storage/emulated/0/Android/data/" + game + "/",
                "/mnt/sdcard/Android/data/" + game + "/"
        }) allowedPrefixes.add(canon(p));

        final String pkgF = pkg;
        Thread wd = new Thread(new Runnable() {
            @Override
            public void run() {
                watchdog(pkgF);
            }
        }, "bg-wd");
        wd.setDaemon(true);
        wd.start();

        try {
            ServerSocket ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
            int port = ss.getLocalPort();
            // 原子写端口文件
            File pf = new File(portFile);
            File tmp = new File(pf.getParentFile(), "." + pf.getName() + "x");
            FileOutputStream fo = new FileOutputStream(tmp);
            fo.write(String.valueOf(port).getBytes(StandardCharsets.US_ASCII));
            fo.getFD().sync();
            fo.close();
            tmp.renameTo(pf);

            while (true) {
                final Socket s = ss.accept();
                Thread t = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        handle(s);
                    }
                }, "bg-c");
                t.setDaemon(true);
                t.start();
            }
        } catch (Throwable t) {
            System.exit(4);
        }
    }

    private static void watchdog(String pkg) {
        // 每 45 秒看 App 进程在不在；不在就拉起来（保活，uid 2000 的进程一般比 App 活得久）
        while (true) {
            try {
                Thread.sleep(45000L);
                boolean alive = execNoOut("/system/bin/sh", "-c", "pidof " + pkg + " >/dev/null 2>&1");
                if (!alive) {
                    execNoOut("/system/bin/sh", "-c",
                            "monkey -p " + pkg + " -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1");
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static boolean execNoOut(String... cmd) {
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            p.getOutputStream().close();
            byte[] buf = new byte[256];
            while (p.getInputStream().read(buf) >= 0) { /* drain */ }
            return p.waitFor() == 0;
        } catch (Throwable t) {
            return false;
        }
    }

    private static void handle(Socket s) {
        try {
            s.setSoTimeout(30000);
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8), 4096);
            PrintWriter out = new PrintWriter(new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8), true);
            String first = in.readLine();
            if (first == null || !first.startsWith("AUTH ")) {
                out.println("ERR auth");
                return;
            }
            if (!constantTimeEq(first.substring(5).trim(), token)) {
                out.println("ERR auth");
                return;
            }
            out.println("OK");
            String line;
            while ((line = in.readLine()) != null) {
                String resp;
                try {
                    resp = dispatch(line);
                } catch (Throwable t) {
                    resp = "ERR " + t.getClass().getSimpleName();
                }
                out.println(resp);
            }
        } catch (Throwable ignored) {
        } finally {
            try { s.close(); } catch (Throwable ignored) {}
        }
    }

    private static String dispatch(String line) throws Exception {
        String[] p = line.trim().split(" ");
        if (p.length == 0) return "ERR empty";
        String cmd = p[0];
        if (cmd.equals("PING")) return "PONG";
        if (p.length < 2) return "ERR args";
        if (cmd.equals("STAT")) {
            if (!allow(p[1])) return "ERR deny";
            File f = new File(p[1]);
            if (!f.exists()) return "ERR noent";
            return "OK " + f.length() + " " + f.lastModified();
        }
        if (cmd.equals("TAIL")) {
            if (p.length < 3 || !allow(p[1])) return "ERR deny";
            int n = Integer.parseInt(p[2]);
            if (n < 0 || n > (1 << 20)) return "ERR range";
            File f = new File(p[1]);
            if (!f.exists()) return "ERR noent";
            RandomAccessFile raf = new RandomAccessFile(f, "r");
            try {
                long len = raf.length();
                int take = (int) Math.min(len, n);
                byte[] b = new byte[take];
                raf.seek(len - take);
                raf.readFully(b);
                return "OK " + Base64.getEncoder().encodeToString(b);
            } finally {
                raf.close();
            }
        }
        if (cmd.equals("COPY")) {
            if (p.length < 3 || !allow(p[1]) || !allow(p[2])) return "ERR deny";
            File src = new File(p[1]), dst = new File(p[2]);
            if (!src.exists()) return "ERR noent";
            File parent = dst.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            boolean inWork = canon(dst.getAbsolutePath()).startsWith(allowedPrefixes.get(0));
            if (inWork) {
                File tmp = new File(parent, "." + dst.getName() + "x");
                FileInputStream fi = new FileInputStream(src);
                FileOutputStream fo = new FileOutputStream(tmp);
                try {
                    byte[] buf = new byte[1 << 20];
                    int n;
                    while ((n = fi.read(buf)) > 0) fo.write(buf, 0, n);
                    fo.getFD().sync();
                } finally {
                    fi.close();
                    fo.close();
                }
                if (!tmp.renameTo(dst)) {
                    copyDirect(tmp, dst);
                    tmp.delete();
                }
            } else {
                // 游戏目录：不落额外临时文件，直接原地覆盖写
                copyDirect(src, dst);
            }
            return "OK";
        }
        if (cmd.equals("RM")) {
            if (!allow(p[1])) return "ERR deny";
            File f = new File(p[1]);
            if (f.exists()) f.delete();
            return "OK";
        }
        return "ERR unknown";
    }


    private static void copyDirect(File src, File dst) throws Exception {
        FileInputStream fi = new FileInputStream(src);
        FileOutputStream fo = new FileOutputStream(dst);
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

    private static boolean allow(String path) {
        if (path == null || path.contains("..")) return false;
        try {
            String c = canon(path);
            for (String pre : allowedPrefixes) {
                if (c.startsWith(pre)) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static String canon(String p) {
        try {
            return new File(p).getCanonicalPath();
        } catch (Throwable t) {
            return p;
        }
    }

    private static byte[] readAll(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] b = new byte[4096];
            int n;
            while ((n = in.read(b)) > 0) bos.write(b, 0, n);
            return bos.toByteArray();
        } finally {
            in.close();
        }
    }

    private static boolean constantTimeEq(String a, String b) {
        byte[] x = a.getBytes(StandardCharsets.UTF_8), y = b.getBytes(StandardCharsets.UTF_8);
        return java.security.MessageDigest.isEqual(x, y);
    }
}
