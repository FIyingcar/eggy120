package com.whale.eggy120;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 主 dex 里的壳加载器：从 assets 读加密的 core.dex → 解密到私有 code_cache → DexClassLoader 加载 →
 * 反射调用 Bootstrap 的静态方法。真正的业务逻辑都在加密的 core.dex 里。
 */
final class CoreBridge {

    private static final String ASSET = "d.dat";
    private static final String ENTRY = "com.whale.eggy120.Bootstrap";
    // 混淆后的 32 字节 AES 密钥（两段异或）
    private static final String K1 = "3a7f19c4e2b864d05f17a93ce6d20b48";
    private static final String K2 = "9d1088f46c16e2a9e05be1b43c4a2b76";

    private static Class<?> boot;
    private static final Object LOCK = new Object();

    private CoreBridge() {}

    private static byte[] key() {
        byte[] a = hex(K1), b = hex(K2);
        byte[] k = new byte[16];
        for (int i = 0; i < 16; i++) k[i] = (byte) (a[i] ^ b[i]);
        return k;
    }

    private static byte[] hex(String s) {
        byte[] o = new byte[s.length() / 2];
        for (int i = 0; i < o.length; i++) o[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        return o;
    }

    private static Class<?> entry(Context ctx) {
        synchronized (LOCK) {
            if (boot != null) return boot;
            try {
                ctx = ctx.getApplicationContext();
                byte[] enc = readAsset(ctx, ASSET);
                if (enc == null || enc.length < 28) return null;
                byte[] iv = new byte[12];
                System.arraycopy(enc, 0, iv, 0, 12);
                Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key(), "AES"), new GCMParameterSpec(128, iv));
                byte[] dex = c.doFinal(enc, 12, enc.length - 12);

                File dir = ctx.getCodeCacheDir();
                // 随机命名落地文件，加载完设为只读
                StringBuilder name = new StringBuilder("c");
                String cs = "abcdefghjkmnpqrstuvwxyz23456789";
                long seed = System.nanoTime() ^ ctx.getPackageName().hashCode();
                for (int i = 0; i < 9; i++) name.append(cs.charAt((int) Math.abs(seed >> (i * 3)) % cs.length()));
                File f = new File(dir, name.append(".dex").toString());
                FileOutputStream fo = new FileOutputStream(f);
                fo.write(dex);
                fo.getFD().sync();
                fo.close();
                f.setReadOnly();

                DexLoader dl = new DexLoader(f.getAbsolutePath(), dir.getAbsolutePath(), ctx.getClassLoader());
                boot = dl.loadClass(ENTRY);
                return boot;
            } catch (Throwable t) {
                return null;
            }
        }
    }

    private static final class DexLoader extends dalvik.system.DexClassLoader {
        DexLoader(String dexPath, String optDir, ClassLoader parent) {
            super(dexPath, optDir, null, parent);
        }
    }

    private static byte[] readAsset(Context ctx, String name) {
        try {
            InputStream in = ctx.getAssets().open(name);
            try {
                byte[] buf = new byte[in.available() > 0 ? in.available() : 65536];
                int off = 0, n;
                while (true) {
                    if (off == buf.length) {
                        byte[] nb = new byte[buf.length * 2];
                        System.arraycopy(buf, 0, nb, 0, off);
                        buf = nb;
                    }
                    n = in.read(buf, off, buf.length - off);
                    if (n < 0) break;
                    off += n;
                }
                byte[] out = new byte[off];
                System.arraycopy(buf, 0, out, 0, off);
                return out;
            } finally {
                in.close();
            }
        } catch (Throwable t) {
            return null;
        }
    }

    private static Object call(Context ctx, String method, Class<?>[] types, Object... args) {
        try {
            Class<?> e = entry(ctx);
            if (e == null) return null;
            Method m = e.getMethod(method, types);
            return m.invoke(null, args);
        } catch (Throwable t) {
            return null;
        }
    }

    static void startGuard(Context ctx) {
        call(ctx, "startGuard", new Class[]{Context.class}, ctx);
    }

    static void wake() {
        // wake 不需要 ctx，单独走缓存里的类
        try {
            synchronized (LOCK) {
                if (boot != null) boot.getMethod("wake").invoke(null);
            }
        } catch (Throwable ignored) {
        }
    }

    static String tick(Context ctx) {
        Object r = call(ctx, "tick", new Class[]{Context.class}, ctx);
        return r instanceof String ? (String) r : "ERR";
    }

    static String lastState(Context ctx) {
        Object r = call(ctx, "lastState", new Class[0]);
        return r instanceof String ? (String) r : "IDLE";
    }

    static String forceRestore(Context ctx) {
        Object r = call(ctx, "forceRestore", new Class[]{Context.class}, ctx);
        return r instanceof String ? (String) r : "ERR";
    }

    static String pairAndActivate(Context ctx, String code, int port) {
        Object r = call(ctx, "pairAndActivate", new Class[]{Context.class, String.class, int.class}, ctx, code, port);
        return r instanceof String ? (String) r : "ERR";
    }

    static String pcCommand(Context ctx) {
        Object r = call(ctx, "pcCommand", new Class[]{Context.class}, ctx);
        return r instanceof String ? (String) r : "";
    }

    static int fixedPort(Context ctx) {
        Object r = call(ctx, "fixedPort", new Class[]{Context.class}, ctx);
        return r instanceof Integer ? ((Integer) r) : 37001;
    }

    static boolean autoTcp(Context ctx) {
        Object r = call(ctx, "autoTcp", new Class[]{Context.class}, ctx);
        return !(r instanceof Boolean) || (Boolean) r;
    }

    static void setAutoTcp(Context ctx, boolean v) {
        call(ctx, "setAutoTcp", new Class[]{Context.class, boolean.class}, ctx, v);
    }

    static int lastPort(Context ctx) {
        Object r = call(ctx, "lastPort", new Class[]{Context.class}, ctx);
        return r instanceof Integer ? ((Integer) r) : 0;
    }

    static void clearAll(Context ctx) {
        call(ctx, "clearAll", new Class[]{Context.class}, ctx);
    }
}
