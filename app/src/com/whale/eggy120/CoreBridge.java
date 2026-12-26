package com.whale.eggy120;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.SigningInfo;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.security.MessageDigest;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 主 dex 里的壳加载器：
 *  1) 校验自身签名证书 SHA-256（防二次打包/重签改包）——不一致不加载；
 *  2) 轻量反调试/反注入（TracerPid、/proc/self/maps 里的 frida/gadget/linjector 等）——命中不加载；
 *  3) 从 assets 读加密的 core.dex（AES-128-GCM），密钥 = K1^K2^K3^签名哈希前 16 字节
 *     （K1/K2/K3 是每次构建随机生成的三段，构建脚本注入）；
 *  4) 解密后优先用 InMemoryDexClassLoader 在内存里加载（不落盘）；内存加载失败才回退旧的临时文件方式；
 *  5) 反射调用 Bootstrap 的静态方法。真正的业务逻辑都在加密的 core.dex 里。
 */
final class CoreBridge {

    private static final String ASSET = "d.dat";
    private static final String ENTRY = "com.whale.eggy120.Bootstrap";
    // 三段随机密钥 + 签名证书指纹（构建脚本按随机 key 与证书 hash 异或后填入，占位符被替换）
    private static final String K1 = "__K1__";
    private static final String K2 = "__K2__";
    private static final String K3 = "__K3__";
    private static final String CERT = "__CERT_SHA256__";

    private static Class<?> boot;
    private static byte[] signerHash;
    private static final Object LOCK = new Object();

    private CoreBridge() {}

    private static byte[] hex(String s) {
        byte[] o = new byte[s.length() / 2];
        for (int i = 0; i < o.length; i++) o[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        return o;
    }

    private static String toHex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(Character.forDigit((x >> 4) & 0xf, 16)).append(Character.forDigit(x & 0xf, 16));
        return sb.toString();
    }

    /** 当前安装包的签名证书 SHA-256（缓存） */
    private static byte[] signerHash(Context ctx) {
        if (signerHash != null) return signerHash;
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(),
                    PackageManager.GET_SIGNING_CERTIFICATES);
            SigningInfo si = pi == null ? null : pi.signingInfo;
            android.content.pm.Signature[] certs = null;
            if (si != null) {
                certs = si.hasMultipleSigners() ? si.getApkContentsSigners() : si.getSigningCertificateHistory();
            }
            if (certs == null || certs.length == 0) return null;
            byte[] h = MessageDigest.getInstance("SHA-256").digest(certs[0].toByteArray());
            signerHash = h;
            return h;
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean signerOk(Context ctx) {
        byte[] h = signerHash(ctx);
        return h != null && CERT.equalsIgnoreCase(toHex(h));
    }

    /** 轻量反调试/反注入：被 ptrace 跟踪，或内存映射里出现常见调试/注入框架就返回 true */
    private static boolean debugged() {
        BufferedReader r = null;
        try {
            r = new BufferedReader(new InputStreamReader(new FileInputStream("/proc/self/status"), "UTF-8"), 256);
            String ln;
            while ((ln = r.readLine()) != null) {
                if (ln.startsWith("TracerPid:")) {
                    if (!"0".equals(ln.substring(10).trim())) return true;
                    break;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (r != null) try {
                r.close();
            } catch (Throwable ignored) {
            }
        }
        BufferedReader m = null;
        try {
            m = new BufferedReader(new InputStreamReader(new FileInputStream("/proc/self/maps"), "UTF-8"), 8192);
            String ln;
            while ((ln = m.readLine()) != null) {
                String s = ln.toLowerCase();
                if (s.indexOf("frida") >= 0 || s.indexOf("gadget") >= 0 || s.indexOf("linjector") >= 0
                        || s.indexOf("substrate") >= 0 || s.indexOf("xposedbridge") >= 0) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (m != null) try {
                m.close();
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    private static byte[] key(Context ctx) {
        byte[] h = signerHash(ctx);
        if (h == null || h.length < 16) return null;
        try {
            byte[] a = hex(K1), b = hex(K2), c = hex(K3);
            byte[] k = new byte[16];
            for (int i = 0; i < 16; i++) k[i] = (byte) (a[i] ^ b[i] ^ c[i] ^ h[i]);
            return k;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Class<?> entry(Context ctx) {
        synchronized (LOCK) {
            if (boot != null) return boot;
            try {
                ctx = ctx.getApplicationContext();
                if (!signerOk(ctx)) return null;
                if (debugged()) return null;
                byte[] enc = readAsset(ctx, ASSET);
                if (enc == null || enc.length < 28) return null;
                byte[] k = key(ctx);
                if (k == null) return null;
                byte[] iv = new byte[12];
                System.arraycopy(enc, 0, iv, 0, 12);
                Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(k, "AES"), new GCMParameterSpec(128, iv));
                byte[] dex = c.doFinal(enc, 12, enc.length - 12);

                // 首选：内存加载（解密后的 dex 不落盘）
                try {
                    ClassLoader cl = new dalvik.system.InMemoryDexClassLoader(
                            new ByteBuffer[]{ByteBuffer.wrap(dex)}, ctx.getClassLoader());
                    Class<?> b = cl.loadClass(ENTRY);
                    if (b != null) {
                        boot = b;
                        return boot;
                    }
                } catch (Throwable ignored) {
                    boot = null;
                }

                // 回退：旧的临时文件 + DexClassLoader（某些 ROM 内存加载不可用时保底）
                File dir = ctx.getCodeCacheDir();
                StringBuilder name = new StringBuilder("c");
                String cs = "abcdefghjkmnpqrstuvwxyz23456789";
                int r = ((int) (System.nanoTime() ^ ctx.getPackageName().hashCode())) & 0x7fffffff;
                for (int i = 0; i < 9; i++) {
                    r = (r * 1103515245 + 12345) & 0x7fffffff;
                    name.append(cs.charAt(r % cs.length()));
                }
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

    static String status(Context ctx) {
        Object r = call(ctx, "status", new Class[]{Context.class}, ctx);
        return r instanceof String ? (String) r : "ERR";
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

    static boolean shizukuAlive(Context ctx) {
        return Boolean.TRUE.equals(call(ctx, "shizukuAlive", new Class[0]));
    }

    static boolean authorized(Context ctx) {
        return Boolean.TRUE.equals(call(ctx, "authorized", new Class[0]));
    }

    static int shellUid(Context ctx) {
        Object r = call(ctx, "shellUid", new Class[0]);
        return r instanceof Integer ? ((Integer) r) : -1;
    }

    static String deploy(Context ctx) {
        Object r = call(ctx, "deploy", new Class[]{Context.class}, ctx);
        return r instanceof String ? (String) r : "ERR";
    }

    static void setEnabled(Context ctx, boolean en) {
        call(ctx, "setEnabled", new Class[]{Context.class, boolean.class}, ctx, en);
    }

    static boolean isEnabled(Context ctx) {
        return Boolean.TRUE.equals(call(ctx, "isEnabled", new Class[]{Context.class}, ctx));
    }

    static long seenAt(Context ctx) {
        Object r = call(ctx, "seenAt", new Class[]{Context.class}, ctx);
        return r instanceof Long ? ((Long) r) : 0L;
    }

    static void setSeenAt(Context ctx, long ts) {
        call(ctx, "setSeenAt", new Class[]{Context.class, long.class}, ctx, ts);
    }

    static void cleanLegacy(Context ctx) {
        call(ctx, "cleanLegacy", new Class[]{Context.class}, ctx);
    }

    static void clearAll(Context ctx) {
        call(ctx, "clearAll", new Class[]{Context.class}, ctx);
    }
}
