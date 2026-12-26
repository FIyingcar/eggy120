package com.whale.eggy120;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 闹钟心跳接收器：把进程/服务拉回来（见 KeepAlive） */
public final class KeepReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            KeepAlive.revive(context);
        } catch (Throwable ignored) {
        }
    }
}
