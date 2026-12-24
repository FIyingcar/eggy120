package com.whale.eggy120;

import java.io.File;

/** PC 端命令行测试入口：java com.whale.eggy120.Main <script.npk> [--dry] */
public class Main {
    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.out.println("usage: Main <script.npk> [--dry]");
            return;
        }
        long t0 = System.currentTimeMillis();
        NpkPatcher.Result r = NpkPatcher.patchFile(new File(args[0]), args.length > 1);
        System.out.println("changed=" + r.changed
                + " foundRender=" + r.foundRender + " foundSetting=" + r.foundSetting
                + " renderOk=" + r.renderOk + " settingOk=" + r.settingOk
                + " foundPoints=" + r.foundPoints
                + " note=" + r.note
                + " time=" + (System.currentTimeMillis() - t0) + "ms");
    }
}
