package com.whale.eggy120;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import javax.net.ssl.SSLSocket;

/**
 * 极简 ADB 协议客户端（无线调试 TLS / 已切换的明文 TCP 都能连）。
 * 端口/消息格式参考 Shizuku (Apache-2.0) 与 AOSP adb 协议。
 */
final class AdbClient implements Closeable {

    static final int A_SYNC = 0x434e5953;
    static final int A_CNXN = 0x4e584e43;
    static final int A_AUTH = 0x48545541;
    static final int A_OPEN = 0x4e45504f;
    static final int A_OKAY = 0x59414b4f;
    static final int A_CLSE = 0x45534c43;
    static final int A_WRTE = 0x45545257;
    static final int A_STLS = 0x534c5453;

    static final int A_VERSION = 0x01000000;
    static final int A_MAXDATA = 4096;
    static final int A_STLS_VERSION = 0x01000000;

    private final String host;
    private final int port;
    private final AdbKey key;

    private Socket socket;
    private DataInputStream plainIn;
    private DataOutputStream plainOut;
    private SSLSocket tlsSocket;
    private DataInputStream tlsIn;
    private DataOutputStream tlsOut;
    private boolean useTls;

    private int seq = 1;

    AdbClient(String host, int port, AdbKey key) {
        this.host = host;
        this.port = port;
        this.key = key;
    }

    private DataInputStream in() {
        return useTls ? tlsIn : plainIn;
    }

    private DataOutputStream out() {
        return useTls ? tlsOut : plainOut;
    }

    synchronized void connect() throws IOException {
        Socket s = new Socket();
        s.connect(new InetSocketAddress(host, port), 6000);
        s.setTcpNoDelay(true);
        s.setSoTimeout(8000);
        socket = s;
        plainIn = new DataInputStream(s.getInputStream());
        plainOut = new DataOutputStream(s.getOutputStream());

        writeMsg(A_CNXN, A_VERSION, A_MAXDATA, "host::".getBytes("UTF-8"));
        AdbMessage m = readMsg();
        if (m.command == A_STLS) {
            writeMsg(A_STLS, A_STLS_VERSION, 0, null);
            SSLSocket tls = (SSLSocket) key.sslContext().getSocketFactory().createSocket(socket, host, port, true);
            tls.setSoTimeout(8000);
            tls.startHandshake();
            tlsSocket = tls;
            tlsIn = new DataInputStream(tls.getInputStream());
            tlsOut = new DataOutputStream(tls.getOutputStream());
            useTls = true;
            m = readMsg();
        }
        int guard = 0;
        while (m.command == A_AUTH && guard++ < 4) {
            if (m.data != null && m.arg0 == 1) {
                writeMsg(A_AUTH, 2, 0, key.sign(m.data));
                m = readMsg();
                if (m.command == A_AUTH) {
                    writeMsg(A_AUTH, 3, 0, key.getAdbPublicKey());
                    m = readMsg();
                }
            } else {
                break;
            }
        }
        if (m.command != A_CNXN) throw new IOException("not CNXN: " + m.shortString());
        socket.setSoTimeout(60000);
    }

    /** 在 shell 通道里执行一条命令，返回全部输出（UTF-8） */
    String shell(String cmd) throws IOException {
        return service("shell:" + cmd, 20000);
    }

    /** 发送 tcpip:<port> 服务（等价 adb tcpip port），把 adbd 切到监听该 TCP 端口 */
    String tcpip(int tcpPort) throws IOException {
        return service("tcpip:" + tcpPort, 5000);
    }

    private String service(String dest, int timeoutMs) throws IOException {
        try { socket.setSoTimeout(Math.max(1000, timeoutMs)); } catch (Throwable ignored) {}
        int localId = seq++;
        writeMsg(A_OPEN, localId, 0, (dest + "\u0000").getBytes("UTF-8"));
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        int remoteId = 0;
        AdbMessage m = readMsg(); // initial
        if (m.command == A_CLSE) {
            try { writeMsg(A_CLSE, localId, m.arg0, null); } catch (Throwable ignored) {}
            return "";
        }
        if (m.command == A_OKAY) {
            remoteId = m.arg0;
        } else {
            throw new IOException("open fail: " + m.shortString());
        }
        try {
            while (true) {
                AdbMessage mm = readMsg();
                if (mm.command == A_WRTE) {
                    if (mm.data != null) bos.write(mm.data);
                    if (mm.arg0 != 0) remoteId = mm.arg0;
                    writeMsg(A_OKAY, localId, remoteId, null);
                } else if (mm.command == A_CLSE) {
                    writeMsg(A_CLSE, localId, mm.arg0 != 0 ? mm.arg0 : remoteId, null);
                    break;
                } else {
                    // 其它消息不该出现在这里，尽量不卡死
                    break;
                }
            }
        } catch (IOException e) {
            // 服务切端口时连接被对端断掉属正常，已收的数据照常返回
            if (bos.size() == 0) throw e;
        }
        try { return bos.toString("UTF-8"); } catch (Exception e) { return new String(bos.toByteArray()); }
    }

    // ---------------------------------------------------------------- 报文读写

    private static final class AdbMessage {
        int command, arg0, arg1, dataLen, dataCrc, magic;
        byte[] data;

        String shortString() {
            return String.format("cmd=%08x arg0=%d arg1=%d len=%d", command, arg0, arg1, dataLen);
        }
    }

    private void writeMsg(int command, int arg0, int arg1, byte[] data) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        int len = data == null ? 0 : data.length;
        b.putInt(command);
        b.putInt(arg0);
        b.putInt(arg1);
        b.putInt(len);
        b.putInt(crc(data));
        b.putInt(command ^ 0xFFFFFFFF);
        out().write(b.array());
        if (data != null && data.length > 0) out().write(data);
        out().flush();
    }

    private AdbMessage readMsg() throws IOException {
        byte[] hdr = new byte[24];
        in().readFully(hdr);
        ByteBuffer b = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN);
        AdbMessage m = new AdbMessage();
        m.command = b.getInt();
        m.arg0 = b.getInt();
        m.arg1 = b.getInt();
        m.dataLen = b.getInt();
        m.dataCrc = b.getInt();
        m.magic = b.getInt();
        if (m.magic != (m.command ^ 0xFFFFFFFF)) throw new IOException("bad magic");
        if (m.dataLen < 0 || m.dataLen > (1 << 22)) throw new IOException("bad len " + m.dataLen);
        if (m.dataLen > 0) {
            m.data = new byte[m.dataLen];
            in().readFully(m.data);
        }
        return m;
    }

    private static int crc(byte[] d) {
        if (d == null) return 0;
        int sum = 0;
        for (byte x : d) sum += (x & 0xFF);
        return sum;
    }

    @Override
    public void close() {
        try { if (tlsSocket != null) tlsSocket.close(); } catch (Throwable ignored) {}
        try { if (socket != null) socket.close(); } catch (Throwable ignored) {}
    }
}
