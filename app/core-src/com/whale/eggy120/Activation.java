package com.whale.eggy120;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.security.SecureRandom;

import rikka.shizuku.Shizuku;

/**
 * 激活流程：经 Shizuku（外部授权，用户确认后给 shell 权限）→ 部署并拉起 shell 后端 → 保活授权。
 * 不内置 ADB、不碰无线调试；已授权时可重复调用（后端掉线自动重新拉起）。
 */
final class Activation {

    private Activation() {}

    static boolean shizukuAlive() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean authorized() {
        try {
            return Shizuku.pingBinder()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Shizuku 服务端进程 uid（2000 = shell / 0 = root；-1 未知） */
    static int shellUid() {
        try {
            return Shizuku.getUid();
        } catch (Throwable t) {
            return -1;
        }
    }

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

    /** 经 Shizuku 以 shell 身份跑 sh 命令并返回输出；失败返回 null */
    private static String sh(String cmd) {
        return sh(cmd, 8192);
    }

    private static String sh(String cmd, int maxBytes) {
        Process p = null;
        try {
            Class<?> sc = Class.forName("rikka.shizuku.Shizuku");
            Method m = sc.getDeclaredMethod("newProcess", String[].class, String[].class, String.class);
            m.setAccessible(true);
            p = (Process) m.invoke(null, new String[]{"/system/bin/sh", "-c", cmd}, null, null);
            if (p == null) return null;
            InputStream in = p.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            try {
                while (true) {
                    int n = in.read(buf);
                    if (n < 0) break;
                    bos.write(buf, 0, n);
                    if (bos.size() > maxBytes) break;
                }
            } catch (Throwable ignored) {
            }
            try {
                in.close();
            } catch (Throwable ignored) {
            }
            return new String(bos.toByteArray(), "UTF-8");
        } catch (Throwable t) {
            return null;
        } finally {
            if (p != null) try {
                p.destroy();
            } catch (Throwable ignored) {
            }
        }
    }

    /** 保活类系统设置（经 Shizuku shell 权限；失败忽略） */
    private static void keepAlive(Context ctx) {
        String pkg = ctx.getPackageName();
        StringBuilder sb = new StringBuilder();
        sb.append("/system/bin/dumpsys deviceidle whitelist +").append(pkg).append("; ");
        sb.append("/system/bin/cmd appops set ").append(pkg).append(" RUN_ANY_IN_BACKGROUND allow; ");
        sb.append("/system/bin/cmd appops set ").append(pkg).append(" RUN_IN_BACKGROUND allow; ");
        sb.append("/system/bin/cmd appops set ").append(pkg).append(" START_FOREGROUND allow; ");
        sb.append("/system/bin/am set-standby-bucket ").append(pkg).append(" active; ");
        sb.append("/system/bin/pm grant ").append(pkg).append(" android.permission.WRITE_SECURE_SETTINGS");
        sh(sb.toString() + " >/dev/null 2>&1");
    }

    /**
     * 杀掉自家 Shizuku 后端进程的命令：后端用 --nice-name 启动了，命令行只剩随机名，pkill -f 类名匹配不到；
     * 这里按 /proc/&lt;pid&gt;/maps 里有没有 /data/local/tmp 的 jar 来认自家后端（命令行是单个无空格 token）。
     */
    private static final String KILL_BACKENDS =
            "for p in /proc/[0-9]*; do grep -qa '/data/local/tmp/' $p/maps 2>/dev/null || continue; "
                    + "c=$(tr -d '\\000' < $p/cmdline 2>/dev/null); "
                    + "case \"$c\" in */*|*' '*) continue;; esac; "
                    + "kill -9 ${p#/proc/} 2>/dev/null; done";

    /** 停掉 Shizuku 后端（停止补丁时调用；下次 deploy / 开始补丁会自动重新拉起） */
    static void stopBackend(Context ctx) {
        try {
            sh(KILL_BACKENDS);
        } catch (Throwable ignored) {
        }
    }

    /** 经 Shizuku 部署 + 拉起后端 + 保活授权；返回 "OK" 或错误码；需在后台线程调用 */
    static String deploy(Context ctx) {
        try {
            ctx = ctx.getApplicationContext();
            if (!authorized()) return "NO_AUTH";
            // 总是重启后端，保证用上最新 b.jar（应用更新后旧进程可能还带着老逻辑）
            sh(KILL_BACKENDS);
            try {
                Thread.sleep(300);
            } catch (InterruptedException ignored) {
            }
            File root = Paths.ensureWork(ctx);
            // 删掉旧 b.jar，让 ensureWork 从 assets 重新拷一份新的
            new File(root, "b.jar").delete();
            root = Paths.ensureWork(ctx);
            File pf = new File(root, "p");
            pf.delete();
            SharedPreferences sp = ctx.getSharedPreferences("st", Context.MODE_PRIVATE);
            sp.edit().putInt("s9", 0).commit();

            SecureRandom r = new SecureRandom();
            String remoteJar = "/data/local/tmp/" + rand(r, 10) + ".jar";
            String nice = "s" + rand(r, 7);
            sh(buildBackendCmd(ctx, root, remoteJar, nice));

            keepAlive(ctx);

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
                    if (bc != null && bc.ping()) return "OK";
                } catch (Throwable ignored) {
                }
            }
            return "DEPLOY_FAIL";
        } catch (Throwable t) {
            return "ERR:" + t.getClass().getSimpleName();
        }
    }

    /** 清理工作副本 */
    static void cleanupWork(Context ctx) {
        try {
            File root = Paths.ensureWork(ctx);
            new File(root, "cur.bin").delete();
            new File(root, "r.bin").delete();
        } catch (Throwable ignored) {
        }
    }
}
