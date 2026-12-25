package com.whale.eggy120;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

import javax.net.ssl.SSLSocket;

import moe.shizuku.manager.adb.PairingContext;

/**
 * Android 11+ 无线调试「配对码配对」客户端：TLS + SPAKE2（libadb.so）。
 * 协议流程与 Shizuku (Apache-2.0) 的 AdbPairingClient 一致。
 */
final class AdbPairingClient implements Closeable {

    static {
        System.loadLibrary("adb");
    }

    private static final int MAX_PEER_INFO = 8192;
    private static final int MAX_PAYLOAD = MAX_PEER_INFO * 2;
    private static final String EXPORT_LABEL = "adb-label\u0000";
    private static final int EXPORT_SIZE = 64;
    private static final int HEADER_SIZE = 6;

    private final String host;
    private final int port;
    private final String pairCode;
    private final AdbKey key;

    private Socket rawSocket;
    private SSLSocket sslSocket;
    private DataInputStream in;
    private DataOutputStream out;
    private PairingContext ctx;

    AdbPairingClient(String host, int port, String pairCode, AdbKey key) {
        this.host = host;
        this.port = port;
        this.pairCode = pairCode;
        this.key = key;
    }

    boolean start() {
        try {
            setupTls();
            if (!exchangeMsgs()) return false;
            return exchangePeerInfo();
        } catch (Throwable t) {
            return false;
        }
    }

    private void setupTls() throws Exception {
        rawSocket = new Socket();
        rawSocket.connect(new InetSocketAddress(host, port), 6000);
        rawSocket.setTcpNoDelay(true);
        rawSocket.setSoTimeout(10000);
        sslSocket = (SSLSocket) key.sslContext().getSocketFactory()
                .createSocket(rawSocket, host, port, true);
        sslSocket.setSoTimeout(10000);
        sslSocket.startHandshake();
        in = new DataInputStream(sslSocket.getInputStream());
        out = new DataOutputStream(sslSocket.getOutputStream());

        byte[] keyMaterial = exportKeyingMaterial(sslSocket, EXPORT_LABEL, EXPORT_SIZE);
        byte[] code = pairCode.getBytes(StandardCharsets.UTF_8);
        byte[] password = new byte[code.length + keyMaterial.length];
        System.arraycopy(code, 0, password, 0, code.length);
        System.arraycopy(keyMaterial, 0, password, code.length, keyMaterial.length);
        ctx = PairingContext.create(password);
        if (ctx == null) throw new IOException("spake ctx fail");
    }

    private static byte[] exportKeyingMaterial(SSLSocket socket, String label, int len) throws Exception {
        Class<?> cc = Class.forName("com.android.org.conscrypt.Conscrypt");
        Method m;
        try {
            m = cc.getMethod("exportKeyingMaterial", SSLSocket.class, String.class, byte[].class, int.class);
        } catch (NoSuchMethodException e) {
            m = cc.getMethod("exportKeyingMaterial", Socket.class, String.class, byte[].class, int.class);
        }
        m.setAccessible(true);
        return (byte[]) m.invoke(null, socket, label, null, len);
    }

    private boolean exchangeMsgs() throws Exception {
        byte[] msg = ctx.msg();
        writePacket((byte) 0, msg);

        byte[] hdr = new byte[HEADER_SIZE];
        in.readFully(hdr);
        ByteBuffer hb = ByteBuffer.wrap(hdr).order(ByteOrder.BIG_ENDIAN);
        byte ver = hb.get();
        byte type = hb.get();
        int payload = hb.getInt();
        if (ver < 1 || ver > 1 || type != 0 || payload <= 0 || payload > MAX_PAYLOAD) return false;
        byte[] their = new byte[payload];
        in.readFully(their);
        return ctx.initCipher(their);
    }

    private boolean exchangePeerInfo() throws Exception {
        byte[] info = new byte[MAX_PEER_INFO];
        byte[] adbPub = key.getAdbPublicKey();
        info[0] = 0; // ADB_RSA_PUB_KEY
        System.arraycopy(adbPub, 0, info, 1, Math.min(adbPub.length, MAX_PEER_INFO - 1));
        byte[] enc = ctx.encrypt(info);
        if (enc == null) return false;
        writePacket((byte) 1, enc);

        byte[] hdr = new byte[HEADER_SIZE];
        in.readFully(hdr);
        ByteBuffer hb = ByteBuffer.wrap(hdr).order(ByteOrder.BIG_ENDIAN);
        byte ver = hb.get();
        byte type = hb.get();
        int payload = hb.getInt();
        if (ver < 1 || ver > 1 || type != 1 || payload <= 0 || payload > MAX_PAYLOAD) return false;
        byte[] their = new byte[payload];
        in.readFully(their);
        byte[] dec = ctx.decrypt(their);
        return dec != null && dec.length == MAX_PEER_INFO;
    }

    private void writePacket(byte type, byte[] payload) throws IOException {
        ByteBuffer hb = ByteBuffer.allocate(HEADER_SIZE).order(ByteOrder.BIG_ENDIAN);
        hb.put((byte) 1);
        hb.put(type);
        hb.putInt(payload.length);
        out.write(hb.array());
        out.write(payload);
        out.flush();
    }

    @Override
    public void close() {
        try { if (ctx != null) ctx.destroy(); } catch (Throwable ignored) {}
        try { if (sslSocket != null) sslSocket.close(); } catch (Throwable ignored) {}
        try { if (rawSocket != null) rawSocket.close(); } catch (Throwable ignored) {}
    }
}
