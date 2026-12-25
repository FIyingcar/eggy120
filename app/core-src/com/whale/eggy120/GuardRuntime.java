package com.whale.eggy120;

import android.content.Context;
import android.content.SharedPreferences;

/** 常驻守卫线程：后台轮询 + 自动恢复后端 + 触发补丁检查 */
final class GuardRuntime {

    private static final Object LOCK = new Object();
    private static volatile boolean started = false;
    private static volatile long lastAutoTry = 0;
    private static volatile String lastTick = "IDLE";

    private GuardRuntime() {}

    static void ensureStarted(Context ctx) {
        synchronized (LOCK) {
            if (started) return;
            started = true;
        }
        final Context app = ctx.getApplicationContext();
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                loop(app);
            }
        }, "g-" + Integer.toHexString((int) (System.nanoTime() & 0xFFFF)));
        t.setDaemon(true);
        t.start();
    }

    static void wake() {
        synchronized (LOCK) {
            LOCK.notifyAll();
        }
    }

    private static void loop(Context app) {
        while (true) {
            long wait = 20000L;
            try {
                boolean has = hasBackend(app);
                if (!has) {
                    long now = System.currentTimeMillis();
                    if (now - lastAutoTry > 30000L) {
                        lastAutoTry = now;
                        has = autoBringUp(app);
                    }
                }
                if (has) {
                    String r = GuardEngine.tick(app);
                    lastTick = r;
                    if (r != null && r.startsWith("UPDATING")) wait = 5000L;
                } else {
                    lastTick = "NO_BACKEND";
                }
            } catch (Throwable t) {
                lastTick = "ERR";
            }
            synchronized (LOCK) {
                try {
                    LOCK.wait(wait);
                } catch (InterruptedException e) {
                    // 继续
                }
            }
        }
    }

    private static boolean hasBackend(Context app) {
        try {
            BackendClient bc = BackendClient.open(app);
            return bc != null && bc.ping();
        } catch (Throwable t) {
            return false;
        }
    }

    /** 开机 / 重启后 ADB 通道失效时：用 WRITE_SECURE_SETTINGS 打开无线调试，靠已配对密钥重连 */
    private static boolean autoBringUp(Context app) {
        try {
            if (app.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS")
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) return false;
            SharedPreferences sp = app.getSharedPreferences("st", Context.MODE_PRIVATE);
            long lastEn = sp.getLong("sa", 0);
            if (System.currentTimeMillis() - lastEn > 60000L) {
                sp.edit().putLong("sa", System.currentTimeMillis()).commit();
                Activation.enableWirelessDebugging(app);
            }
            AdbClient adb = Activation.connectBest(app);
            if (adb == null) return false;
            boolean ok = Activation.deployViaAdb(app, adb);
            adb.close();
            return ok;
        } catch (Throwable t) {
            return false;
        }
    }

    static String lastTick() {
        return lastTick;
    }
}
