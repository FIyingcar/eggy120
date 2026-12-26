package com.whale.eggy120;

/**
 * 纯逻辑：资源更新流程阶段判定（与 LSPosed 模块里的实现保持一致）。
 * 给定游戏日志尾部文本，判断当前是否正在走资源更新流程。
 */
public final class GuardLogic {

    /** 资源更新流程里的阶段名 */
    public static final String[] UPDATE_STAGES = {
            "PPKPrepareStage", "PPKPatchStage", "PPKPostStage",
            "NpkPrepareStage", "NpkPatchStage", "NpkPostStage",
            "DiffNpkPrepareStage", "DiffNPKPatchStage", "SmallPatchStage"
    };

    private GuardLogic() {}

    static boolean isUpdateStage(String stage) {
        for (String s : UPDATE_STAGES) {
            if (s.equals(stage)) return true;
        }
        return false;
    }

    /**
     * 日志尾部最后一条「更新阶段状态行」：
     * enter / jump_next / goto_stage → 该阶段还在跑，更新进行中；
     * exit → 该阶段已经走完；
     * 尾部窗口内根本没有更新阶段记录 → 不在更新。
     * 行格式：
     *   [18:05:40.434] M [SCRIPT] 2026-12-24 18:05:40,434 -  - NpkPostStage - INFO - enter
     */
    public static boolean isPipelineBusy(String tail) {
        return isPipelineBusy(tail, 0, 0);
    }

    /**
     * logMtimeMs/nowMs > 0 时加一道陈旧判定：日志超过 10 分钟没再更新（游戏进程已死，更新流程被中途打断），
     * 末尾遗留的 "enter" 不再算「正在更新」，避免守卫永远误以为在更新。
     */
    public static boolean isPipelineBusy(String tail, long logMtimeMs, long nowMs) {
        if (logMtimeMs > 0 && nowMs > logMtimeMs && nowMs - logMtimeMs > 10L * 60 * 1000) return false;
        if (tail == null || tail.length() == 0) return false;
        String[] lines = tail.split("\n");
        for (int i = lines.length - 1; i >= 0; i--) {
            String l = lines[i];
            int p = l.indexOf(" - INFO - ");
            if (p < 0) continue;
            String before = l.substring(0, p);
            int sp = before.lastIndexOf(" - ");
            if (sp < 0) continue;
            String stage = before.substring(sp + 3).trim();
            if (!isUpdateStage(stage)) continue;
            String action = l.substring(p + " - INFO - ".length()).trim();
            if (action.startsWith("enter") || action.startsWith("jump_next") || action.startsWith("goto_stage")) {
                return true;
            }
            if (action.startsWith("exit")) {
                return false;
            }
            // 其它是阶段内部的数据日志，跳过继续往前找
        }
        return false;
    }

    /** UTF-8 尾部的安全截取（不切断多字节字符） */
    public static String tailText(byte[] data, int max) {
        if (data == null) return "";
        int from = Math.max(0, data.length - max);
        // 跳过 UTF-8 续字节，避免半个汉字
        while (from < data.length && (data[from] & 0xC0) == 0x80) from++;
        try {
            return new String(data, from, data.length - from, "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }
}
