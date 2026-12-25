package com.whale.eggy120;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.FileOutputStream;
import java.security.SecureRandom;

/** 工作目录 / token / 文件路径（全部随机命名，放应用自己的外部 files 目录，shell 可访问、别的 App 不可读） */
final class Paths {

    private static final String[] A = {"Atlas", "Aurora", "Breeze", "Cedar", "Delta", "Ember", "Frost", "Grove",
            "Harbor", "Ivory", "Jade", "Kite", "Lumen", "Maple", "Nimbus", "Onyx", "Prism", "Quartz",
            "Ridge", "Sable", "Terra", "Umbra", "Violet", "Willow", "Xenon", "Zephyr"};
    private static final String[] B = {"Sync", "Flow", "Cache", "State", "Note", "Index", "Model", "Buffer",
            "Trace", "Frame", "Slot", "Node", "Pool", "Tile", "Latch"};

    private Paths() {}

    static File extBase(Context ctx) {
        return ctx.getExternalFilesDir(null);
    }

    private static String rand(SecureRandom r) {
        String chars = "abcdefghjkmnpqrstuvwxyz23456789";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 8; i++) sb.append(chars.charAt(r.nextInt(chars.length())));
        return sb.toString();
    }

    /** 确保工作根目录 + token + backend jar 就绪，返回工作根目录 */
    static synchronized File ensureWork(Context ctx) {
        ctx = ctx.getApplicationContext();
        SharedPreferences sp = ctx.getSharedPreferences("st", Context.MODE_PRIVATE);
        SecureRandom r = new SecureRandom();
        String rel = sp.getString("s5", null);
        File root;
        if (rel == null) {
            rel = A[r.nextInt(A.length)] + "/" + B[r.nextInt(B.length)];
            sp.edit().putString("s5", rel).commit();
        }
        root = new File(extBase(ctx), rel);
        root.mkdirs();

        File tf = new File(root, "t");
        if (!tf.exists()) {
            try {
                byte[] tok = new byte[32];
                r.nextBytes(tok);
                StringBuilder hex = new StringBuilder();
                for (byte b : tok) hex.append(String.format("%02x", b));
                writeFile(tf, hex.toString().getBytes("US-ASCII"));
            } catch (Throwable ignored) {}
        }
        File jar = new File(root, "b.jar");
        if (!jar.exists() || jar.length() < 1000) {
            try {
                java.io.InputStream in = ctx.getAssets().open("b.jar");
                FileOutputStream fo = new FileOutputStream(jar);
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) fo.write(buf, 0, n);
                fo.getFD().sync();
                fo.close();
                in.close();
            } catch (Throwable ignored) {}
        }
        return root;
    }

    static String token(Context ctx) {
        try {
            File root = ensureWork(ctx);
            File tf = new File(root, "t");
            byte[] b = java.nio.file.Files.readAllBytes(tf.toPath());
            return new String(b, "UTF-8").trim();
        } catch (Throwable t) {
            return "";
        }
    }

    static File portFile(Context ctx) {
        return new File(ensureWork(ctx), "p");
    }

    static File jarFile(Context ctx) {
        return new File(ensureWork(ctx), "b.jar");
    }

    static String stamp(Context ctx) {
        try {
            String t = token(ctx);
            return t.hashCode() + "";
        } catch (Throwable e) {
            return "0";
        }
    }

    private static void writeFile(File f, byte[] b) throws Exception {
        File tmp = new File(f.getParentFile(), "." + f.getName() + "x");
        FileOutputStream fo = new FileOutputStream(tmp);
        fo.write(b);
        fo.getFD().sync();
        fo.close();
        tmp.renameTo(f);
    }
}
