package com.whale.eggy120;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** 通知：前台常驻、配对码输入（RemoteInput）、状态提醒 */
final class Notifier {

    static final String CH_GUARD = "srv_g";
    static final String CH_PAIR = "srv_p";
    static final String CH_INFO = "srv_i";
    static final int ID_GUARD = 0x51;
    static final int ID_PAIR = 0x52;
    static final int ID_INFO = 0x53;
    static final String KEY_CODE = "code";

    private Notifier() {}

    private static void ensureChannels(Context ctx) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel g = new NotificationChannel(CH_GUARD, "后台运行", NotificationManager.IMPORTANCE_LOW);
        g.setShowBadge(false);
        nm.createNotificationChannel(g);
        NotificationChannel p = new NotificationChannel(CH_PAIR, "配对与提示", NotificationManager.IMPORTANCE_HIGH);
        nm.createNotificationChannel(p);
        nm.createNotificationChannel(new NotificationChannel(CH_INFO, "提示", NotificationManager.IMPORTANCE_DEFAULT));
    }

    static Notification guardNotification(Context ctx) {
        ensureChannels(ctx);
        Intent i = new Intent(ctx, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(ctx, 1, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(ctx, CH_GUARD)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("后台护航中")
                .setContentText("监控游戏更新与脚本状态")
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    static void info(Context ctx, String title, String text) {
        try {
            ensureChannels(ctx);
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            Notification n = new Notification.Builder(ctx, CH_INFO)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setAutoCancel(true)
                    .build();
            nm.notify(ID_INFO, n);
        } catch (Throwable ignored) {
        }
    }

    /** 发一个「输入配对码」通知（RemoteInput），用于系统配对窗口开着时下拉通知栏输码 */
    static void pairInput(Context ctx) {
        try {
            ensureChannels(ctx);
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            Intent intent = new Intent(ctx, PairReceiver.class);
            intent.setAction(PairReceiver.ACTION_INPUT);
            PendingIntent pi = PendingIntent.getBroadcast(ctx, 2, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
            RemoteInput ri = new RemoteInput.Builder(KEY_CODE).setLabel("输入 6 位配对码").build();
            Notification.Action act = new Notification.Action.Builder(
                    android.graphics.drawable.Icon.createWithResource(ctx, android.R.drawable.ic_dialog_info),
                    "输入配对码", pi).addRemoteInput(ri).build();
            Notification n = new Notification.Builder(ctx, CH_PAIR)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle("输入配对码")
                    .setContentText("下拉通知栏点「输入配对码」，填开发者选项屏幕上那 6 位")
                    .setStyle(new Notification.BigTextStyle().bigText(
                            "保持系统的「使用配对码配对设备」窗口打开，下拉通知栏点「输入配对码」输入 6 位码。输入后可继续留在此通知；配对成功会弹出提示。"))
                    .addAction(act)
                    .setOngoing(true)
                    .build();
            nm.notify(ID_PAIR, n);
        } catch (Throwable ignored) {
        }
    }

    static void cancelPair(Context ctx) {
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(ID_PAIR);
        } catch (Throwable ignored) {
        }
    }
}
