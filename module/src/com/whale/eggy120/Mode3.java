package com.whale.eggy120;

/**
 * NPK 索引区（indice_encrypt=3）的分块解密，移植自 NeoXtractor 的 eggyparty_codes.decrypt_mode3_block。
 * 只做解密（定位条目所需），不做加密。
 */
final class Mode3 {
    /** 与 npkidx.py 中 ROUND_KEYS 完全一致的 65 个 32 位轮密钥 */
    private static final int[] K = new int[]{
            0x5765E27A, 0x57100B28, 0x9282B32E, 0xD684B377, 0x28F6C284, 0x993CF19A, 0x705EC205, 0x0EA87CC1,
            0x64F1E0E8, 0xB1CA331E, 0xE962339F, 0x7EF6BEC4, 0x1AB6B939, 0xD53BD3F6, 0x58A80081, 0x97948D5B,
            0x36310228, 0xCF8D6ACF, 0x8D93D377, 0xCF3C8DDA, 0xF725630D, 0xF9BC68E7, 0x421EB9B8, 0x42AF5EAD,
            0x448027FC, 0x0E990BEA, 0xBBA2D15F, 0x00B1E715, 0x7770B4AC, 0x4A192C16, 0xB53BDAB5, 0xBB13364A,
            0xE953061D, 0x3D6998BA, 0xFF22F6A3, 0x0E28ECFF, 0x446430E6, 0xD43A9EA7, 0xC24B6E19, 0xF10A1A5C,
            0x986E6F8D, 0x30824CDF, 0xF14745DA, 0x946855EA, 0, 0, 0, 0,
            0, 0, 0, 0, 0, 0, 0, 0,
            0, 0, 0, 0, 0x0000000A
    };

    private static int N(int v, int r) {
        int rk = (v >>> 8) | (v << 24);
        return rk ^ r ^ ((rk ^ ((v << 8) | (v >>> 24))) & 0xFF00FF);
    }

    /** 解密 16 字节块 */
    static void decryptBlock(byte[] b, int off) {
        final int[] T0 = Tables.T0, T1 = Tables.T1, T2 = Tables.T2, T3 = Tables.T3, S = Tables.INV_SBOX;
        final int[] k = K;

        int x0 = (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8) | ((b[off + 2] & 0xFF) << 16) | ((b[off + 3] & 0xFF) << 24);
        int x1 = (b[off + 4] & 0xFF) | ((b[off + 5] & 0xFF) << 8) | ((b[off + 6] & 0xFF) << 16) | ((b[off + 7] & 0xFF) << 24);
        int x2 = (b[off + 8] & 0xFF) | ((b[off + 9] & 0xFF) << 8) | ((b[off + 10] & 0xFF) << 16) | ((b[off + 11] & 0xFF) << 24);
        int x3 = (b[off + 12] & 0xFF) | ((b[off + 13] & 0xFF) << 8) | ((b[off + 14] & 0xFF) << 16) | ((b[off + 15] & 0xFF) << 24);

        int s0 = N(x0, k[0]), s1 = N(x1, k[1]), s2 = N(x2, k[2]), s3 = N(x3, k[3]);

        int a = k[4] ^ T0[s1 & 255] ^ T1[s0 >>> 24] ^ T2[(s3 >>> 16) & 255] ^ T3[(s2 >>> 8) & 255];
        int b1 = k[5] ^ T0[s2 & 255] ^ T1[s1 >>> 24] ^ T3[(s3 >>> 8) & 255] ^ T2[(s0 >>> 16) & 255];
        int c = k[6] ^ T0[s3 & 255] ^ T1[s2 >>> 24] ^ T3[(s0 >>> 8) & 255] ^ T2[(s1 >>> 16) & 255];
        int d = k[7] ^ T0[s0 & 255] ^ T1[s3 >>> 24] ^ T2[(s2 >>> 16) & 255] ^ T3[(s1 >>> 8) & 255];

        int j = 8;
        int rounds = (k[60] >> 1) - 1;
        for (int r = 0; r < rounds; r++) {
            int w = k[j + 3] ^ T0[a & 255] ^ T1[d >>> 24] ^ T2[(c >>> 16) & 255] ^ T3[(b1 >>> 8) & 255];
            int x = k[j + 2] ^ T0[d & 255] ^ T1[c >>> 24] ^ T2[(b1 >>> 16) & 255] ^ T3[(a >>> 8) & 255];
            int y = k[j + 1] ^ T0[c & 255] ^ T1[b1 >>> 24] ^ T3[(d >>> 8) & 255] ^ T2[(a >>> 16) & 255];
            int z = k[j] ^ T0[b1 & 255] ^ T1[a >>> 24] ^ T2[(d >>> 16) & 255] ^ T3[(c >>> 8) & 255];
            a = k[j + 4] ^ T0[y & 255] ^ T1[z >>> 24] ^ T2[(w >>> 16) & 255] ^ T3[(x >>> 8) & 255];
            b1 = k[j + 5] ^ T0[x & 255] ^ T1[y >>> 24] ^ T3[(w >>> 8) & 255] ^ T2[(z >>> 16) & 255];
            c = k[j + 6] ^ T0[w & 255] ^ T1[x >>> 24] ^ T2[(y >>> 16) & 255] ^ T3[(z >>> 8) & 255];
            d = k[j + 7] ^ T0[z & 255] ^ T1[w >>> 24] ^ T2[(x >>> 16) & 255] ^ T3[(y >>> 8) & 255];
            j += 8;
        }

        int r0 = k[j] ^ S[b1 & 255] ^ (S[(c >>> 8) & 255] << 8) ^ (S[(d >>> 16) & 255] << 16) ^ (S[(a >>> 24) & 255] << 24);
        int r1 = k[j + 1] ^ S[c & 255] ^ (S[(d >>> 8) & 255] << 8) ^ (S[(a >>> 16) & 255] << 16) ^ (S[(b1 >>> 24) & 255] << 24);
        int r2 = k[j + 2] ^ S[d & 255] ^ (S[(a >>> 8) & 255] << 8) ^ (S[(b1 >>> 16) & 255] << 16) ^ (S[(c >>> 24) & 255] << 24);
        int r3 = k[j + 3] ^ S[a & 255] ^ (S[(b1 >>> 8) & 255] << 8) ^ (S[(c >>> 16) & 255] << 16) ^ (S[(d >>> 24) & 255] << 24);

        int o0 = N(r0, 0), o1 = N(r1, 0), o2 = N(r2, 0), o3 = N(r3, 0);
        putLe32(b, off, o0);
        putLe32(b, off + 4, o1);
        putLe32(b, off + 8, o2);
        putLe32(b, off + 12, o3);
    }

    private static void putLe32(byte[] b, int off, int v) {
        b[off] = (byte) v;
        b[off + 1] = (byte) (v >>> 8);
        b[off + 2] = (byte) (v >>> 16);
        b[off + 3] = (byte) (v >>> 24);
    }

    /** 解密整段索引区（按 16 字节块逐块处理） */
    static void decryptIndex(byte[] buf, int off, int len) {
        for (int i = 0; i + 16 <= len; i += 16) {
            decryptBlock(buf, off + i);
        }
    }
}
