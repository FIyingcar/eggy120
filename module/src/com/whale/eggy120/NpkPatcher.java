package com.whale.eggy120;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * 蛋仔派对 script.npk 的 120 帧补丁引擎（纯 Java，可直接在 PC 上跑，也可在 Android 模块内跑）。
 *
 * 做三件事实：
 *  1) RenderManager(1674.pyc)：__init__ 里 _high_fps_120 = True；类体 ALLOW_120_NON_PC = True；
 *     _refresh_fps_set 去掉 force 早退。
 *  2) GameSettingHelper(6152.pyc)：设置页帧率「高」选项改为「120帧」（value 1->2，文案 key 换成 UI_SETTING_FPS_MODE_120）。
 *  3) 其余条目不碰；补丁后条目长度保持不变（与索引表完全一致，不改 NPK 索引）。
 */
final class NpkPatcher {

    static final class Result {
        boolean changed;
        boolean foundRender, foundSetting;
        boolean renderOk, settingOk;
        /** 成功定位/命中的补丁点数：P1 P2 P8 P4(设置项选项表)，满 4 个；0 表示 4 个点全没了 */
        int foundPoints;
        String note = "";
        /** 备份记录：元素为 {Integer 条目在文件里的偏移, byte[] 改写前的原始加密字节}；只有真正改写条目时才记录 */
        final List<Object[]> backups = new ArrayList<>();
    }

    private static final byte[] S_HIGH = "UI_SETTING_FPS_MODE_HIGH".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] S_120 = "UI_SETTING_FPS_MODE_120".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] K_RENDER = "_high_fps_120".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] K_SETTING = "UI_SETTING_FPS_MODE_HIGH".getBytes(StandardCharsets.US_ASCII);

    // ---------------------------------------------------------------- byte helpers

    static int le32(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }

    static int le16(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8);
    }

    static int indexOf(byte[] hay, byte[] needle, int from) {
        int n = hay.length, m = needle.length;
        if (m == 0) return from;
        byte first = needle[0];
        for (int i = from; i + m <= n; i++) {
            if (hay[i] != first) continue;
            int j = 1;
            while (j < m && hay[i + j] == needle[j]) j++;
            if (j == m) return i;
        }
        return -1;
    }

    static int indexOfRange(byte[] hay, byte[] needle, int from, int to) {
        int m = needle.length;
        if (m == 0) return from;
        byte first = needle[0];
        int end = Math.min(to, hay.length) - m;
        for (int i = from; i <= end; i++) {
            if (hay[i] != first) continue;
            int j = 1;
            while (j < m && hay[i + j] == needle[j]) j++;
            if (j == m) return i;
        }
        return -1;
    }

    static boolean contains(byte[] hay, byte[] needle) {
        return indexOf(hay, needle, 0) >= 0;
    }

    // ---------------------------------------------------------------- codec

    static byte[] rev(byte[] s) {
        int n = s.length;
        byte[] o = new byte[n];
        for (int i = 0; i < n; i++) {
            int v = s[i] & 0xFF;
            if (i < 128) v ^= 154;
            o[n - 1 - i] = (byte) v;
        }
        return o;
    }

    static byte[] revInv(byte[] s) {
        int n = s.length;
        byte[] o = new byte[n];
        for (int i = 0; i < n; i++) {
            int v = s[n - 1 - i] & 0xFF;
            if (i < 128) v ^= 154;
            o[i] = (byte) v;
        }
        return o;
    }

    static byte[] inflate(byte[] z, int hint) {
        Inflater inf = new Inflater();
        inf.setInput(z);
        ByteArrayOutputStream bos = new ByteArrayOutputStream(Math.max(hint, 4096));
        byte[] buf = new byte[16384];
        try {
            while (!inf.finished()) {
                int n = inf.inflate(buf);
                if (n == 0) {
                    if (inf.needsInput() || inf.needsDictionary()) break;
                }
                bos.write(buf, 0, n);
            }
        } catch (DataFormatException e) {
            // fall through: return what we have
        } finally {
            inf.end();
        }
        return bos.toByteArray();
    }

    static byte[] deflate(byte[] in, int level) {
        Deflater def = new Deflater(level);
        def.setInput(in);
        def.finish();
        ByteArrayOutputStream bos = new ByteArrayOutputStream(Math.max(in.length / 2, 1024));
        byte[] buf = new byte[16384];
        while (!def.finished()) {
            int n = def.deflate(buf);
            if (n > 0) bos.write(buf, 0, n);
        }
        def.end();
        return bos.toByteArray();
    }

    /** pyc 解密：条目数据 -> pyc 明文 */
    static byte[] decodeEntry(byte[] raw, int origHint) {
        byte[] z = Rotor.dec().decrypt(raw);
        byte[] inner = inflate(z, origHint);
        return rev(inner);
    }

    /** pyc 加密：返回 <= maxLen 的条目数据（尾部补 0），超长返回 null */
    static byte[] encodeEntry(byte[] pyc, int maxLen) {
        byte[] inner = revInv(pyc);
        byte[] z = deflate(inner, 9);
        if (z.length > maxLen) {
            // 试其它压缩级别/策略
            int[] levels = {9, 8, 7, 6};
            int[] strategies = {Deflater.DEFAULT_STRATEGY, Deflater.FILTERED, Deflater.HUFFMAN_ONLY};
            for (int lv : levels) {
                for (int st : strategies) {
                    Deflater def = new Deflater(lv);
                    def.setStrategy(st);
                    def.setInput(inner);
                    def.finish();
                    ByteArrayOutputStream bos = new ByteArrayOutputStream(inner.length / 2);
                    byte[] buf = new byte[16384];
                    while (!def.finished()) {
                        int n = def.deflate(buf);
                        if (n > 0) bos.write(buf, 0, n);
                    }
                    def.end();
                    byte[] cand = bos.toByteArray();
                    if (cand.length <= maxLen && cand.length < z.length) z = cand;
                    if (z.length <= maxLen) break;
                }
                if (z.length <= maxLen) break;
            }
        }
        if (z.length > maxLen) { System.out.println("deflate too long: " + z.length + " > " + maxLen); return null; }
        byte[] padded = Arrays.copyOf(z, maxLen);
        return Rotor.enc().encrypt(padded);
    }

    /** 压缩超长时，清空根 code object 的 lnotab（行号表，不影响执行）再压缩 */
    static byte[] trimLnotab(byte[] pyc) {
        Marshal.CodeObj root;
        try {
            root = Marshal.parse(pyc);
        } catch (Exception e) {
            return null;
        }
        if (root.lnotabDataStart < 5 || root.lnotabLen <= 0) return null;
        int end = root.lnotabDataStart;
        byte[] out = Arrays.copyOf(pyc, end);
        out[end - 4] = 0;
        out[end - 3] = 0;
        out[end - 2] = 0;
        out[end - 1] = 0;
        return out;
    }

    static byte[] encodeWithTrim(byte[] pyc, int maxLen) {
        byte[] enc = encodeEntry(pyc, maxLen);
        if (enc != null) return enc;
        byte[] t = trimLnotab(pyc);
        if (t != null) {
            enc = encodeEntry(t, maxLen);
            if (enc != null) return enc;
        }
        // 还装不下：把整棵 code object 树的行号表(lnotab)内容全部清 0（长度不变，只影响 traceback 行号）
        byte[] z = zeroAllLnotabs(pyc);
        if (z != null && z != pyc) {
            enc = encodeEntry(z, maxLen);
            if (enc != null) return enc;
        }
        return null;
    }

    private static byte[] zeroAllLnotabs(byte[] pyc) {
        Marshal.CodeObj root;
        try {
            root = Marshal.parse(pyc);
        } catch (Exception e) {
            return null;
        }
        List<Marshal.CodeObj> all = new ArrayList<>();
        collect(root, all);
        boolean any = false;
        byte[] out = pyc.clone();
        for (Marshal.CodeObj c : all) {
            int st = c.lnotabDataStart, len = c.lnotabLen;
            if (st < 0 || len <= 0 || st + len > out.length) continue;
            for (int i = 0; i < len; i++) {
                if (out[st + i] != 0) { out[st + i] = 0; any = true; }
            }
        }
        return any ? out : pyc;
    }

    // ---------------------------------------------------------------- pyc patch helpers

    private static String s(byte[] b) {
        return b == null ? "" : new String(b, StandardCharsets.ISO_8859_1);
    }

    private static int nameIdx(Marshal.CodeObj c, String name) {
        for (int i = 0; i < c.names.size(); i++) {
            if (s(c.names.get(i)).equals(name)) return i;
        }
        return -1;
    }

    private static void collect(Object o, List<Marshal.CodeObj> out) {
        if (o instanceof Marshal.CodeObj) {
            Marshal.CodeObj c = (Marshal.CodeObj) o;
            out.add(c);
            for (Object k : c.consts) collect(k, out);
        } else if (o instanceof Marshal.TupleObj) {
            for (Object k : ((Marshal.TupleObj) o).items) collect(k, out);
        } else if (o instanceof List) {
            for (Object k : (List<?>) o) collect(k, out);
        }
    }

    // ---------------------------------------------------------------- patch: RenderManager

    static boolean patchRender(byte[] pyc, Result r) {
        Marshal.CodeObj root;
        try {
            root = Marshal.parse(pyc);
        } catch (Exception e) {
            r.note += "render parse err:" + e;
            return false;
        }
        List<Marshal.CodeObj> all = new ArrayList<>();
        collect(root, all);

        Marshal.CodeObj init = null, cls = null, refresh = null;
        for (Marshal.CodeObj c : all) {
            String nm = s(c.name);
            if ("__init__".equals(nm) && nameIdx(c, "_high_fps_120") >= 0) init = c;
            else if ("RenderManager".equals(nm)) cls = c;
            else if ("_refresh_fps_set".equals(nm)) refresh = c;
        }
        if (init == null || cls == null || refresh == null) {
            r.note += "render: missing fn(init=" + (init != null) + ",cls=" + (cls != null) + ",refresh=" + (refresh != null) + ")";
            return false;
        }
        boolean ok = true;

        // P1: __init__ 里 self._high_fps_120 = False -> True
        int fi = nameIdx(init, "False"), ti = nameIdx(init, "True"), hi = nameIdx(init, "_high_fps_120");
        if (fi < 0 || ti < 0 || hi < 0 || init.codeStart < 0) {
            r.note += "render: init names missing";
            ok = false;
        } else {
            byte[] oldP = {0x6d, (byte) fi, (byte) (fi >> 8), (byte) 0x83, 0, 0, (byte) 0xa7, (byte) hi, (byte) (hi >> 8)};
            byte[] newP = {0x6d, (byte) ti, (byte) (ti >> 8), (byte) 0x83, 0, 0, (byte) 0xa7, (byte) hi, (byte) (hi >> 8)};
            int p1 = indexOfRange(pyc, oldP, init.codeStart, init.codeStart + init.code.length);
            if (p1 >= 0) {
                System.arraycopy(newP, 0, pyc, p1, newP.length);
                r.foundPoints++;
            } else if (indexOfRange(pyc, newP, init.codeStart, init.codeStart + init.code.length) >= 0) {
                r.foundPoints++; // 已打
            } else {
                r.note += "render: P1 pattern not found";
                ok = false;
            }
        }

        // P2: RenderManager.ALLOW_120_NON_PC = False -> True
        int fi2 = nameIdx(cls, "False"), ti2 = nameIdx(cls, "True"), ai = nameIdx(cls, "ALLOW_120_NON_PC");
        if (fi2 < 0 || ti2 < 0 || ai < 0 || cls.codeStart < 0) {
            r.note += "render: cls names missing";
            ok = false;
        } else {
            byte[] oldP = {(byte) 0xae, (byte) fi2, (byte) (fi2 >> 8), (byte) 0xaa, (byte) ai, (byte) (ai >> 8)};
            byte[] newP = {(byte) 0xae, (byte) ti2, (byte) (ti2 >> 8), (byte) 0xaa, (byte) ai, (byte) (ai >> 8)};
            int p2 = indexOfRange(pyc, oldP, cls.codeStart, cls.codeStart + cls.code.length);
            if (p2 >= 0) {
                System.arraycopy(newP, 0, pyc, p2, newP.length);
                r.foundPoints++;
            } else if (indexOfRange(pyc, newP, cls.codeStart, cls.codeStart + cls.code.length) >= 0) {
                r.foundPoints++; // 已打
            } else {
                r.note += "render: P2 pattern not found";
                ok = false;
            }
        }

        // P8: _refresh_fps_set 去掉 force 早退 return None（2c 85 ?? ?? 8e 00 00 -> a1 00 00）
        // - 旧版（59MB 包）只有低帧块一处 8e；
        // - 新版（60.5MB 包）把高帧块那处原本的 a1 也改成了 8e，两处都要改回 a1 才和旧版补丁后形态一致。
        {
            int base = refresh.codeStart, len = refresh.code.length;
            int found = 0;
            if (base >= 0) {
                for (int i = base; i + 6 < base + len; i++) {
                    if (pyc[i] == 0x2c && pyc[i + 1] == (byte) 0x85 && pyc[i + 4] == (byte) 0x8e
                            && pyc[i + 5] == 0 && pyc[i + 6] == 0) {
                        pyc[i + 4] = (byte) 0xa1;
                        found++;
                    }
                }
                if (found == 0) {
                    for (int i = base; i + 6 < base + len; i++) {
                        if (pyc[i] == 0x2c && pyc[i + 1] == (byte) 0x85 && pyc[i + 4] == (byte) 0xa1
                                && pyc[i + 5] == 0 && pyc[i + 6] == 0) {
                            found++;
                        }
                    }
                }
            }
            if (found == 0) {
                r.note += "render: P8 pattern not found";
                ok = false;
            } else {
                r.foundPoints++; // P3/P8：_refresh_fps_set 早退点
            }
        }
        if (ok) {
            try {
                applyTune(pyc, root, all, tune, r);
            } catch (Throwable ignored) {
            }
        }
        return ok;
    }

    // ---------------------------------------------------------------- patch: GameSettingHelper UI

    /** 返回新的 pyc（可能已扩大）；不需要改动时返回原数组 */
    static byte[] patchSetting(byte[] pyc, Result r) {
        Marshal.CodeObj root;
        try {
            root = Marshal.parse(pyc);
        } catch (Exception e) {
            r.note += "setting parse err:" + e;
            return null;
        }
        List<Object> consts = root.consts;
        int hIdx = constStrIdx(consts, S_HIGH);
        if (hIdx < 0) {
            r.note += "setting: HIGH const not found";
            return null;
        }
        int base = root.codeStart;
        if (base < 0) {
            r.note += "setting: codeStart unknown";
            return null;
        }
        // 旧版模块已打过（选项表只有 120 / LOW 两项）：直接迁移成三项
        int already120 = constStrIdx(consts, S_120);
        if (already120 >= 0) {
            int v2ex = constIntIdx(consts, 2);
            if (v2ex < 0) {
                r.note += "setting: value 2 const not found";
                return null;
            }
            int posEx = findPair(pyc, base, v2ex, already120);
            if (posEx < 0) {
                r.note += "setting: existing 120 pair not found";
                return null;
            }
            r.foundPoints++; // P4：FPS_MODE 选项表
            return addHighOption(pyc, root, posEx, constIntIdx(consts, 1), hIdx, r);
        }
        List<Integer> v1cands = new ArrayList<>();
        for (int i = 0; i < consts.size(); i++) {
            Object o = consts.get(i);
            if (o instanceof Integer && ((Integer) o) == 1) v1cands.add(i);
        }
        if (v1cands.isEmpty()) {
            r.note += "setting: value 1 const not found";
            return null;
        }
        int v2 = constIntIdx(consts, 2);
        if (v2 < 0) {
            r.note += "setting: value 2 const not found";
            return null;
        }

        byte[] code = root.code;
        // pattern: a2 <v1> ae <any2> a2 <hIdx> 92 01 00 64 02 00
        int pos = -1;
        int v1 = -1;
        outer:
        for (int cand : v1cands) {
            byte[] pat = {
                    (byte) 0xa2, (byte) cand, (byte) (cand >> 8),
                    (byte) 0xae, 0, 0,
                    (byte) 0xa2, (byte) hIdx, (byte) (hIdx >> 8),
                    (byte) 0x92, 0x01, 0x00, (byte) 0x64, 0x02, 0x00
            };
            for (int i = 0; i + pat.length <= code.length; i++) {
                boolean match = true;
                for (int k = 0; k < pat.length; k++) {
                    if (k == 3 || k == 4 || k == 5) continue; // ae <name> 通配
                    if (code[i + k] != pat[k]) {
                        match = false;
                        break;
                    }
                }
                if (match) {
                    pos = i;
                    v1 = cand;
                    break outer;
                }
            }
        }
        if (pos < 0) {
            r.note += "setting: FPS_MODE option pattern not found";
            return null;
        }
        r.foundPoints++; // P4：FPS_MODE 选项表

        // 追加常量：consts tuple 末尾加 's' len UI_SETTING_FPS_MODE_120
        int cs = root.constsStart, ce = root.constsEnd;
        if (cs < 0 || ce <= 0) {
            r.note += "setting: consts pos unknown";
            return null;
        }
        int cnt = le32(pyc, cs + 1);
        int newStrIdx = cnt;
        byte[] elem = new byte[5 + S_120.length];
        elem[0] = 's';
        elem[1] = (byte) S_120.length;
        elem[2] = (byte) (S_120.length >> 8);
        elem[3] = (byte) (S_120.length >> 16);
        elem[4] = (byte) (S_120.length >> 24);
        System.arraycopy(S_120, 0, elem, 5, S_120.length);

        byte[] out = new byte[pyc.length + elem.length];
        System.arraycopy(pyc, 0, out, 0, ce);
        System.arraycopy(elem, 0, out, ce, elem.length);
        System.arraycopy(pyc, ce, out, ce + elem.length, pyc.length - ce);
        // 更新 consts count
        out[cs + 1] = (byte) (cnt + 1);
        out[cs + 2] = (byte) ((cnt + 1) >> 8);
        out[cs + 3] = (byte) ((cnt + 1) >> 16);
        out[cs + 4] = (byte) ((cnt + 1) >> 24);
        // 修改 code 里的引用（code 段在 consts 之前，位置不变）
        out[base + pos + 1] = (byte) v2;
        out[base + pos + 2] = (byte) (v2 >> 8);
        out[base + pos + 7] = (byte) newStrIdx;
        out[base + pos + 8] = (byte) (newStrIdx >> 8);
        // 在 (120, LOW) 之间插入「高」选项，并把两项表改成三项表
        return addHighOption(out, root, pos, constIntIdx(consts, 1), hIdx, r);
    }

    /** 在 root.code 里查找选项对：a2 valIdx ae ?? ?? a2 keyIdx 92 01 00 64 02 00；返回相对 code 起点的偏移，找不到 -1 */
    private static int findPair(byte[] pyc, int base, int valIdx, int keyIdx) {
        byte[] pat = {(byte) 0xa2, (byte) valIdx, (byte) (valIdx >> 8), (byte) 0xae, 0, 0,
                (byte) 0xa2, (byte) keyIdx, (byte) (keyIdx >> 8),
                (byte) 0x92, 0x01, 0x00, (byte) 0x64, 0x02, 0x00};
        for (int i = base; i + pat.length <= pyc.length; i++) {
            boolean ok = true;
            for (int k = 0; k < pat.length; k++) {
                if (k == 3 || k == 4 || k == 5) continue; // ae <name> 通配
                if (pyc[i + k] != pat[k]) { ok = false; break; }
            }
            if (ok) return i - base;
        }
        return -1;
    }

    /**
     * 当前 FPS_MODE 选项表是 (120, LOW) 两项（pos 指向 120 那一对的起点）：
     * 在 120 与 LOW 之间插入一对 (1, TL(HIGH))，并把后面的 BUILD_TUPLE 2 改成 BUILD_TUPLE 3。
     * 模块顶层代码是纯直线数据构造（无跳转指令），插入 15 字节只需同步 co_code 长度字段。
     */
    private static byte[] addHighOption(byte[] out, Marshal.CodeObj root, int pos, int i1, int hIdx, Result r) {
        if (i1 < 0) {
            r.note += "setting: value 1 const not found";
            return null;
        }
        int tl = nameIdx(root, "TL");
        if (tl < 0) {
            r.note += "setting: TL name not found";
            return null;
        }
        int base = root.codeStart;
        int p = base + pos;
        if (p + 48 <= out.length && out[p + 45] == 0x65 && out[p + 46] == 3 && out[p + 47] == 0) {
            r.note += "setting: already 3 options";
            return out;
        }
        if (p + 33 > out.length || out[p + 30] != 0x65 || out[p + 31] != 2 || out[p + 32] != 0) {
            r.note += "setting: BUILD_TUPLE 2 after options not found";
            return null;
        }
        byte[] pair = {(byte) 0xa2, (byte) i1, (byte) (i1 >> 8),
                (byte) 0xae, (byte) tl, (byte) (tl >> 8),
                (byte) 0xa2, (byte) hIdx, (byte) (hIdx >> 8),
                (byte) 0x92, 0x01, 0x00, (byte) 0x64, 0x02, 0x00};
        int ins = p + 15;
        byte[] out2 = new byte[out.length + pair.length];
        System.arraycopy(out, 0, out2, 0, ins);
        System.arraycopy(pair, 0, out2, ins, pair.length);
        System.arraycopy(out, ins, out2, ins + pair.length, 15);        // 原 LOW 一对
        out2[p + 45] = 0x65; out2[p + 46] = 3; out2[p + 47] = 0;
        System.arraycopy(out, p + 33, out2, p + 48, out.length - (p + 33));
        int nl = le32(out, base - 4) + pair.length;
        out2[base - 4] = (byte) nl; out2[base - 3] = (byte) (nl >> 8);
        out2[base - 2] = (byte) (nl >> 16); out2[base - 1] = (byte) (nl >> 24);
        r.note += "setting: 3 options";
        return out2;
    }

    private static int constStrIdx(List<Object> consts, byte[] val) {
        for (int i = 0; i < consts.size(); i++) {
            Object o = consts.get(i);
            if (o instanceof byte[] && Arrays.equals((byte[]) o, val)) return i;
        }
        return -1;
    }

    private static int constIntIdx(List<Object> consts, int val) {
        for (int i = 0; i < consts.size(); i++) {
            Object o = consts.get(i);
            if (o instanceof Integer && ((Integer) o) == val) return i;
        }
        return -1;
    }


    // ---------------------------------------------------------------- 性能调优（Tune）

    /** 用户可调的性能调优参数（保存在 App 的 .s 里，GuardEngine 读出来后塞进这里） */
    static final class Tune {
        int hdr = 1;           // HDR/10-bit：1 默认，0 强制 8-bit
        int msaa = -1;         // MSAA：-1 不接管，0/2/4 强制采样数
        int vsm = 1;           // VSM 软阴影：1 默认，0 关（小内存门槛)
        int shadowDist = 100;  // 阴影级联距离倍率 %
        int shadowFade = 100;  // 阴影淡出距离倍率 %
        int texLod = -1;       // 最小 LOD：-1 不接管，0..3 强制
        int texBudget = 1;     // 贴图流控预算：1 默认，0 跳过预算下井
        int cullModel = 100;   // 模型剔除阈值倍率 %
        int cullSfx = 100;     // 特效剔除阈值倍率 %
        int lodUnit = 100;     // 单位 LOD 距离倍率 %
        int lodSkel = 100;     // 骨骼 LOD 距离倍率 %
        int hideRole = 0;      // 隐藏角色特效：0 默认，1 强制隐藏
        int fxTransient = 1;     // 特效瞬态缓冲：1 默认，0 关
        int sfxTick = 100;     // 不可见单位刷新距离倍率 %

        String key() {
            return hdr + "," + msaa + "," + vsm + "," + shadowDist + "," + shadowFade + "," + texLod
                    + "," + texBudget + "," + cullModel + "," + cullSfx + "," + lodUnit + "," + lodSkel
                    + "," + hideRole + "," + fxTransient + "," + sfxTick;
        }

        /** 从 key() 的同格式串（逗号分隔 14 个整数，顺序同字段）解析；格式不对返回默认 Tune */
        static Tune fromKey(String s) {
            Tune t = new Tune();
            if (s == null) return t;
            String[] p = s.split(",");
            if (p.length < 14) return t;
            try {
                int[] v = new int[14];
                for (int i = 0; i < 14; i++) v[i] = Integer.parseInt(p[i].trim());
                t.hdr = v[0];
                t.msaa = v[1];
                t.vsm = v[2];
                t.shadowDist = v[3];
                t.shadowFade = v[4];
                t.texLod = v[5];
                t.texBudget = v[6];
                t.cullModel = v[7];
                t.cullSfx = v[8];
                t.lodUnit = v[9];
                t.lodSkel = v[10];
                t.hideRole = v[11];
                t.fxTransient = v[12];
                t.sfxTick = v[13];
            } catch (Throwable e) {
                return new Tune();
            }
            return t;
        }
    }

    static volatile Tune tune = new Tune();

    private static Marshal.CodeObj findFn(List<Marshal.CodeObj> all, String name) {
        for (Marshal.CodeObj c : all) {
            if (name.equals(s(c.name))) return c;
        }
        return null;
    }

    private static void writeIntAt(byte[] pyc, int off, int v) {
        pyc[off] = 'i';
        pyc[off + 1] = (byte) v;
        pyc[off + 2] = (byte) (v >> 8);
        pyc[off + 3] = (byte) (v >> 16);
        pyc[off + 4] = (byte) (v >> 24);
    }

    private static void writeDoubleAt(byte[] pyc, int off, double v) {
        pyc[off] = 'g';
        long b = Double.doubleToLongBits(v);
        for (int k = 0; k < 8; k++) pyc[off + 1 + k] = (byte) (b >> (8 * k));
    }

    /** 改 const 里第 idx 个 int 常量（要求它本来就是 int） */
    private static boolean tuneInt(byte[] pyc, Marshal.CodeObj c, int idx, int v) {
        if (c == null || c.constOffsets == null || idx < 0 || idx >= c.constOffsets.length) return false;
        int o = c.constOffsets[idx];
        if (o < 0 || o >= pyc.length || pyc[o] != 'i') return false;
        writeIntAt(pyc, o, v);
        return true;
    }

    private static boolean tuneDouble(byte[] pyc, Marshal.CodeObj c, int idx, double v) {
        if (c == null || c.constOffsets == null || idx < 0 || idx >= c.constOffsets.length) return false;
        int o = c.constOffsets[idx];
        if (o < 0 || o >= pyc.length || pyc[o] != 'g') return false;
        writeDoubleAt(pyc, o, v);
        return true;
    }

    /** 按已知默认值 × pct% 绝对写入 tuple 常量里的数字（幂等，不依赖当前值） */
    private static void tuneTupleScale(byte[] pyc, Marshal.CodeObj c, int idx, double pct,
                                       double[] defNums) {
        if (c == null || c.consts == null || idx < 0 || idx >= c.consts.size()) return;
        Object o = c.consts.get(idx);
        if (!(o instanceof Marshal.TupleObj)) return;
        Marshal.TupleObj t = (Marshal.TupleObj) o;
        if (t.itemOffsets == null) return;
        for (int j = 0; j < t.items.size() && j < t.itemOffsets.length && j < defNums.length; j++) {
            int off = t.itemOffsets[j];
            if (off < 0 || off >= pyc.length) continue;
            if (pyc[off] == 'g') {
                double nv = r6(defNums[j] * pct / 100.0);
                writeDoubleAt(pyc, off, nv);
            } else if (pyc[off] == 'i') {
                writeIntAt(pyc, off, (int) Math.round(defNums[j] * pct / 100.0));
            }
        }
    }

    private static double r6(double v) {
        return Math.round(v * 1e6) / 1e6;
    }

    /**
     * 把某函数的开头 3 字节从 orig 换成 repl（用于「强制 return 常量」覆盖）。
     * 只有当前字节等于 orig 或 repl 时才动手，避免游戏版本变动后写坏别的指令。
     */
    private static boolean tuneHead(byte[] pyc, Marshal.CodeObj c, byte[] orig, byte[] repl) {
        if (c == null || c.codeStart < 0 || c.codeStart + 3 > pyc.length) return false;
        int p = c.codeStart;
        boolean isOrig = pyc[p] == orig[0] && pyc[p + 1] == orig[1] && pyc[p + 2] == orig[2];
        boolean isRepl = pyc[p] == repl[0] && pyc[p + 1] == repl[1] && pyc[p + 2] == repl[2];
        if (!isOrig && !isRepl) return false;
        System.arraycopy(repl, 0, pyc, p, 3);
        return true;
    }

    /**
     * 性能调优补丁：全部是常量值改写 / 函数开头 return 覆盖，幂等、可还原（再写回默认值即可）。
     * 只动 RenderManager 里独立的 code object 常量与函数首 3 字节，不碰 120 帧的 4 个补丁点。
     */
    static void applyTune(byte[] pyc, Marshal.CodeObj root, List<Marshal.CodeObj> all, Tune t, Result r) {
        if (root == null || all == null || t == null) return;
        // 1) HDR 10-bit：apply_u5_hdr_config 里 RENDER_ENGINE_VERSION >= 20230712 才走 10bit
        Marshal.CodeObj c = findFn(all, "apply_u5_hdr_config");
        if (c != null) tuneInt(pyc, c, 1, t.hdr == 1 ? 20230712 : 99999999);

        // 2) MSAA：get_msaa_num 开头覆盖成 return 常量（8e idx 00）
        c = findFn(all, "get_msaa_num");
        if (c != null) {
            byte[] orig = {0x7a, 0x00, 0x00};
            byte[] repl = {(byte) 0x8e, 0x01, 0x00};
            if (t.msaa >= 0) {
                if (tuneHead(pyc, c, orig, repl)) tuneInt(pyc, c, 1, t.msaa);
            } else {
                tuneHead(pyc, c, repl, orig);
                tuneInt(pyc, c, 1, 0);
            }
        }

        // 3) VSM 软阴影：is_global_vsm_enable 的内存门槛 3500
        c = findFn(all, "is_global_vsm_enable");
        if (c != null) tuneInt(pyc, c, 1, t.vsm == 1 ? 3500 : 99999999);

        // 4/5) 阴影级联距离与淡出
        c = findFn(all, "apply_u5_csm_config");
        if (c != null) {
            double sd = t.shadowDist / 100.0;
            tuneDouble(pyc, c, 14, 8.0 * sd);
            tuneDouble(pyc, c, 27, 25.0 * sd);
            tuneDouble(pyc, c, 39, 80.0 * sd);
            tuneDouble(pyc, c, 17, 200.0 * sd);
            double sf = t.shadowFade / 100.0;
            tuneDouble(pyc, c, 69, 10.0 * sf);
            tuneDouble(pyc, c, 70, 20.0 * sf);
        }

        // 6) 最小 LOD：get_render_quality_min_lod 覆盖成 return 常量
        c = findFn(all, "get_render_quality_min_lod");
        if (c != null) {
            byte[] orig = {(byte) 0xb2, 0x01, 0x00};
            byte[] repl = {(byte) 0x8e, 0x01, 0x00};
            if (t.texLod >= 0) {
                if (tuneHead(pyc, c, orig, repl)) tuneInt(pyc, c, 1, t.texLod);
            } else {
                tuneHead(pyc, c, repl, orig);
                tuneInt(pyc, c, 1, 0);
            }
        }

        // 7) 贴图流控预算：_set_texture_budget 开头覆盖成 return None（8e 00 00）
        c = findFn(all, "_set_texture_budget");
        if (c != null) {
            byte[] orig = {0x75, 0x00, 0x00};
            byte[] repl = {(byte) 0x8e, 0x00, 0x00};
            if (t.texBudget == 0) tuneHead(pyc, c, orig, repl);
            else tuneHead(pyc, c, repl, orig);
        }

        // 8) 模型剔除四元组阈值
        c = findFn(all, "get_model_culling_param");
        if (c != null) {
            tuneTupleScale(pyc, c, 12, t.cullModel, new double[]{0.003, 0.005, 30, 200});
            tuneTupleScale(pyc, c, 13, t.cullModel, new double[]{0.009, 0.01, 30, 50});
            tuneTupleScale(pyc, c, 14, t.cullModel, new double[]{0.0, 0.0, 30, 50});
        }

        // 9) 特效剔除参数
        c = findFn(all, "get_sfx_culling_param");
        if (c != null) {
            tuneTupleScale(pyc, c, 7, t.cullSfx, new double[]{0.0, 50, 50});
            tuneInt(pyc, c, 6, (int) Math.round(50.0 * t.cullSfx / 100.0));
        }

        // 10) 单位 LOD 距离 + 13) 不可见单位刷新距离
        c = findFn(all, "_update_visual_unit_lod_dist");
        if (c != null) {
            int[] dist = {1, 2, 3, 8, 9, 10, 11, 12, 14, 15, 16, 17};
            int[] defv = {100, 150, 300, 80, 120, 250, 500, 1000, 50, 200, 400, 60};
            for (int k = 0; k < dist.length; k++) {
                tuneInt(pyc, c, dist[k], (int) Math.round(defv[k] * t.lodUnit / 100.0));
            }
            tuneInt(pyc, c, 20, (int) Math.round(20.0 * t.sfxTick / 100.0));
            tuneInt(pyc, c, 21, (int) Math.round(40.0 * t.sfxTick / 100.0));
        }

        // 11) 骨骼 LOD 距离
        c = findFn(all, "_update_skeleton_distances");
        if (c != null) {
            int[] dist = {1, 5, 6, 7, 8, 9};
            int[] defv = {100, 50, 25, 80, 20, 120};
            for (int k = 0; k < dist.length; k++) {
                tuneInt(pyc, c, dist[k], (int) Math.round(defv[k] * t.lodSkel / 100.0));
            }
        }

        // 12) 隐藏角色特效：need_hide_role_sfx 开头覆盖成 return True（const[0] None -> True）
        c = findFn(all, "need_hide_role_sfx");
        if (c != null) {
            byte[] orig = {0x7a, 0x00, 0x00};
            byte[] repl = {(byte) 0x8e, 0x00, 0x00};
            if (t.hideRole == 1) {
                if (c.constOffsets != null && c.constOffsets.length > 0) pyc[c.constOffsets[0]] = 'T';
                tuneHead(pyc, c, orig, repl);
            } else {
                if (c.constOffsets != null && c.constOffsets.length > 0) pyc[c.constOffsets[0]] = 'N';
                tuneHead(pyc, c, repl, orig);
            }
        }

        // 14) 特效瞬态缓冲：open_sfx_transient_buffer 开头覆盖成 return None
        c = findFn(all, "open_sfx_transient_buffer");
        if (c != null) {
            byte[] orig = {0x75, 0x00, 0x00};
            byte[] repl = {(byte) 0x8e, 0x00, 0x00};
            if (t.fxTransient == 0) tuneHead(pyc, c, orig, repl);
            else tuneHead(pyc, c, repl, orig);
        }
    }

    // ---------------------------------------------------------------- main flow

    /**
     * 守卫用的安全打补丁：先把原文件复制到同目录临时文件，在副本上打补丁，成功后 rename 覆盖原文件。
     * 这样游戏正在读旧文件时不会读到写了一半的字节（rename 是原子替换，旧 fd 继续读旧 inode）。
     * 失败则清理临时文件；rename 不成功时退化为原地补丁。
     */
    static Result patchFileSafe(File f) throws IOException {
        File dir = f.getParentFile();
        File tmp = new File(dir, ".eggy120_tmp");
        try {
            copyFile(f, tmp);
            Result r = patchFile(tmp, false);
            if (r.changed) {
                if (!tmp.renameTo(f)) {
                    // 某些文件系统不支持覆盖式 rename：退回原地写
                    tmp.delete();
                    return patchFile(f, false);
                }
                return r;
            }
            tmp.delete();
            return r;
        } catch (IOException e) {
            try { tmp.delete(); } catch (Throwable ignored) {}
            throw e;
        }
    }

    private static void copyFile(File src, File dst) throws IOException {
        java.io.FileInputStream in = new java.io.FileInputStream(src);
        try {
            java.io.FileOutputStream out = new java.io.FileOutputStream(dst);
            try {
                byte[] buf = new byte[1 << 20];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                out.getFD().sync();
            } finally {
                out.close();
            }
        } finally {
            in.close();
        }
    }

    static Result patchFile(File f, boolean dryRun) throws IOException {
        RandomAccessFile raf = new RandomAccessFile(f, "rw");
        Result r = new Result();
        try {
            long flen = raf.length();
            if (flen <= 24 || flen > Integer.MAX_VALUE) {
                r.note = "bad file length " + flen;
                return r;
            }
            byte[] d = new byte[(int) flen];
            raf.readFully(d);
            if (d[0] != 'N' || d[1] != 'X' || d[2] != 'P' || d[3] != 'K') {
                // header 前 4 字节可能是别的 magic，看实际内容
            }
            int count = le32(d, 4);
            int ioff = le32(d, 20);
            if (count <= 0 || ioff <= 0 || (long) ioff + (long) count * 28 > flen) {
                r.note = "bad npk header count=" + count + " ioff=" + ioff;
                return r;
            }
            byte[] idx = Arrays.copyOfRange(d, ioff, ioff + count * 28);
            Mode3.decryptIndex(idx, 0, idx.length);

            int renderIdx = -1, renderOff = 0, renderLen = 0, renderOrig = 0;
            int settingIdx = -1, settingOff = 0, settingLen = 0, settingOrig = 0;

            for (int i = 0; i < count; i++) {
                int e = i * 28;
                int off = le32(idx, e + 4);
                int ln = le32(idx, e + 8);
                int orig = le32(idx, e + 12);
                if (off <= 0 || ln <= 0 || (long) off + ln > flen) continue;
                byte[] raw = Arrays.copyOfRange(d, off, off + ln);
                byte[] pyc;
                try {
                    pyc = decodeEntry(raw, orig);
                } catch (Exception ex) {
                    continue;
                }
                if (renderIdx < 0 && contains(pyc, K_RENDER)) {
                    // 进一步确认
                    if (contains(pyc, "ALLOW_120_NON_PC".getBytes(StandardCharsets.US_ASCII))
                            && contains(pyc, "get_phone_high_fps_limit".getBytes(StandardCharsets.US_ASCII))) {
                        renderIdx = i;
                        renderOff = off;
                        renderLen = ln;
                        renderOrig = orig;
                    }
                }
                if (settingIdx < 0 && contains(pyc, K_SETTING)) {
                    if (contains(pyc, "UI_SETTING_FPS_MODE_LOW".getBytes(StandardCharsets.US_ASCII))) {
                        settingIdx = i;
                        settingOff = off;
                        settingLen = ln;
                        settingOrig = orig;
                    }
                }
                if (renderIdx >= 0 && settingIdx >= 0) break;
            }

            r.foundRender = renderIdx >= 0;
            r.foundSetting = settingIdx >= 0;
            if (!r.foundRender && !r.foundSetting) {
                r.note += "neither target found";
                return r;
            }

            // RenderManager
            if (renderIdx >= 0) {
                byte[] raw = Arrays.copyOfRange(d, renderOff, renderOff + renderLen);
                byte[] pyc = decodeEntry(raw, renderOrig);
                byte[] before = pyc.clone();
                boolean ok = patchRender(pyc, r);
                r.renderOk = ok;
                if (ok) {
                    // 已经打过补丁（patchRender 没改任何字节）就别重新压缩写回：
                    // 保持幂等，避免重复重写条目、覆盖真正的原版备份
                    if (Arrays.equals(before, pyc)) {
                        // no-op
                    } else {
                        byte[] enc = encodeWithTrim(pyc, renderLen);
                        if (enc == null) {
                            r.note += "render: re-encode too long";
                            r.renderOk = false;
                        } else if (!Arrays.equals(enc, raw)) {
                            r.changed = true;
                            r.backups.add(new Object[]{renderOff, raw, enc});
                            if (!dryRun) {
                                raf.seek(renderOff);
                                raf.write(enc);
                            }
                        }
                    }
                }
            }
            // GameSettingHelper
            if (settingIdx >= 0) {
                byte[] raw = Arrays.copyOfRange(d, settingOff, settingOff + settingLen);
                byte[] pyc = decodeEntry(raw, settingOrig);
                byte[] np = patchSetting(pyc, r);
                if (np != null) {
                    r.settingOk = true;
                    if (np != pyc) {
                        byte[] enc = encodeWithTrim(np, settingLen);
                        if (enc == null) {
                            r.note += "setting: re-encode too long";
                            r.settingOk = false;
                        } else if (!Arrays.equals(enc, raw)) {
                            r.changed = true;
                            r.backups.add(new Object[]{settingOff, raw, enc});
                            if (!dryRun) {
                                raf.seek(settingOff);
                                raf.write(enc);
                            }
                        }
                    }
                }
            }
        } finally {
            raf.close();
        }
        return r;
    }

    /**
     * 只读检测：文件当前是否已是补丁形态（render 三处已改、且 setting 含 UI_SETTING_FPS_MODE_120 常量）。
     * 给无备份的 LSPosed 通道用（它不落盘任何状态文件，只能从文件内容判断）。
     */
    static boolean looksPatched(File f) {
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(f, "r");
            long flen = raf.length();
            if (flen <= 24 || flen > Integer.MAX_VALUE) return false;
            byte[] d = new byte[(int) flen];
            raf.readFully(d);
            int count = le32(d, 4), ioff = le32(d, 20);
            if (count <= 0 || ioff <= 0 || (long) ioff + count * 28 > flen) return false;
            byte[] idx = Arrays.copyOfRange(d, ioff, ioff + count * 28);
            Mode3.decryptIndex(idx, 0, idx.length);
            boolean renderP = false, settingP = false;
            for (int i = 0; i < count; i++) {
                int e = i * 28;
                int off = le32(idx, e + 4), ln = le32(idx, e + 8), orig = le32(idx, e + 12);
                if (off <= 0 || ln <= 0 || (long) off + ln > flen) continue;
                byte[] raw = Arrays.copyOfRange(d, off, off + ln);
                byte[] pyc;
                try { pyc = decodeEntry(raw, orig); } catch (Exception ex) { continue; }
                if (!renderP && contains(pyc, K_RENDER) && contains(pyc, "ALLOW_120_NON_PC".getBytes(StandardCharsets.US_ASCII))) {
                    renderP = renderPatched(pyc);
                } else if (!settingP && contains(pyc, K_SETTING) && contains(pyc, "UI_SETTING_FPS_MODE_LOW".getBytes(StandardCharsets.US_ASCII))) {
                    try {
                        Marshal.CodeObj r = Marshal.parse(pyc);
                        settingP = constStrIdx(r.consts, S_120) >= 0;
                    } catch (Exception ignored) {
                    }
                }
                if (renderP && settingP) return true;
            }
            return renderP && settingP;
        } catch (Throwable t) {
            return false;
        } finally {
            if (raf != null) try { raf.close(); } catch (Throwable ignored) {}
        }
    }

    private static boolean renderPatched(byte[] pyc) {
        try {
            Marshal.CodeObj root = Marshal.parse(pyc);
            List<Marshal.CodeObj> all = new ArrayList<>();
            collect(root, all);
            Marshal.CodeObj init = null, cls = null, refresh = null;
            for (Marshal.CodeObj c : all) {
                String nm = s(c.name);
                if ("__init__".equals(nm) && nameIdx(c, "_high_fps_120") >= 0) init = c;
                else if ("RenderManager".equals(nm)) cls = c;
                else if ("_refresh_fps_set".equals(nm)) refresh = c;
            }
            if (init == null || cls == null || refresh == null) return false;
            int ti = nameIdx(init, "True"), hi = nameIdx(init, "_high_fps_120");
            if (ti < 0 || hi < 0 || init.codeStart < 0) return false;
            byte[] newP1 = {0x6d, (byte) ti, (byte) (ti >> 8), (byte) 0x83, 0, 0, (byte) 0xa7, (byte) hi, (byte) (hi >> 8)};
            if (indexOfRange(pyc, newP1, init.codeStart, init.codeStart + init.code.length) < 0) return false;
            int ti2 = nameIdx(cls, "True"), ai = nameIdx(cls, "ALLOW_120_NON_PC");
            if (ti2 < 0 || ai < 0 || cls.codeStart < 0) return false;
            byte[] newP2 = {(byte) 0xae, (byte) ti2, (byte) (ti2 >> 8), (byte) 0xaa, (byte) ai, (byte) (ai >> 8)};
            if (indexOfRange(pyc, newP2, cls.codeStart, cls.codeStart + cls.code.length) < 0) return false;
            int base = refresh.codeStart, len = refresh.code.length;
            int p8 = 0;
            if (base >= 0) {
                for (int i = base; i + 6 < base + len; i++) {
                    if (pyc[i] == 0x2c && pyc[i + 1] == (byte) 0x85 && pyc[i + 4] == (byte) 0xa1
                            && pyc[i + 5] == 0 && pyc[i + 6] == 0) {
                        p8++;
                    }
                }
            }
            return p8 > 0;
        } catch (Throwable t) {
            return false;
        }
    }

    // ======================= 反向还原（重装后已有补丁但备份丢失时重建原版备份） =======================

    /** 扫描文件找出 render/setting 两个条目当前的原始加密字节：返回 [{offset, raw}] */
    static List<Object[]> collectTargetEntries(File f) throws IOException {
        RandomAccessFile raf = new RandomAccessFile(f, "rw");
        List<Object[]> out = new ArrayList<>();
        try {
            long flen = raf.length();
            if (flen <= 24 || flen > Integer.MAX_VALUE) return out;
            byte[] d = new byte[(int) flen];
            raf.readFully(d);
            int count = le32(d, 4), ioff = le32(d, 20);
            if (count <= 0 || ioff <= 0 || (long) ioff + count * 28 > flen) return out;
            byte[] idx = Arrays.copyOfRange(d, ioff, ioff + count * 28);
            Mode3.decryptIndex(idx, 0, idx.length);
            for (int i = 0; i < count; i++) {
                int e = i * 28;
                int off = le32(idx, e + 4), ln = le32(idx, e + 8), orig = le32(idx, e + 12);
                if (off <= 0 || ln <= 0 || (long) off + ln > flen) continue;
                byte[] raw = Arrays.copyOfRange(d, off, off + ln);
                byte[] pyc;
                try { pyc = decodeEntry(raw, orig); } catch (Exception ex) { continue; }
                if (contains(pyc, K_RENDER) && contains(pyc, "ALLOW_120_NON_PC".getBytes(StandardCharsets.US_ASCII))
                        && contains(pyc, "get_phone_high_fps_limit".getBytes(StandardCharsets.US_ASCII))) {
                    out.add(new Object[]{off, raw});
                } else if (contains(pyc, K_SETTING) && contains(pyc, "UI_SETTING_FPS_MODE_LOW".getBytes(StandardCharsets.US_ASCII))) {
                    out.add(new Object[]{off, raw});
                }
            }
        } finally {
            raf.close();
        }
        return out;
    }

    /** 把已打补丁的 npk（副本文件）反向改回原版：只逆 4 处补丁，不写备份 */
    static boolean unpatchFile(File f) throws IOException {
        RandomAccessFile raf = new RandomAccessFile(f, "rw");
        try {
            long flen = raf.length();
            if (flen <= 24 || flen > Integer.MAX_VALUE) return false;
            byte[] d = new byte[(int) flen];
            raf.readFully(d);
            int count = le32(d, 4), ioff = le32(d, 20);
            if (count <= 0 || ioff <= 0 || (long) ioff + count * 28 > flen) return false;
            byte[] idx = Arrays.copyOfRange(d, ioff, ioff + count * 28);
            Mode3.decryptIndex(idx, 0, idx.length);
            boolean changed = false;
            for (int i = 0; i < count; i++) {
                int e = i * 28;
                int off = le32(idx, e + 4), ln = le32(idx, e + 8), orig = le32(idx, e + 12);
                if (off <= 0 || ln <= 0 || (long) off + ln > flen) continue;
                byte[] raw = Arrays.copyOfRange(d, off, off + ln);
                byte[] pyc;
                try { pyc = decodeEntry(raw, orig); } catch (Exception ex) { continue; }
                byte[] before = pyc.clone();
                boolean isRender = contains(pyc, K_RENDER) && contains(pyc, "ALLOW_120_NON_PC".getBytes(StandardCharsets.US_ASCII));
                boolean isSetting = !isRender && contains(pyc, K_SETTING) && contains(pyc, "UI_SETTING_FPS_MODE_LOW".getBytes(StandardCharsets.US_ASCII));
                if (!isRender && !isSetting) continue;
                boolean handled = false;
                if (isRender) {
                    handled = unpatchRender(pyc);
                } else {
                    byte[] np = unpatchSetting(pyc);
                    if (np != null) { pyc = np; handled = true; }
                    else handled = !contains(pyc, S_120); // 已经是两项原版
                }
                if (!handled) return false;
                if (!Arrays.equals(before, pyc)) {
                    byte[] enc = encodeWithTrim(pyc, ln);
                    if (enc == null) return false;
                    System.arraycopy(enc, 0, d, off, enc.length);
                    changed = true;
                }
            }
            if (changed) {
                raf.seek(0);
                raf.write(d);
            }
            return changed;
        } finally {
            raf.close();
        }
    }

    private static boolean unpatchRender(byte[] pyc) {
        Marshal.CodeObj root;
        try { root = Marshal.parse(pyc); } catch (Exception e) { return false; }
        List<Marshal.CodeObj> all = new ArrayList<>();
        collect(root, all);
        Marshal.CodeObj init = null, cls = null, refresh = null;
        for (Marshal.CodeObj c : all) {
            String nm = s(c.name);
            if ("__init__".equals(nm) && nameIdx(c, "_high_fps_120") >= 0) init = c;
            else if ("RenderManager".equals(nm)) cls = c;
            else if ("_refresh_fps_set".equals(nm)) refresh = c;
        }
        if (init == null || cls == null || refresh == null) return false;

        // P1 反向：True -> False
        int fi = nameIdx(init, "False"), ti = nameIdx(init, "True"), hi = nameIdx(init, "_high_fps_120");
        if (fi < 0 || ti < 0 || hi < 0) return false;
        byte[] newP1 = {0x6d, (byte) ti, (byte) (ti >> 8), (byte) 0x83, 0, 0, (byte) 0xa7, (byte) hi, (byte) (hi >> 8)};
        int p1 = indexOfRange(pyc, newP1, init.codeStart, init.codeStart + init.code.length);
        if (p1 >= 0) { pyc[p1 + 1] = (byte) fi; pyc[p1 + 2] = (byte) (fi >> 8); }

        // P2 反向：True -> False
        int fi2 = nameIdx(cls, "False"), ti2 = nameIdx(cls, "True"), ai = nameIdx(cls, "ALLOW_120_NON_PC");
        if (fi2 < 0 || ti2 < 0 || ai < 0) return false;
        byte[] newP2 = {(byte) 0xae, (byte) ti2, (byte) (ti2 >> 8), (byte) 0xaa, (byte) ai, (byte) (ai >> 8)};
        int p2 = indexOfRange(pyc, newP2, cls.codeStart, cls.codeStart + cls.code.length);
        if (p2 >= 0) { pyc[p2 + 1] = (byte) fi2; pyc[p2 + 2] = (byte) (fi2 >> 8); }

        // P8 反向：a1 -> 8e（_refresh_fps_set 内所有 2c 85 xx xx a1 00 00）
        int base = refresh.codeStart, len = refresh.code.length;
        for (int i = base; i + 6 < base + len; i++) {
            if (pyc[i] == 0x2c && pyc[i + 1] == (byte) 0x85 && pyc[i + 4] == (byte) 0xa1
                    && pyc[i + 5] == 0 && pyc[i + 6] == 0) {
                pyc[i + 4] = (byte) 0x8e;
            }
        }
        try {
            applyTune(pyc, root, all, new Tune(), new Result());
        } catch (Throwable ignored) {
        }
        return true;
    }

    /** 三项选项表 -> 两项原版（去掉插入的 HIGH 项、120 改回 1/HIGH、删掉追加的常量、BUILD_TUPLE 3->2） */
    private static byte[] unpatchSetting(byte[] pyc) {
        Marshal.CodeObj root;
        try { root = Marshal.parse(pyc); } catch (Exception e) { return null; }
        List<Object> consts = root.consts;
        int hIdx = constStrIdx(consts, S_HIGH);
        int already120 = constStrIdx(consts, S_120);
        if (hIdx < 0 || already120 < 0) return null;
        int v2 = constIntIdx(consts, 2), i1 = constIntIdx(consts, 1);
        if (v2 < 0 || i1 < 0) return null;
        int base = root.codeStart;
        if (base < 0) return null;
        int pos = findPair(pyc, base, v2, already120);
        if (pos < 0) return null;
        int p = base + pos;
        byte[] code = root.code;
        if (pos + 48 > code.length) return null;
        if (code[pos + 45] != 0x65 || code[pos + 46] != 3 || code[pos + 47] != 0) return null; // BUILD_TUPLE 3
        // 校验 HIGH 对确实插在 120 与 LOW 之间
        if (code[pos + 16] != (byte) i1 || (code[pos + 22] != (byte) hIdx)) return null;

        byte[] pair120 = Arrays.copyOfRange(code, pos, pos + 15);
        pair120[1] = (byte) i1; pair120[2] = (byte) (i1 >> 8);
        pair120[7] = (byte) hIdx; pair120[8] = (byte) (hIdx >> 8);
        byte[] pairLow = Arrays.copyOfRange(code, pos + 30, pos + 45);
        ByteArrayOutputStream nb = new ByteArrayOutputStream();
        nb.write(code, 0, pos);
        nb.write(pair120, 0, 15);
        nb.write(pairLow, 0, 15);
        nb.write(0x65); nb.write(2); nb.write(0);
        nb.write(code, pos + 48, code.length - (pos + 48));
        byte[] newCode = nb.toByteArray();

        ByteArrayOutputStream out1 = new ByteArrayOutputStream();
        out1.write(pyc, 0, base);
        out1.write(newCode, 0, newCode.length);
        out1.write(pyc, base + code.length, pyc.length - (base + code.length));
        byte[] p1 = out1.toByteArray();
        int nl = newCode.length;
        p1[base - 4] = (byte) nl; p1[base - 3] = (byte) (nl >> 8);
        p1[base - 2] = (byte) (nl >> 16); p1[base - 1] = (byte) (nl >> 24);

        // 删掉追加在 consts 末尾的 UI_SETTING_FPS_MODE_120 常量元素
        int shift = code.length - newCode.length; // 15
        int cs = root.constsStart - shift;
        int ce = root.constsEnd - shift;
        int elemLen = 5 + S_120.length;
        if (cs < 0 || ce < elemLen || ce > p1.length) return null;
        // 校验末尾元素确实是 's' + len + bytes
        int e = ce - elemLen;
        if (e < 0 || p1[e] != 's' || (p1[e + 1] & 0xFF) + ((p1[e + 2] & 0xFF) << 8) != S_120.length) return null;
        ByteArrayOutputStream out2 = new ByteArrayOutputStream();
        out2.write(p1, 0, e);
        out2.write(p1, ce, p1.length - ce);
        byte[] p2 = out2.toByteArray();
        int cnt = le32(p2, cs + 1);
        int nc = cnt - 1;
        p2[cs + 1] = (byte) nc; p2[cs + 2] = (byte) (nc >> 8);
        p2[cs + 3] = (byte) (nc >> 16); p2[cs + 4] = (byte) (nc >> 24);
        return p2;
    }

}
