package com.whale.eggy120;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 用系统 mDNS 发现本机的 _adb-tls-pairing._tcp / _adb-tls-connect._tcp 端口。
 * 兜底通道：发现不到就走「固定端口/端口扫描/手填」。
 */
final class AdbMdns {

    static final String TYPES_PAIRING = "_adb-tls-pairing._tcp";
    static final String TYPES_CONNECT = "_adb-tls-connect._tcp";

    interface Cb {
        void onFound(int port);
    }

    /** 阻塞探测：找到返回端口，超时返回 -1 */
    static int discover(Context ctx, String type, long timeoutMs) {
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicInteger result = new AtomicInteger(-1);
        final AtomicBoolean stopped = new AtomicBoolean(false);
        NsdManager mgr = (NsdManager) ctx.getApplicationContext().getSystemService(Context.NSD_SERVICE);
        if (mgr == null) return -1;
        final NsdManager.DiscoveryListener[] dl = new NsdManager.DiscoveryListener[1];
        dl[0] = new NsdManager.DiscoveryListener() {
            @Override public void onDiscoveryStarted(String serviceType) {}
            @Override public void onStartDiscoveryFailed(String serviceType, int errorCode) { latch.countDown(); }
            @Override public void onDiscoveryStopped(String serviceType) {}
            @Override public void onStopDiscoveryFailed(String serviceType, int errorCode) {}
            @Override public void onServiceFound(NsdServiceInfo info) {
                if (result.get() >= 0) return;
                try {
                    mgr.resolveService(info, new NsdManager.ResolveListener() {
                        @Override public void onResolveFailed(NsdServiceInfo i, int err) {}
                        @Override public void onServiceResolved(NsdServiceInfo resolved) {
                            int port = resolved.getPort();
                            if (port > 0 && port < 65536 && portOccupiedLocally(port)) {
                                if (result.compareAndSet(-1, port)) {
                                    latch.countDown();
                                }
                            }
                        }
                    });
                } catch (Throwable ignored) {
                }
            }
            @Override public void onServiceLost(NsdServiceInfo info) {}
        };
        try {
            mgr.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, dl[0]);
            latch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (Throwable ignored) {
        } finally {
            try {
                if (stopped.compareAndSet(false, true)) mgr.stopServiceDiscovery(dl[0]);
            } catch (Throwable ignored) {
            }
        }
        return result.get();
    }

    /** 端口在本机已被监听（adbd 正在监听），才认为是本机无线调试端口 */
    static boolean portOccupiedLocally(int port) {
        ServerSocket s = null;
        try {
            s = new ServerSocket();
            s.bind(new InetSocketAddress("127.0.0.1", port), 1);
            return false;
        } catch (IOException e) {
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            if (s != null) try { s.close(); } catch (Throwable ignored) {}
        }
    }
}
