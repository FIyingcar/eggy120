package com.whale.eggy120;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

/** 接收「随机包名版本」的安装结果（PackageInstaller 回调） */
public final class InstallResultReceiver extends BroadcastReceiver {

    public static final String ACTION_INSTALL_RESULT = "com.whale.eggy120.INSTALL_RESULT";

    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            if (intent == null) return;
            int status = intent.getIntExtra(android.content.pm.PackageInstaller.EXTRA_STATUS, -1);
            if (status == android.content.pm.PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(confirm);
                }
                return;
            }
            String msg;
            if (status == android.content.pm.PackageInstaller.STATUS_SUCCESS) {
                msg = "随机包名版本已安装，请打开新版本";
            } else {
                msg = "安装未完成（status=" + status + "）";
            }
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show();
        } catch (Throwable ignored) {
        }
    }
}
