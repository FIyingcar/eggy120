package com.whale.eggy120;

/**
 * ROTOR 加解密（NeoX 脚本条目外层混淆），与 tools/neox/core/rotor.py 等价。
 * 表由 Python 侧生成后固化在 Tables 中（E 表用于加密，D 表用于解密）。
 */
final class Rotor {
    private static final int NR = 6;
    private static final int SIZE = 256;
    private final int[][] rot;
    private final int[] pos = new int[NR];

    private Rotor(int[][] rot) {
        this.rot = rot;
        System.arraycopy(Tables.ROTOR_POS, 0, this.pos, 0, NR);
    }

    static Rotor dec() {
        return new Rotor(Tables.ROTOR_D);
    }

    static Rotor enc() {
        return new Rotor(Tables.ROTOR_E);
    }

    byte[] decrypt(byte[] in) {
        byte[] out = new byte[in.length];
        for (int n = 0; n < in.length; n++) {
            int c = in[n] & 0xFF;
            for (int i = NR - 1; i >= 0; i--) {
                c = pos[i] ^ rot[i][c];
            }
            out[n] = (byte) c;
            advance();
        }
        return out;
    }

    byte[] encrypt(byte[] in) {
        byte[] out = new byte[in.length];
        for (int n = 0; n < in.length; n++) {
            int c = in[n] & 0xFF;
            for (int i = 0; i < NR; i++) {
                c = rot[i][c ^ pos[i]];
            }
            out[n] = (byte) c;
            advance();
        }
        return out;
    }

    private void advance() {
        int pnew = 0;
        for (int i = 0; i < NR; i++) {
            pnew = ((pos[i] + (pnew >= SIZE ? 1 : 0)) & 0xFF) + rot[i][SIZE];
            pos[i] = pnew % SIZE;
        }
    }
}
