package com.whale.eggy120;

import android.content.Context;

/**
 * 常驻守卫线程：后台轮询 + 后端掉线时经 Shizuku 自动补拉 + 触发补丁检查。
 * 只在「补丁开关」打开时运行（用户点「开始补丁」→ 启动；点「停止补丁」→ 置 false + wake() → 线程自行退出）。
 */
final class GuardRuntime {

    private static final Object LOCK = new Object();
    private static volatile boolean started = false;
    private static volatile long lastAutoTry = 0;
    private static volatile String lastTick = "IDLE";

    private GuardRuntime() {}

    static void ensureStarted(Context ctx) {
        if (!GuardEngine.isEnabled(ctx)) return;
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
        try {
            while (true) {
                // 开关被关掉（用户点「停止补丁」）→ 线程退出，不再碰文件
                if (!GuardEngine.isEnabled(app)) return;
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
        } finally {
            synchronized (LOCK) {
                started = false;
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

    /** 后端掉线/重启后：若 Shizuku 授权还在，直接重新部署拉起 */
    private static boolean autoBringUp(Context app) {
        try {
            if (!Activation.authorized()) return false;
            return "OK".equals(Activation.deploy(app));
        } catch (Throwable t) {
            return false;
        }
    }

    static String lastTick() {
        return lastTick;
    }
}
