package com.whale.eggy120;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** 通知：前台常驻 + 状态提醒 */
final class Notifier {

    static final String CH_GUARD = "srv_g";
    static final String CH_INFO = "srv_i";
    static final int ID_GUARD = 0x51;
    static final int ID_INFO = 0x53;

    private Notifier() {}

    private static void ensureChannels(Context ctx) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel g = new NotificationChannel(CH_GUARD, "后台运行", NotificationManager.IMPORTANCE_LOW);
        g.setShowBadge(false);
        nm.createNotificationChannel(g);
        nm.createNotificationChannel(new NotificationChannel(CH_INFO, "状态提醒", NotificationManager.IMPORTANCE_DEFAULT));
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
}
