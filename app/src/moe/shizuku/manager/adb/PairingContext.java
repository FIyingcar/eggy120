package moe.shizuku.manager.adb;

/**
 * 配对用的 SPAKE2 上下文（JNI 绑定 libadb.so 里的方法签名，类名必须与 native 注册一致）。
 * libadb.so 来自 Shizuku（Apache-2.0），见 THIRD_PARTY_NOTICES.md。
 */
public final class PairingContext {

    private final long nativePtr;

    private PairingContext(long nativePtr) {
        this.nativePtr = nativePtr;
    }

    public byte[] msg() {
        return nativeMsg(nativePtr);
    }

    public boolean initCipher(byte[] theirMsg) {
        return nativeInitCipher(nativePtr, theirMsg);
    }

    public byte[] encrypt(byte[] in) {
        return nativeEncrypt(nativePtr, in);
    }

    public byte[] decrypt(byte[] in) {
        return nativeDecrypt(nativePtr, in);
    }

    public void destroy() {
        nativeDestroy(nativePtr);
    }

    private native byte[] nativeMsg(long ptr);
    private native boolean nativeInitCipher(long ptr, byte[] theirMsg);
    private native byte[] nativeEncrypt(long ptr, byte[] in);
    private native byte[] nativeDecrypt(long ptr, byte[] in);
    private native void nativeDestroy(long ptr);
    private static native long nativeConstructor(boolean isClient, byte[] password);

    public static PairingContext create(byte[] password) {
        long p = nativeConstructor(true, password);
        return p == 0 ? null : new PairingContext(p);
    }
}
