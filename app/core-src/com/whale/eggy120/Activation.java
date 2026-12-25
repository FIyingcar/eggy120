package com.whale.eggy120;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.util.Base64;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 激活流程：配对 / 连接 ADB / 部署 shell 后端 / 固定端口 / 保活授权 */
final class Activation {

    static final int DEFAULT_FIXED_PORT = 37001;

    private Activation() {}

    static int fixedPort(Context ctx) {
        return ctx.getSharedPreferences("st", Context.MODE_PRIVATE).getInt("s1", DEFAULT_FIXED_PORT);
    }

    static boolean autoTcp(Context ctx) {
        return ctx.getSharedPreferences("st", Context.MODE_PRIVATE).getBoolean("s2", true);
    }

    static void setAutoTcp(Context ctx, boolean v) {
        ctx.getSharedPreferences("st", Context.MODE_PRIVATE).edit().putBoolean("s2", v).commit();
    }

    static int lastPort(Context ctx) {
        return ctx.getSharedPreferences("st", Context.MODE_PRIVATE).getInt("s3", 0);
    }

    private static void saveLastPort(Context ctx, int p) {
        ctx.getSharedPreferences("st", Context.MODE_PRIVATE).edit().putInt("s3", p).commit();
    }

    // ---------------------------------------------------------------- ADB 连接探测

    static AdbClient tryConnect(AdbKey key, int port) {
        if (port <= 0 || port > 65535) return null;
        AdbClient c = new AdbClient("127.0.0.1", port, key);
        try {
            c.connect();
            return c;
        } catch (Throwable t) {
            c.close();
            return null;
        }
    }

    /** 扫描 /proc/net/tcp* 里本机正在监听的高位端口（adbd 的 TLS 端口通常是随机高位端口） */
    private static List<Integer> localListenPorts() {
        Set<Integer> set = new LinkedHashSet<>();
        for (String f : new String[]{"/proc/net/tcp", "/proc/net/tcp6"}) {
            try {
                RandomAccessFile raf = new RandomAccessFile(f, "r");
                String line;
                boolean first = true;
                while ((line = raf.readLine()) != null) {
                    if (first) { first = false; continue; }
                    String[] p = line.trim().split("\\s+");
                    if (p.length < 4) continue;
                    if (!"0A".equalsIgnoreCase(p[3])) continue;
                    String local = p[1];
                    int i = local.lastIndexOf(':');
                    if (i < 0) continue;
                    try {
                        int port = Integer.parseInt(local.substring(i + 1), 16);
                        if (port >= 2000 && port <= 65000) set.add(port);
                    } catch (Throwable ignored) {}
                }
                raf.close();
            } catch (Throwable ignored) {
            }
        }
        return new ArrayList<>(set);
    }

    /** 按优先级找可用连接：上次成功端口 → 固定端口 → 本机监听端口扫描 → mDNS 发现 */
    static AdbClient connectBest(Context ctx) {
        AdbKey key = AdbKey.get(ctx);
        Set<Integer> tried = new LinkedHashSet<>();
        int last = lastPort(ctx);
        if (last > 0) tried.add(last);
        if (autoTcp(ctx)) tried.add(fixedPort(ctx));
        // mDNS 是 TLS 端口；尝试放前面也行，但先试零成本的本地端口
        for (int p : tried) {
            AdbClient c = tryConnect(key, p);
            if (c != null) return c;
        }
        for (int p : localListenPorts()) {
            if (tried.contains(p)) continue;
            tried.add(p);
            AdbClient c = tryConnect(key, p);
            if (c != null) {
                saveLastPort(ctx, p);
                return c;
            }
        }
        try {
            int p = AdbMdns.discover(ctx, AdbMdns.TYPES_CONNECT, 6000);
            if (p > 0 && !tried.contains(p)) {
                AdbClient c = tryConnect(key, p);
                if (c != null) {
                    saveLastPort(ctx, p);
                    return c;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    // ---------------------------------------------------------------- 部署后端

    private static String rand(SecureRandom r, int n) {
        String chars = "abcdefghjkmnpqrstuvwxyz23456789";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) sb.append(chars.charAt(r.nextInt(chars.length())));
        return sb.toString();
    }

    private static String buildBackendCmd(Context ctx, File root, String remoteJar, String nice) {
        String ext = "'" + root.getAbsolutePath() + "'";
        return "cp " + ext + "/b.jar '" + remoteJar + "' && chmod 600 '" + remoteJar + "' && " +
                "(nohup /system/bin/app_process -Djava.class.path='" + remoteJar + "' /system/bin --nice-name=" + nice +
                " com.whale.eggy120.backend.Backend --tokenfile " + ext + "/t --portfile " + ext + "/p --dir " + ext +
                " --pkg '" + ctx.getPackageName() + "' --game com.netease.party </dev/null >/dev/null 2>&1 &)";
    }

    /** 给电脑脚本页用的完整命令（adb shell "..."），远程 jar 名由 token 派生保证同机稳定 */
    static String pcCommand(Context ctx) {
        try {
            ctx = ctx.getApplicationContext();
            File root = Paths.ensureWork(ctx);
            String tok = Paths.token(ctx);
            String h = Integer.toHexString((tok + "salt").hashCode() & 0x7fffffff);
            String remoteJar = "/data/local/tmp/" + h + ".jar";
            String nice = "p" + (h.length() > 6 ? h.substring(h.length() - 6) : h);
            return "adb shell \"" + buildBackendCmd(ctx, root, remoteJar, nice) + "\"";
        } catch (Throwable t) {
            return "";
        }
    }

    /** 通过已有 adb 通道部署并拉起 shell 后端，成功后保存端口 */
    static boolean deployViaAdb(Context ctx, AdbClient adb) {
        try {
            ctx = ctx.getApplicationContext();
            File root = Paths.ensureWork(ctx);
            File pf = new File(root, "p");
            pf.delete(); // 旧端口文件清掉，避免读到上一次的
            SharedPreferences sp = ctx.getSharedPreferences("st", Context.MODE_PRIVATE);
            sp.edit().putInt("s9", 0).commit();

            SecureRandom r = new SecureRandom();
            String remoteJar = "/data/local/tmp/" + rand(r, 10) + ".jar";
            String nice = "s" + rand(r, 7);
            String cmd = buildBackendCmd(ctx, root, remoteJar, nice);
            adb.shell(cmd);

            // 等端口文件 + PING
            long deadline = System.currentTimeMillis() + 9000;
            while (System.currentTimeMillis() < deadline) {
                try {
                    Thread.sleep(200);
                } catch (InterruptedException e) {
                    break;
                }
                if (!pf.exists()) continue;
                try {
                    byte[] b = java.nio.file.Files.readAllBytes(pf.toPath());
                    int port = Integer.parseInt(new String(b, "US-ASCII").trim());
                    if (port <= 0) continue;
                    sp.edit().putInt("s9", port).commit();
                    BackendClient bc = BackendClient.open(ctx);
                    if (bc != null && bc.ping()) {
                        // 一次性保活/授权（ADB shell 权限）
                        String pkg = ctx.getPackageName();
                        try { adb.shell("pm grant " + pkg + " android.permission.WRITE_SECURE_SETTINGS"); } catch (Throwable ignored) {}
                        try { adb.shell("dumpsys deviceidle whitelist +" + pkg); } catch (Throwable ignored) {}
                        try { adb.shell("cmd appops set " + pkg + " RUN_ANY_IN_BACKGROUND allow"); } catch (Throwable ignored) {}
                        try { adb.shell("cmd appops set " + pkg + " RUN_IN_BACKGROUND allow"); } catch (Throwable ignored) {}
                        try { adb.shell("cmd appops set " + pkg + " START_FOREGROUND allow"); } catch (Throwable ignored) {}
                        try { adb.shell("am set-standby-bucket " + pkg + " active"); } catch (Throwable ignored) {}

                        if (autoTcp(ctx)) {
                            int fp = fixedPort(ctx);
                            try {
                                adb.tcpip(fp);
                                saveLastPort(ctx, fp);
                            } catch (Throwable ignored) {
                                // 切端口失败不影响当前会话
                            }
                        }
                        return true;
                    }
                } catch (Throwable ignored) {
                }
            }
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    // ---------------------------------------------------------------- 配对（无线调试首次）

    /** 返回 "OK" 或错误码；阻塞，需在后台线程调用 */
    static String pairAndActivate(Context ctx, String code, int pairingPort) {
        try {
            ctx = ctx.getApplicationContext();
            code = code == null ? "" : code.trim();
            if (code.length() < 6) return "PAIR_CODE_BAD";
            int pport = pairingPort;
            if (pport <= 0) pport = AdbMdns.discover(ctx, AdbMdns.TYPES_PAIRING, 9000);
            if (pport <= 0) return "PAIR_NO_PORT";

            AdbKey key = AdbKey.get(ctx);
            AdbPairingClient pc = new AdbPairingClient("127.0.0.1", pport, code, key);
            boolean ok = pc.start();
            pc.close();
            if (!ok) return "PAIR_FAIL";

            AdbClient adb = connectBest(ctx);
            if (adb == null) return "CONNECT_FAIL";
            boolean done = deployViaAdb(ctx, adb);
            adb.close();
            return done ? "OK" : "DEPLOY_FAIL";
        } catch (Throwable t) {
            return "ERR:" + t.getClass().getSimpleName();
        }
    }

    // ---------------------------------------------------------------- 电脑脚本启动 / 开机自动恢复

    /** 已具备 WRITE_SECURE_SETTINGS 时：自动打开无线调试（等 Wi-Fi 就绪后靠 mDNS/扫描重连） */
    static boolean enableWirelessDebugging(Context ctx) {
        try {
            if (ctx.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS")
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) return false;
            android.content.ContentResolver cr = ctx.getContentResolver();
            Settings.Global.putInt(cr, "adb_enabled", 1);
            Settings.Global.putInt(cr, "adb_wifi_enabled", 1);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 电脑 adb 脚本通道：直接建立连接并部署（不需要无线调试配对） */
    static String scriptActivate(Context ctx, AdbClient adb) {
        boolean ok = deployViaAdb(ctx, adb);
        return ok ? "OK" : "DEPLOY_FAIL";
    }

    /** 清理临时产物（工作副本 / 端口文件 / /data/local/tmp 残留 jar 由 shell 侧清理不强制） */
    static void cleanupWork(Context ctx) {
        try {
            File root = Paths.ensureWork(ctx);
            new File(root, "cur.bin").delete();
            new File(root, "r.bin").delete();
        } catch (Throwable ignored) {
        }
    }
}
