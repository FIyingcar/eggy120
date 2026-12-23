package com.whale.eggy120;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * LSPosed 入口：蛋仔派对进程启动早期（Application 创建之前）检查并自动给 script.npk 打 120 帧补丁。
 *
 * 只读写游戏自己的外置数据目录，不需要 root，不 hook 任何游戏业务方法。
 * 缓存：同目录 .eggy120_cache 记录已处理文件的 lastModified+length，游戏更新（文件变化）后自动重新打补丁。
 */
public class XposedEntry implements IXposedHookLoadPackage {

    private static final String PKG = "com.netease.party";
    private static final String TAG = "eggy120";
    private static boolean done = false;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) throws Throwable {
        if (!PKG.equals(lp.packageName)) return;
        if (lp.processName != null && !PKG.equals(lp.processName)) return; // 只处理主进程
        if (done) return;
        done = true;
        try {
            doPatch();
        } catch (Throwable t) {
            XposedBridge.log(TAG + " err: " + t);
        }
    }

    private static File findScript() {
        String[] cands = {
                "/sdcard/Android/data/" + PKG + "/files/NeoX/Documents/script.npk",
                "/storage/emulated/0/Android/data/" + PKG + "/files/NeoX/Documents/script.npk",
                "/mnt/sdcard/Android/data/" + PKG + "/files/NeoX/Documents/script.npk",
        };
        for (String p : cands) {
            File f = new File(p);
            if (f.exists()) return f;
        }
        return null;
    }

    private static void doPatch() {
        File f = findScript();
        if (f == null) {
            XposedBridge.log(TAG + ": script.npk not found");
            return;
        }
        long lm = f.lastModified();
        long len = f.length();
        String want = lm + " " + len;
        File cache = new File(f.getParentFile(), ".eggy120_cache");
        try {
            if (cache.exists() && want.equals(readText(cache))) {
                XposedBridge.log(TAG + ": cache hit, skip");
                return;
            }
        } catch (Throwable ignored) {
        }

        try {
            long t0 = System.currentTimeMillis();
            NpkPatcher.Result r = NpkPatcher.patchFile(f, false);
            long cost = System.currentTimeMillis() - t0;
            XposedBridge.log(TAG + " patch: changed=" + r.changed + " foundRender=" + r.foundRender
                    + " foundSetting=" + r.foundSetting + " renderOk=" + r.renderOk + " settingOk=" + r.settingOk
                    + " note=" + r.note + " cost=" + cost + "ms");
            if (r.renderOk && r.settingOk) {
                try {
                    writeText(cache, f.lastModified() + " " + f.length());
                } catch (Throwable t) {
                    XposedBridge.log(TAG + " cache write err: " + t);
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + " patch failed: " + t);
        }
    }

    private static String readText(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[256];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), "UTF-8").trim();
        } finally {
            in.close();
        }
    }

    private static void writeText(File f, String s) throws Exception {
        FileOutputStream out = new FileOutputStream(f);
        try {
            out.write(s.getBytes("UTF-8"));
        } finally {
            out.close();
        }
    }
}
