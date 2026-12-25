package com.whale.eggy120;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.app.RemoteInput;
import android.os.Bundle;

/** 接收通知里输入的配对码并执行配对+部署 */
public final class PairReceiver extends BroadcastReceiver {

    public static final String ACTION_INPUT = "com.whale.eggy120.action.PAIR_INPUT";

    @Override
    public void onReceive(final Context context, Intent intent) {
        if (intent == null || !ACTION_INPUT.equals(intent.getAction())) return;
        Bundle r = RemoteInput.getResultsFromIntent(intent);
        if (r == null) return;
        final CharSequence cs = r.getCharSequence(Notifier.KEY_CODE);
        if (cs == null) return;
        final String code = cs.toString().replaceAll("[^0-9]", "");
        if (code.length() < 6) {
            Notifier.info(context, "配对码不对", "需要 6 位数字配对码");
            return;
        }
        Notifier.info(context, "正在配对…", "保持系统配对窗口不要关闭");
        final PendingResult pr = goAsync();
        final Context app = context.getApplicationContext();
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                String res;
                try {
                    res = CoreBridge.pairAndActivate(app, code, 0);
                } catch (Throwable e) {
                    res = "ERR";
                }
                Notifier.cancelPair(app);
                if ("OK".equals(res)) {
                    Notifier.info(app, "激活成功", "后端已就绪，正在检查脚本…");
                    CoreBridge.startGuard(app);
                    CoreBridge.wake();
                    CoreBridge.tick(app);
                } else {
                    Notifier.info(app, "配对/激活失败", "原因：" + res + "（可重试，或改用「电脑脚本启动」）");
                }
                try { pr.finish(); } catch (Throwable ignored) {}
            }
        }, "pair");
        t.setDaemon(true);
        t.start();
    }
}
