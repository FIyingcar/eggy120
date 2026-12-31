package com.whale.eggy120;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 私有目录加密仓：把补丁的原版条目备份加密后藏进 5 个随机命名的文件。
 *
 * 位置：/data/user/0/<pkg>/files/<随机目录>/<随机文件>（应用私有目录，本机其他 App / shell 都读不到）
 * 5 个随机名文件（每次安装生成一次，命名有章法：斜杠分层 + 单词 + 驼峰 + 随机后缀）：
 *   1 meta    加密索引（记录另外 4 个文件名、备份摘要）
 *   2 data-a  加密备份 A
 *   3 data-b  加密备份 B（镜像）
 *   4 share-a 主密钥碎片 A（藏在 2KB 随机噪声里）
 *   5 share-b 主密钥碎片 B（兼做诱饵缓存）
 *
 * 加密：AES-256-GCM；主密钥 K = shareA XOR shareB，只在运行时内存重组；
 * 分角色密钥 = SHA-256(K || role || salt)，盐随机 16 字节存 SharedPreferences。
 */
final class Locker {

    private static final int MAGIC_BACKUP = 0x424B5032; // BKP2
    private static final int MAGIC_META = 0x4D455441;   // META
    private static final int IV_LEN = 12;
    private static final int TAG_BITS = 128;
    private static final int SHARE_FILE_LEN = 2048;

    static final class BackupData {
        String stamp;
        List<Object[]> entries = new ArrayList<>(); // {Integer offset, byte[] raw}
    }

    private final Context ctx;
    private final SecureRandom rnd = new SecureRandom();
    private byte[] keyCache;

    Locker(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    // ---------------------------------------------------------------- 随机命名

    private static final String[] W1 = {
            "Atlas", "Aurora", "Breeze", "Cedar", "Delta", "Ember", "Frost", "Grove",
            "Harbor", "Ivory", "Jade", "Kite", "Lumen", "Maple", "Nimbus", "Onyx",
            "Prism", "Quartz", "Ridge", "Sable", "Terra", "Umbra", "Violet", "Willow",
            "Xenon", "Yarrow", "Zephyr", "Amber", "Coral", "Drift", "Echo", "Flint"
    };
    private static final String[] W2 = {
            "Cache", "State", "Prefs", "Store", "Sync", "Flow", "Note", "Index",
            "Meta", "Journal", "Buffer", "Fragment", "Trace", "Model", "Bundle",
            "Record", "Slot", "CachePool", "Ledger", "Latch", "Node", "Tile"
    };
    private static final String[] EXT = {"dat", "bin", "cache", "db", "state", "raw", "tmp"};

    private String pick(String[] a) {
        return a[rnd.nextInt(a.length)];
    }

    private String randomRelPath() {
        String d1 = pick(W1);
        String d2 = pick(W1) + pick(W2);
        String fn = pick(W2).toLowerCase() + pick(W1) + ".";
        StringBuilder sb = new StringBuilder(fn);
        String chars = "abcdefghjkmnpqrstuvwxyz23456789"; // 少用易混字符
        for (int i = 0; i < 3; i++) sb.append(chars.charAt(rnd.nextInt(chars.length())));
        sb.append('.').append(pick(EXT));
        return d1 + "/" + d2 + "/" + sb;
    }

    // ---------------------------------------------------------------- AES 工具

    private static byte[] sha256(byte[] a, byte[] b, byte[] c, byte[] d) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            if (a != null) md.update(a);
            if (b != null) md.update(b);
            if (c != null) md.update(c);
            if (d != null) md.update(d);
            return md.digest();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static byte[] sha256(byte[] a) {
        return sha256(a, null, null, null);
    }

    private byte[] derive(String role) {
        byte[] salt = hex(Kv.get(ctx, "q0", ""));
        if (salt == null) salt = new byte[16];
        byte[] k = masterKey();
        return sha256(k, role.getBytes(), salt, null);
    }

    private byte[] aesEnc(byte[] key, byte[] plain) throws Exception {
        byte[] iv = new byte[IV_LEN];
        rnd.nextBytes(iv);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
        byte[] ct = c.doFinal(plain);
        byte[] out = new byte[IV_LEN + ct.length];
        System.arraycopy(iv, 0, out, 0, IV_LEN);
        System.arraycopy(ct, 0, out, IV_LEN, ct.length);
        return out;
    }

    private byte[] aesDec(byte[] key, byte[] data) throws Exception {
        if (data == null || data.length < IV_LEN + 16) return null;
        byte[] iv = new byte[IV_LEN];
        System.arraycopy(data, 0, iv, 0, IV_LEN);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
        return c.doFinal(data, IV_LEN, data.length - IV_LEN);
    }

    // ---------------------------------------------------------------- 初始化 5 文件

    private File filesDir() {
        return ctx.getFilesDir();
    }

    private File f(String key) {
        String p = Kv.get(ctx, key, null);
        if (p == null) return null;
        File f = new File(filesDir(), p);
        // 防路径穿越
        try {
            String root = filesDir().getCanonicalPath();
            String fp = f.getCanonicalPath();
            if (!fp.startsWith(root + File.separator)) return null;
            return f;
        } catch (IOException e) {
            return null;
        }
    }

    /** 初始化（幂等）：生成 5 个随机路径与密钥碎片 */
    synchronized void ensureInit() {
        if (Kv.has(ctx, "p0") && Kv.has(ctx, "q3") && Kv.has(ctx, "q4")) {
            cleanupOrphans();
            return;
        }
        try {
            // 清理旧的半初始化（只清本仓的键，不碰补丁开关/最近触发）
            Kv.remove(ctx, "p0", "p1", "p2", "p3", "p4", "q0", "q3", "q4");
            String[] paths = new String[5];
            for (int i = 0; i < 5; i++) {
                boolean dup;
                do {
                    paths[i] = randomRelPath();
                    dup = false;
                    for (int j = 0; j < i; j++) if (paths[j].equals(paths[i])) dup = true;
                } while (dup);
            }
            byte[] salt = new byte[16];
            rnd.nextBytes(salt);
            // 主密钥：K = A XOR B
            byte[] k = new byte[32];
            rnd.nextBytes(k);
            byte[] a = new byte[32];
            rnd.nextBytes(a);
            byte[] b = new byte[32];
            for (int i = 0; i < 32; i++) b[i] = (byte) (k[i] ^ a[i]);
            int offA = rnd.nextInt(SHARE_FILE_LEN - 64);
            int offB = rnd.nextInt(SHARE_FILE_LEN - 64);

            byte[] fa = noise(SHARE_FILE_LEN);
            System.arraycopy(a, 0, fa, offA, 32);
            byte[] fb = noise(SHARE_FILE_LEN);
            System.arraycopy(b, 0, fb, offB, 32);

            for (int i = 0; i < 5; i++) {
                File pf = new File(filesDir(), paths[i]);
                if (pf.getParentFile() != null) pf.getParentFile().mkdirs();
            }
            writeAtomic(new File(filesDir(), paths[3]), fa);
            writeAtomic(new File(filesDir(), paths[4]), fb);
            // 其余 3 个先放随机噪声当占位
            writeAtomic(new File(filesDir(), paths[1]), noise(256));
            writeAtomic(new File(filesDir(), paths[2]), noise(256));

            Kv.put(ctx, "p0", paths[0]); // meta
            Kv.put(ctx, "p1", paths[1]); // backup A
            Kv.put(ctx, "p2", paths[2]); // backup B
            Kv.put(ctx, "p3", paths[3]); // share A
            Kv.put(ctx, "p4", paths[4]); // share B
            Kv.put(ctx, "q0", hex(salt));
            Kv.put(ctx, "q3", String.valueOf(offA));
            Kv.put(ctx, "q4", String.valueOf(offB));
            keyCache = null;

            // 先写一份无备份的 meta（标记已初始化）
            storeMeta(0, new byte[32]);
            cleanupOrphans();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /** 删掉 files 目录里不属于当前 5 个路径的文件与空目录（历史残留的孤儿），保证私有目录里只此 5 个 */
    private void cleanupOrphans() {
        try {
            java.util.HashSet<String> keep = new java.util.HashSet<>();
            for (String k : new String[]{"p0", "p1", "p2", "p3", "p4"}) {
                File f = f(k);
                if (f != null) keep.add(f.getCanonicalPath());
            }
            keep.add(new File(filesDir(), GuardEngine.STATE_NAME).getCanonicalPath());
            deleteOther(filesDir(), keep);
        } catch (Throwable ignored) {
        }
    }

    private static void deleteOther(File dir, java.util.HashSet<String> keep) {
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File c : list) {
            try {
                String cp = c.getCanonicalPath();
                if (keep.contains(cp)) continue;
                if (c.isDirectory()) {
                    deleteOther(c, keep);
                    String[] left = c.list();
                    if (left != null && left.length == 0) c.delete();
                } else {
                    c.delete();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private byte[] noise(int n) {
        byte[] b = new byte[n];
        rnd.nextBytes(b);
        return b;
    }

    private byte[] masterKey() {
        if (keyCache != null) return keyCache;
        try {
            byte[] fa = readAll(f("p3"));
            byte[] fb = readAll(f("p4"));
            int offA = Integer.parseInt(Kv.get(ctx, "q3", "0"));
            int offB = Integer.parseInt(Kv.get(ctx, "q4", "0"));
            if (fa == null || fb == null || fa.length < offA + 32 || fb.length < offB + 32) return null;
            byte[] k = new byte[32];
            for (int i = 0; i < 32; i++) k[i] = (byte) (fa[offA + i] ^ fb[offB + i]);
            keyCache = k;
            return k;
        } catch (Exception e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- meta / backup 存取

    private void storeMeta(int dataLen, byte[] dataSha) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bos);
        out.writeInt(MAGIC_META);
        out.writeInt(1);
        out.writeInt(dataLen);
        out.write(dataSha);
        out.close();
        byte[] enc = aesEnc(derive("meta"), bos.toByteArray());
        writeAtomic(f("p0"), enc);
    }

    private void writeAtomic(File target, byte[] data) throws IOException {
        if (target == null) throw new IOException("no file");
        File tmp = new File(target.getParentFile(), "." + target.getName() + "x");
        FileOutputStream fo = new FileOutputStream(tmp);
        try {
            fo.write(data);
            fo.getFD().sync();
        } finally {
            fo.close();
        }
        if (!tmp.renameTo(target)) {
            target.delete();
            if (!tmp.renameTo(target)) {
                tmp.delete();
                throw new IOException("rename fail");
            }
        }
    }

    private static byte[] readAll(File f) throws IOException {
        if (f == null || !f.exists()) return null;
        FileInputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        } finally {
            in.close();
        }
    }

    synchronized boolean hasBackup() {
        try {
            BackupData d = loadBackups();
            return d != null && !d.entries.isEmpty();
        } catch (Throwable t) {
            return false;
        }
    }

    /** 把 NpkPatcher.Result.backups 加密存进私有仓 */
    synchronized boolean storeBackups(String stamp, List<Object[]> backups) {
        try {
            ensureInit();
            if (backups == null || backups.isEmpty()) return false;
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bos);
            out.writeInt(MAGIC_BACKUP);
            out.writeInt(2); // v2：每条多存「打补丁后的条目字节」，还原前用来校验备份是否对应当前文件
            out.writeInt(backups.size());
            for (Object[] e : backups) {
                int off = ((Integer) e[0]).intValue();
                byte[] dat = (byte[]) e[1];
                byte[] pat = (e.length > 2 && e[2] instanceof byte[]) ? (byte[]) e[2] : null;
                out.writeInt(off);
                out.writeInt(dat.length);
                out.write(dat);
                if (pat != null && pat.length == dat.length) {
                    out.writeInt(pat.length);
                    out.write(pat);
                } else {
                    out.writeInt(0);
                }
            }
            out.flush();
            byte[] plain = bos.toByteArray();
            byte[] h = sha256(plain);

            // 两个镜像各用不同 IV
            writeAtomic(f("p1"), aesEnc(derive("data"), plain));
            writeAtomic(f("p2"), aesEnc(derive("data"), plain));
            storeMeta(plain.length, h);
            keyCache = null;
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    synchronized BackupData loadBackups() {
        try {
            ensureInit();
            byte[] metaEnc = readAll(f("p0"));
            if (metaEnc == null) return null;
            byte[] mp = aesDec(derive("meta"), metaEnc);
            if (mp == null) return null;
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(mp));
            if (in.readInt() != MAGIC_META) return null;
            int ver = in.readInt();
            int dataLen = in.readInt();
            byte[] h = new byte[32];
            in.readFully(h);
            if (ver != 1 || dataLen <= 0) return null;

            byte[] enc = readAll(f("p1"));
            byte[] dec = aesDec(derive("data"), enc);
            if (dec == null) {
                // 试镜像 B
                dec = aesDec(derive("data"), readAll(f("p2")));
            }
            if (dec == null || dec.length != dataLen) return null;
            if (!MessageDigest.isEqual(sha256(dec), h)) return null;

            DataInputStream din = new DataInputStream(new ByteArrayInputStream(dec));
            if (din.readInt() != MAGIC_BACKUP) return null;
            int v = din.readInt();
            if (v != 1 && v != 2) return null;
            int n = din.readInt();
            if (n <= 0 || n > 16) return null;
            BackupData bd = new BackupData();
            for (int i = 0; i < n; i++) {
                int off = din.readInt();
                int len = din.readInt();
                if (off < 0 || len <= 0 || len > (1 << 24)) return null;
                byte[] dat = new byte[len];
                din.readFully(dat);
                byte[] pat = null;
                if (v >= 2) {
                    int plen = din.readInt();
                    if (plen < 0 || plen > (1 << 24)) return null;
                    if (plen > 0) {
                        if (plen != len) return null;
                        pat = new byte[plen];
                        din.readFully(pat);
                    }
                }
                bd.entries.add(pat != null ? new Object[]{off, dat, pat} : new Object[]{off, dat});
            }
            return bd;
        } catch (Throwable t) {
            return null;
        }
    }

    synchronized void clearAll() {
        try {
            for (String k : new String[]{"p0", "p1", "p2", "p3", "p4"}) {
                File f = f(k);
                if (f != null) f.delete();
            }
            // 目录里空壳留着也没关系
            Kv.remove(ctx, "p0", "p1", "p2", "p3", "p4", "q0", "q3", "q4");
            keyCache = null;
            cleanupOrphans();
        } catch (Throwable ignored) {
        }
    }

    // ---------------------------------------------------------------- utils

    private static String hex(byte[] b) {
        if (b == null) return "";
        char[] h = "0123456789abcdef".toCharArray();
        char[] out = new char[b.length * 2];
        for (int i = 0; i < b.length; i++) {
            out[i * 2] = h[(b[i] >> 4) & 15];
            out[i * 2 + 1] = h[b[i] & 15];
        }
        return new String(out);
    }

    private static byte[] hex(String s) {
        if (s == null || (s.length() & 1) != 0) return null;
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            try {
                out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
            } catch (Exception e) {
                return null;
            }
        }
        return out;
    }
}
