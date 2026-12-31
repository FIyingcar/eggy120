package com.whale.eggy120;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;

/** 主界面：状态卡 + Shizuku 授权并启动 + 快捷操作 + 权限引导 */
public final class MainActivity extends Activity {

    private static final String DEV_PKG = "com." + "whale.eggy120.helper";
    private static final int REQ_SHIZUKU = 4101;
    private static final int REQ_NOTIFY = 4102;

    private boolean night;
    private int cBg, cSurface, cSurface2, cLine, cText, cSub, cAccent, cAccentInk, cAccentSoft, cOk, cWarn, cErr;

    private TextView tvShizuku, tvLsposed, tvBackend, tvScript;
    private TextView tvNotify, tvBattery, tvA11y;
    private TextView btnPrimary;
    private boolean busy = false;
    private boolean autoRequested = false;
    private boolean pendingInstall = false;
    private long lspSeen = 0;

    // ---------------------------------------------------------------- 性能调优参数
    private static final String[] TUNE_KEYS = {
            "p.hdr", "p.msaa", "p.vsm", "p.sd", "p.sf", "p.tl", "p.tb",
            "p.cm", "p.cs", "p.lu", "p.ls", "p.hr", "p.tr", "p.st"};
    private static final String[] TUNE_LABELS = {
            "HDR / 10-bit 渲染", "抗锯齿 MSAA", "VSM 软阴影", "阴影级联距离 %", "阴影淡出距离 %",
            "贴图最小 LOD", "贴图流控预算", "模型剔除阈值 %", "特效剔除阈值 %",
            "单位 LOD 距离 %", "骨骼 LOD 距离 %", "隐藏角色特效", "特效瞬态缓冲", "特效刷新距离 %"};
    private static final String[] TUNE_DEF = {
            "1", "-1", "1", "100", "100", "-1", "1",
            "100", "100", "100", "100", "0", "1", "100"};
    private static final String[][] TUNE_VALS = {
            {"0", "1"},
            {"-1", "0", "2", "4"},
            {"0", "1"},
            {"50", "75", "100", "125", "150"},
            {"50", "75", "100", "125", "150"},
            {"-1", "0", "1", "2", "3"},
            {"0", "1"},
            {"60", "80", "100", "120", "150"},
            {"60", "80", "100", "120", "150"},
            {"60", "80", "100", "120", "150"},
            {"60", "80", "100", "120", "150"},
            {"0", "1"},
            {"0", "1"},
            {"50", "75", "100", "125", "150"}};
    private final TextView[] tvTune = new TextView[14];
    private final String[] curTune = new String[14];

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService exec = Executors.newCachedThreadPool();
    private Shizuku.OnRequestPermissionResultListener permListener;
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (tvShizuku == null || isFinishing() || isDestroyed()) return;
            refresh();
            main.postDelayed(this, 1500L);
        }
    };

    /** 后台任务提交：Activity 已销毁（exec 已 shutdownNow）时静默丢弃，不能在主线程抛 RejectedExecutionException */
    private void runTask(Runnable r) {
        try {
            if (exec.isShutdown()) return;
            exec.execute(r);
        } catch (Throwable ignored) {
        }
    }

    /** 主线程回调：Activity 已销毁时丢弃（否则回调里 refresh → exec 已关 → 崩）；回调内异常一律吞掉 */
    private void uiPost(final Runnable r) {
        main.post(new Runnable() {
            @Override public void run() {
                try {
                    if (isFinishing() || isDestroyed()) return;
                    r.run();
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private int dp(float v) {
        return (int) (getResources().getDisplayMetrics().density * v + 0.5f);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            LoopServer.start(this);
        } catch (Throwable ignored) {
        }
        night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        applyPalette();
        Window w = getWindow();
        w.setStatusBarColor(cBg);
        w.setNavigationBarColor(cBg);
        try {
            int flags = w.getDecorView().getSystemUiVisibility();
            if (!night) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            else flags &= ~(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
            w.getDecorView().setSystemUiVisibility(flags);
        } catch (Throwable ignored) {
        }

        setContentView(buildUi());
        if (isDefaultPkg()) {
            main.postDelayed(new Runnable() {
                @Override public void run() { showDefaultPkgPrompt(); }
            }, 500);
        }

        try {
            permListener = new PermListener(this);
            Shizuku.addRequestPermissionResultListener(permListener);
        } catch (Throwable ignored) {
        }

        CoreBridge.startGuard(this);
        refresh();
        loadTune();
        runTask(new Runnable() {
            @Override public void run() {
                try {
                    CoreBridge.cleanLegacy(MainActivity.this);
                } catch (Throwable ignored) {
                }
            }
        });

        if (Build.VERSION.SDK_INT >= 33) {
            try {
                if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIFY);
                }
            } catch (Throwable ignored) {
            }
        }

        // 主动请求 Shizuku 授权：服务在跑但还没授权时直接弹请求
        runTask(new Runnable() {
            @Override public void run() {
                final boolean need;
                try {
                    need = CoreBridge.shizukuAlive(MainActivity.this) && !CoreBridge.authorized(MainActivity.this);
                } catch (Throwable t) {
                    return;
                }
                if (need && !autoRequested) {
                    autoRequested = true;
                    uiPost(new Runnable() {
                        @Override public void run() { requestShizuku(); }
                    });
                }
            }
        });
    }

    @Override
    protected void onDestroy() {
        try {
            main.removeCallbacks(ticker);
        } catch (Throwable ignored) {
        }
        try {
            if (permListener != null) Shizuku.removeRequestPermissionResultListener(permListener);
        } catch (Throwable ignored) {
        }
        tvShizuku = null;
        exec.shutdownNow();
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (tvShizuku != null) refresh();
        try {
            main.removeCallbacks(ticker);
            main.postDelayed(ticker, 1500L);
        } catch (Throwable ignored) {
        }
        if (pendingInstall) {
            pendingInstall = false;
            if (canInstall()) doInstallRandom();
        }
    }

    @Override
    protected void onPause() {
        try {
            main.removeCallbacks(ticker);
        } catch (Throwable ignored) {
        }
        super.onPause();
    }


    // ---------------------------------------------------------------- 性能调优 UI

    private String tuneShow(int i, String v) {
        if (i == 0) return "1".equals(v) ? "已开 (10bit)" : "已关 (8bit)";
        if (i == 1) return "-1".equals(v) ? "不接管" : (v + "x");
        if (i == 2) return "1".equals(v) ? "开" : "关";
        if (i == 5) return "-1".equals(v) ? "不接管" : ("LOD " + v);
        if (i == 6) return "1".equals(v) ? "开" : "关 (跳过)";
        if (i == 11) return "1".equals(v) ? "强制隐藏" : "默认";
        if (i == 12) return "1".equals(v) ? "开" : "关";
        return v + "%";
    }

    private void loadTune() {
        runTask(new Runnable() {
            @Override public void run() {
                final String[] vals = new String[TUNE_KEYS.length];
                for (int i = 0; i < TUNE_KEYS.length; i++) {
                    try {
                        vals[i] = CoreBridge.tuneGet(MainActivity.this, TUNE_KEYS[i], TUNE_DEF[i]);
                    } catch (Throwable t) {
                        vals[i] = TUNE_DEF[i];
                    }
                }
                uiPost(new Runnable() {
                    @Override public void run() {
                        for (int i = 0; i < vals.length; i++) {
                            curTune[i] = vals[i];
                            if (tvTune[i] != null) tvTune[i].setText(tuneShow(i, vals[i]));
                        }
                    }
                });
            }
        });
    }

    private void cycleTune(final int i) {
        String cur = curTune[i] == null ? TUNE_DEF[i] : curTune[i];
        String[] vals = TUNE_VALS[i];
        int k = 0;
        for (int j = 0; j < vals.length; j++) if (vals[j].equals(cur)) { k = j; break; }
        final String nv = vals[(k + 1) % vals.length];
        curTune[i] = nv;
        if (tvTune[i] != null) tvTune[i].setText(tuneShow(i, nv));
        runTask(new Runnable() {
            @Override public void run() {
                try {
                    CoreBridge.tuneSet(MainActivity.this, TUNE_KEYS[i], nv);
                } catch (Throwable ignored) {
                }
                String res = "";
                try {
                    if (CoreBridge.isEnabled(MainActivity.this)) res = CoreBridge.reapply(MainActivity.this);
                } catch (Throwable ignored) {
                }
                final String fr = res;
                uiPost(new Runnable() {
                    @Override public void run() {
                        // 自动重打静默完成，不弹 Toast（用户嫌弹窗）；只有重打异常才提示
                        if (fr != null && fr.length() > 0 && !isFine(fr)) {
                            Toast.makeText(MainActivity.this,
                                    TUNE_LABELS[i] + " → " + tuneShow(i, nv) + "（重打异常：" + describe(fr) + "）",
                                    Toast.LENGTH_LONG).show();
                        }
                        refresh();
                    }
                });
            }
        });
    }

    // ---------------------------------------------------------------- 配色 / 基础组件

    private void applyPalette() {
        if (night) {
            cBg = 0xFF0C0E13;
            cSurface = 0xFF151922;
            cSurface2 = 0xFF1C2130;
            cLine = 0xFF262C3A;
            cText = 0xFFECF0F7;
            cSub = 0xFF8B94A7;
            cAccent = 0xFF8B93FF;
            cAccentInk = 0xFF0C0E13;
            cAccentSoft = 0xFF1F2440;
            cOk = 0xFF4ADE80;
            cWarn = 0xFFFBBF24;
            cErr = 0xFFF87171;
        } else {
            cBg = 0xFFF3F5F9;
            cSurface = 0xFFFFFFFF;
            cSurface2 = 0xFFEEF1F6;
            cLine = 0xFFE3E7EF;
            cText = 0xFF12161F;
            cSub = 0xFF667085;
            cAccent = 0xFF4F46E5;
            cAccentInk = 0xFFFFFFFF;
            cAccentSoft = 0xFFECEEFF;
            cOk = 0xFF12A150;
            cWarn = 0xFFC27803;
            cErr = 0xFFD92D20;
        }
    }

    private GradientDrawable round(int fill, float radiusDp, int strokeColor) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) g.setStroke(Math.max(1, dp(1)), strokeColor);
        return g;
    }

    private TextView text(CharSequence s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        return t;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(18), dp(16), dp(18), dp(16));
        c.setBackground(round(cSurface, 20, cLine));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(14);
        c.setLayoutParams(lp);
        return c;
    }

    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(cLine);
        v.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
        return v;
    }

    private LinearLayout makeRow(String label, TextView value) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(11), 0, dp(11));
        TextView k = text(label, 15, cText, false);
        k.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        value.setTextSize(13);
        value.setGravity(Gravity.END);
        value.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        r.addView(k);
        r.addView(value);
        return r;
    }

    private TextView secondaryBtn(String s) {
        TextView b = text(s, 14, cText, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(8), dp(13), dp(8), dp(13));
        b.setBackground(round(cSurface, 14, cLine));
        return b;
    }

    private void setState(TextView t, String s, int color) {
        if (t != null) {
            t.setText(s);
            t.setTextColor(color);
        }
    }

    // ---------------------------------------------------------------- UI

    private View buildUi() {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(cBg);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(true);
        sv.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(26), dp(18), dp(34));
        sv.addView(root, new ScrollView.LayoutParams(-1, -2));

        // 运行状态
        LinearLayout st = card();
        st.addView(text("运行状态", 13, cSub, true));
        TextView stDesc = text("shizuku或是lsposed其中一个授权成功即可使用,但shizuku为保证成功补丁需授予额外权限(详见权限与保活)", 12, cSub, false);
        LinearLayout.LayoutParams sdlp = new LinearLayout.LayoutParams(-1, -2);
        sdlp.topMargin = dp(4);
        sdlp.bottomMargin = dp(8);
        stDesc.setLayoutParams(sdlp);
        stDesc.setLineSpacing(0, 1.25f);
        st.addView(stDesc);

        tvShizuku = text("", 13, cSub, false);
        LinearLayout rShizuku = makeRow("Shizuku 授权", tvShizuku);
        rShizuku.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onShizukuRow(); }
        });
        st.addView(rShizuku);
        st.addView(divider());

        tvLsposed = text("", 13, cSub, false);
        LinearLayout rLsposed = makeRow("LSPosed 通道", tvLsposed);
        rLsposed.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Toast.makeText(MainActivity.this, "LSPosed 通道需在 LSPosed 管理器里启用模块并勾选蛋仔派对；它与 Shizuku 通道共用「开始补丁 / 停止补丁」这个开关。", Toast.LENGTH_LONG).show();
            }
        });
        st.addView(rLsposed);
        st.addView(divider());

        tvBackend = text("", 13, cSub, false);
        st.addView(makeRow("后台服务", tvBackend));
        st.addView(divider());

        tvScript = text("", 13, cSub, false);
        st.addView(makeRow("游戏脚本", tvScript));
        root.addView(st);

        // 主按钮
        btnPrimary = text("授权并启动", 16, cAccentInk, true);
        btnPrimary.setGravity(Gravity.CENTER);
        btnPrimary.setPadding(0, dp(15), 0, dp(15));
        btnPrimary.setBackground(round(cAccent, 16, 0));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, -2);
        plp.topMargin = dp(16);
        btnPrimary.setLayoutParams(plp);
        btnPrimary.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onPrimary(); }
        });
        root.addView(btnPrimary);

        // 快捷操作 2x2
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp1 = new LinearLayout.LayoutParams(-1, -2);
        rlp1.topMargin = dp(16);
        row1.setLayoutParams(rlp1);
        TextView bPatch = secondaryBtn("开始补丁");
        bPatch.setBackground(round(cAccentSoft, 14, 0));
        bPatch.setTextColor(cAccent);
        TextView bRestore = secondaryBtn("停止补丁");
        LinearLayout.LayoutParams h1 = new LinearLayout.LayoutParams(0, -2, 1);
        h1.rightMargin = dp(5);
        LinearLayout.LayoutParams h2 = new LinearLayout.LayoutParams(0, -2, 1);
        h2.leftMargin = dp(5);
        row1.addView(bPatch, h1);
        row1.addView(bRestore, h2);
        root.addView(row1);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp2 = new LinearLayout.LayoutParams(-1, -2);
        rlp2.topMargin = dp(10);
        row2.setLayoutParams(rlp2);
        TextView bGame = secondaryBtn("启动蛋仔派对");
        bGame.setBackground(round(cAccentSoft, 14, 0));
        bGame.setTextColor(cAccent);
        TextView bClear = secondaryBtn("清理备份数据");
        row2.addView(bGame, h1);
        row2.addView(bClear, h2);
        root.addView(row2);

        bPatch.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { doStart(); }
        });
        bRestore.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { doStop(); }
        });
        bGame.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { launchGame(); }
        });
        bClear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { confirmClear(); }
        });

        // 性能调优
        LinearLayout tune = card();
        tune.addView(text("性能调优", 13, cSub, true));
        TextView tHint = text("点一项循环切换取值；已开启补丁时改动会自动重新应用一次", 12, cSub, false);
        LinearLayout.LayoutParams thlp = new LinearLayout.LayoutParams(-1, -2);
        thlp.topMargin = dp(4);
        thlp.bottomMargin = dp(6);
        tHint.setLayoutParams(thlp);
        tune.addView(tHint);
        for (int i = 0; i < TUNE_KEYS.length; i++) {
            final int idx = i;
            tvTune[i] = text("…", 13, cSub, false);
            LinearLayout row = makeRow(TUNE_LABELS[i], tvTune[i]);
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { cycleTune(idx); }
            });
            tune.addView(row);
            if (i < TUNE_KEYS.length - 1) tune.addView(divider());
        }
        root.addView(tune);

        // 权限与保活
        LinearLayout perm = card();
        perm.addView(text("权限与保活(lsposed用户不必要授权)", 13, cSub, true));

        tvNotify = text("", 13, cSub, false);
        LinearLayout rNotify = makeRow("通知权限", tvNotify);
        rNotify.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onNotifyRow(); }
        });
        perm.addView(rNotify);
        perm.addView(divider());

        tvBattery = text("", 13, cSub, false);
        LinearLayout rBattery = makeRow("忽略电池优化", tvBattery);
        rBattery.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { askBattery(true); }
        });
        perm.addView(rBattery);
        perm.addView(divider());

        tvA11y = text("", 13, cSub, false);
        LinearLayout rA11y = makeRow("无障碍服务（egg120自启动）", tvA11y);
        rA11y.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openA11ySettings(); }
        });
        perm.addView(rA11y);
        root.addView(perm);

        // 页脚
        TextView foot = text("仅供学习研究，修改客户端存在账号风控/封禁风险，后果自负。完整声明见仓库 DISCLAIMER.md。", 11, cSub, false);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-1, -2);
        flp.topMargin = dp(18);
        flp.leftMargin = dp(6);
        flp.rightMargin = dp(6);
        foot.setLayoutParams(flp);
        foot.setLineSpacing(0, 1.25f);
        root.addView(foot);

        return sv;
    }

    // ---------------------------------------------------------------- 默认包名引导（安装本机构建随机包名版本）

    private boolean isDefaultPkg() {
        return DEV_PKG.equals(getPackageName());
    }

    private boolean canInstall() {
        try {
            return Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls();
        } catch (Throwable t) {
            return false;
        }
    }

    private void showDefaultPkgPrompt() {
        try {
            new AlertDialog.Builder(this)
                    .setTitle("当前为默认包名版本")
                    .setMessage("检测到当前安装的是默认包名版本，特征较明显。\n建议安装本机构建随机包名版本以增强防特征。")
                    .setNegativeButton("稍后", null)
                    .setPositiveButton("安装随机版", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int w) { startInstallRandom(); }
                    }).show();
        } catch (Throwable ignored) {
        }
    }

    private void startInstallRandom() {
        if (!canInstall()) {
            pendingInstall = true;
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                Toast.makeText(this, "请先允许本应用安装未知来源应用，返回后自动继续安装", Toast.LENGTH_LONG).show();
            } catch (Throwable t) {
                Toast.makeText(this, "请先到系统设置里允许本应用安装未知来源应用", Toast.LENGTH_LONG).show();
            }
            return;
        }
        doInstallRandom();
    }

    private void doInstallRandom() {
        Toast.makeText(this, "正在安装随机包名版本…", Toast.LENGTH_SHORT).show();
        runTask(new Runnable() {
            @Override public void run() {
                String err = null;
                try {
                    File apk = new File(getCacheDir(), "r.apk");
                    InputStream in = getAssets().open("r.apk");
                    FileOutputStream fo = new FileOutputStream(apk);
                    try {
                        byte[] buf = new byte[65536];
                        int n;
                        while ((n = in.read(buf)) > 0) fo.write(buf, 0, n);
                        fo.getFD().sync();
                    } finally {
                        try { in.close(); } catch (Throwable ignored) {}
                        try { fo.close(); } catch (Throwable ignored) {}
                    }
                    android.content.pm.PackageInstaller pi = null;
                    try {
                        pi = getPackageManager().getPackageInstaller();
                    } catch (Throwable ignored) {
                    }
                    if (pi == null) {
                        err = "系统不支持安装器";
                    } else {
                        android.content.pm.PackageInstaller.SessionParams sp = new android.content.pm.PackageInstaller.SessionParams(
                                android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                        int id = pi.createSession(sp);
                        android.content.pm.PackageInstaller.Session s = pi.openSession(id);
                        try {
                            OutputStream o = s.openWrite("r.apk", 0L, 0L);
                            try {
                                FileInputStream fi = new FileInputStream(apk);
                                try {
                                    byte[] buf = new byte[65536];
                                    int n;
                                    while ((n = fi.read(buf)) > 0) o.write(buf, 0, n);
                                    o.flush();
                                    try { s.fsync(o); } catch (Throwable ignored) {}
                                } finally {
                                    try { fi.close(); } catch (Throwable ignored) {}
                                }
                            } finally {
                                try { o.close(); } catch (Throwable ignored) {}
                            }
                            Intent res = new Intent(MainActivity.this, InstallResultReceiver.class)
                                    .setAction(InstallResultReceiver.ACTION_INSTALL_RESULT);
                            android.app.PendingIntent cb = android.app.PendingIntent.getBroadcast(MainActivity.this, 0x1a2, res,
                                    android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_MUTABLE);
                            s.commit(cb.getIntentSender());
                        } finally {
                            try { s.close(); } catch (Throwable ignored) {}
                        }
                    }
                    apk.delete();
                } catch (Throwable t) {
                    err = t.getClass().getSimpleName();
                }
                final String fe = err;
                if (fe != null) {
                    uiPost(new Runnable() {
                        @Override public void run() {
                            Toast.makeText(MainActivity.this, "安装失败：" + fe, Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        });
    }

    // ---------------------------------------------------------------- 状态刷新

    private void refresh() {
        if (tvShizuku == null || isFinishing() || isDestroyed()) return;
        updateShizukuStatus();
        updatePermStatus();
        runTask(new Runnable() {
            @Override public void run() {
                String st = null;
                long seen = 0;
                try {
                    st = CoreBridge.status(MainActivity.this);
                } catch (Throwable ignored) {
                }
                try {
                    seen = CoreBridge.seenAt(MainActivity.this);
                } catch (Throwable ignored) {
                }
                final String fst = st;
                final long fseen = seen;
                uiPost(new Runnable() {
                    @Override public void run() {
                        lspSeen = fseen;
                        if (fst != null) applyScriptStatus(fst);
                        applyLsposed();
                    }
                });
            }
        });
    }

    /**
     * LSPosed 通道状态：游戏启动时若模块启用且作用域含蛋仔，游戏进程里的 LSPosed 通道会来问一次补丁开关，
     * 这里记录的「最近触发」就是它来过的最直接证据（lspctl 只允许 ADB root shell 调用，Shizuku 里跑会 AUTH_DENIED）。
     */
    private void applyLsposed() {
        if (tvLsposed == null) return;
        long now = System.currentTimeMillis();
        if (lspSeen > 0 && now >= lspSeen && now - lspSeen < 30L * 24 * 3600 * 1000) {
            setState(tvLsposed, "已启用 · 最近触发 " + ago(lspSeen), cOk);
        } else {
            setState(tvLsposed, "未检测到（启动一次游戏后显示）", cSub);
        }
    }

    private static String ago(long t) {
        long d = System.currentTimeMillis() - t;
        if (d < 0) d = 0;
        long min = d / 60000L;
        if (min < 1) return "刚刚";
        if (min < 60) return min + " 分钟前";
        long h = min / 60;
        if (h < 24) return h + " 小时前";
        return (h / 24) + " 天前";
    }

    private void updateShizukuStatus() {
        if (!CoreBridge.shizukuAlive(this)) {
            setState(tvShizuku, "未运行", cSub);
        } else if (!CoreBridge.authorized(this)) {
            setState(tvShizuku, "未授权 · 点击授权", cWarn);
        } else {
            int uid = CoreBridge.shellUid(this);
            setState(tvShizuku, uid >= 0 ? "已授权 · uid " + uid : "已授权", cOk);
        }
    }

    private void updatePermStatus() {
        boolean notif = true;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            notif = nm != null && nm.areNotificationsEnabled();
        } catch (Throwable ignored) {
        }
        setState(tvNotify, notif ? "已开启" : "未开启 · 点击开启", notif ? cOk : cWarn);

        boolean bat = false;
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            bat = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Throwable ignored) {
        }
        setState(tvBattery, bat ? "已忽略" : "未设置 · 点击前往", bat ? cOk : cWarn);

        boolean a11y = isA11yOn();
        setState(tvA11y, a11y ? "已开启" : "未开启 · 点击前往", a11y ? cOk : cWarn);
    }

    private boolean isA11yOn() {
        String pkg = getPackageName();
        String full = EggyA11yService.class.getName();
        try {
            String s = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (s != null) {
                for (String e : s.split(":")) {
                    e = e.trim();
                    int sl = e.indexOf('/');
                    if (sl <= 0) continue;
                    String p = e.substring(0, sl);
                    String c = e.substring(sl + 1);
                    if (!pkg.equals(p)) continue;
                    if (c.startsWith(".")) c = pkg + c;
                    if (c.equals(full) || c.endsWith("." + EggyA11yService.class.getSimpleName())) return true;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            android.view.accessibility.AccessibilityManager am =
                    (android.view.accessibility.AccessibilityManager) getSystemService(ACCESSIBILITY_SERVICE);
            if (am != null) {
                java.util.List<android.accessibilityservice.AccessibilityServiceInfo> list =
                        am.getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
                if (list != null) {
                    for (android.accessibilityservice.AccessibilityServiceInfo i : list) {
                        if (i == null || i.getResolveInfo() == null || i.getResolveInfo().serviceInfo == null) continue;
                        android.content.pm.ServiceInfo si = i.getResolveInfo().serviceInfo;
                        if (pkg.equals(si.packageName) && full.equals(si.name)) return true;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private void applyScriptStatus(String st) {
        if (tvBackend == null) return;
        if ("NO_BACKEND".equals(st)) {
            setState(tvBackend, "未启动", cSub);
            setState(tvScript, "—", cSub);
            return;
        }
        setState(tvBackend, "运行中", cOk);
        if ("STOPPED".equals(st)) {
            setState(tvScript, "已停止 · 原版", cSub);
        } else if ("PATCHED".equals(st)) {
            setState(tvScript, "已打补丁", cOk);
        } else if ("UNPATCHED".equals(st)) {
            setState(tvScript, "未打补丁", cWarn);
        } else if ("NO_SCRIPT".equals(st)) {
            setState(tvScript, "未找到 script.npk", cErr);
        } else if ("ERR".equals(st)) {
            setState(tvScript, "读取异常", cWarn);
        } else {
            setState(tvScript, describe(st), cText);
        }
    }

    // ---------------------------------------------------------------- 交互

    private void onPrimary() {
        if (busy) return;
        boolean alive = CoreBridge.shizukuAlive(this);
        if (!alive) {
            showShizukuHelp();
            return;
        }
        if (!CoreBridge.authorized(this)) {
            requestShizuku();
            return;
        }
        doActivate();
    }

    private void onShizukuRow() {
        if (!CoreBridge.shizukuAlive(this)) {
            showShizukuHelp();
        } else if (!CoreBridge.authorized(this)) {
            requestShizuku();
        } else {
            Toast.makeText(this, "Shizuku 已授权", Toast.LENGTH_SHORT).show();
        }
    }

    private void requestShizuku() {
        try {
            Shizuku.requestPermission(REQ_SHIZUKU);
        } catch (Throwable t) {
            Toast.makeText(this, "请求 Shizuku 授权失败，请确认 Shizuku 正在运行", Toast.LENGTH_SHORT).show();
        }
    }

    private void onPermResult(int requestCode, int grantResult) {
        if (requestCode != REQ_SHIZUKU) return;
        if (grantResult == PackageManager.PERMISSION_GRANTED) {
            doActivate();
        } else {
            Toast.makeText(this, "Shizuku 授权被拒绝", Toast.LENGTH_SHORT).show();
        }
        refresh();
    }

    private boolean isInstalled(String pkg) {
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private void showShizukuHelp() {
        final boolean installed = isInstalled("moe.shizuku.privileged.api");
        String msg = installed
                ? "Shizuku 已安装但服务没有运行。\n\n请打开 Shizuku，按提示启动服务（root 或无无线调试均可），完成后回到本页再点「授权并启动」。"
                : "没有检测到 Shizuku。\n\n请先安装 Shizuku 并启动它的服务，完成后回到本页再点「授权并启动」。";
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle("需要 Shizuku")
                .setMessage(msg)
                .setNegativeButton("关闭", null);
        if (installed) {
            b.setPositiveButton("打开 Shizuku", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int w) {
                    try {
                        Intent i = getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
                        if (i != null) startActivity(i);
                    } catch (Throwable ignored) {
                    }
                }
            });
        }
        b.show();
    }

    private void setBusy(boolean b, String label) {
        busy = b;
        if (btnPrimary != null) {
            btnPrimary.setEnabled(!b);
            btnPrimary.setAlpha(b ? 0.6f : 1f);
            btnPrimary.setText(b && label != null ? label : "授权并启动");
        }
    }

    private void doActivate() {
        if (busy) return;
        setBusy(true, "正在启动后台…");
        runTask(new Runnable() {
            @Override public void run() {
                String r = "ERR";
                String t = "";
                boolean en = false;
                try {
                    r = CoreBridge.deploy(MainActivity.this);
                    if ("OK".equals(r)) {
                        CoreBridge.cleanLegacy(MainActivity.this);
                        en = CoreBridge.isEnabled(MainActivity.this);
                        if (en) {
                            CoreBridge.startGuard(MainActivity.this);
                            CoreBridge.wake();
                            t = CoreBridge.tick(MainActivity.this);
                        }
                    }
                } catch (Throwable ignored) {
                }
                final String fr = r, ft = t;
                final boolean fen = en;
                uiPost(new Runnable() {
                    @Override public void run() {
                        setBusy(false, null);
                        String msg;
                        if ("OK".equals(fr)) {
                            if (fen) msg = (ft != null && ft.length() > 0) ? describe(ft) : "后台已启动";
                            else msg = "后台已启动；点「开始补丁」开启守护";
                            askBattery(false);
                        } else {
                            msg = "启动失败：" + describe(fr);
                        }
                        Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
                        refresh();
                    }
                });
            }
        });
    }

    /** 开始补丁：打开补丁开关 → 常驻前台服务 + 守卫线程 → 立刻执行一次补丁 */
    private void doStart() {
        if (busy) return;
        setBusy(true, "正在开启…");
        runTask(new Runnable() {
            @Override public void run() {
                String r;
                try {
                    // 先写开关（.s 的 en=1）再拉服务：服务 onStartCommand 会读开关，反了会立刻自杀
                    CoreBridge.setEnabled(MainActivity.this, true);
                    try {
                        Intent si = new Intent(MainActivity.this, GuardService.class);
                        if (Build.VERSION.SDK_INT >= 26) startForegroundService(si);
                        else startService(si);
                    } catch (Throwable ignored) {
                    }
                    CoreBridge.startGuard(MainActivity.this);
                    CoreBridge.wake();
                    // 后端被停掉过（停止补丁会停后端）就先重新部署
                    try {
                        if ("NO_BACKEND".equals(CoreBridge.status(MainActivity.this))) {
                            CoreBridge.deploy(MainActivity.this);
                        }
                    } catch (Throwable ignored) {
                    }
                    r = CoreBridge.tick(MainActivity.this);
                } catch (Throwable t) {
                    r = "ERR";
                }
                final String fr = r;
                uiPost(new Runnable() {
                    @Override public void run() {
                        setBusy(false, null);
                        Toast.makeText(MainActivity.this, "补丁已开启：" + describe(fr), Toast.LENGTH_LONG).show();
                        refresh();
                    }
                });
            }
        });
    }

    /** 停止补丁：关开关 → 守卫线程退出 → 立刻还原原版 */
    private void doStop() {
        if (busy) return;
        setBusy(true, "正在停止…");
        runTask(new Runnable() {
            @Override public void run() {
                String r;
                try {
                    CoreBridge.setEnabled(MainActivity.this, false);
                    KeepAlive.stop(MainActivity.this);
                    CoreBridge.wake();
                    r = CoreBridge.forceRestore(MainActivity.this);
                    // 停止补丁：连 Shizuku 后端进程一起停掉（下次「开始补丁」会自动重新部署）
                    try {
                        CoreBridge.stopBackend(MainActivity.this);
                    } catch (Throwable ignored) {
                    }
                } catch (Throwable t) {
                    r = "ERR";
                }
                final String fr = r;
                uiPost(new Runnable() {
                    @Override public void run() {
                        try {
                            stopService(new Intent(MainActivity.this, GuardService.class));
                        } catch (Throwable ignored) {
                        }
                        setBusy(false, null);
                        Toast.makeText(MainActivity.this,
                                "OK".equals(fr) ? "已停止并还原原版" : ("已关闭开关；" + describe(fr)),
                                Toast.LENGTH_LONG).show();
                        refresh();
                    }
                });
            }
        });
    }

    private void confirmClear() {
        new AlertDialog.Builder(this)
                .setTitle("清理备份数据")
                .setMessage("会删除应用私有目录里的加密备份与工作副本，之后检查补丁时会重新生成备份。继续？")
                .setNegativeButton("取消", null)
                .setPositiveButton("清理", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        CoreBridge.clearAll(MainActivity.this);
                        Toast.makeText(MainActivity.this, "已清理", Toast.LENGTH_SHORT).show();
                        refresh();
                    }
                }).show();
    }

    private void launchGame() {
        try {
            Intent i = getPackageManager().getLaunchIntentForPackage("com.netease.party");
            if (i == null) {
                i = new Intent(Intent.ACTION_MAIN);
                i.addCategory(Intent.CATEGORY_LAUNCHER);
                i.setClassName("com.netease.party", "com.netease.party.unisdk.switchlaunchicon.alias_default");
            }
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(this, "启动失败：" + t.getClass().getSimpleName(), Toast.LENGTH_SHORT).show();
        }
    }

    private void onNotifyRow() {
        boolean ok = true;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            ok = nm != null && nm.areNotificationsEnabled();
        } catch (Throwable ignored) {
        }
        if (!ok) {
            if (Build.VERSION.SDK_INT >= 33) {
                try {
                    requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIFY);
                    return;
                } catch (Throwable ignored) {
                }
            }
            try {
                Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                i.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
                startActivity(i);
            } catch (Throwable ignored) {
            }
        } else {
            Toast.makeText(this, "通知权限已开启", Toast.LENGTH_SHORT).show();
        }
    }

    private void askBattery(boolean force) {
        boolean ignored = false;
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            ignored = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Throwable t) {
            ignored = false;
        }
        if (ignored) {
            if (force) Toast.makeText(this, "已忽略电池优化", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Throwable t) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Throwable ignored2) {
            }
        }
    }

    private void openA11ySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (Throwable t) {
            Toast.makeText(this, "请手动到 设置 → 无障碍 里开启", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIFY) refresh();
    }

    // ---------------------------------------------------------------- 结果文案

    /** 调优改参数触发的自动重打：这些返回都算正常完成，静默处理不弹提示 */
    private static boolean isFine(String r) {
        return "PATCHED".equals(r) || "OK_CACHED".equals(r) || "ALREADY_PATCHED".equals(r) || "RESTORED".equals(r);
    }

    private static String describe(String r) {
        if (r == null) return "失败";
        if ("OK".equals(r)) return "已就绪";
        if ("PATCHED".equals(r)) return "补丁已生效";
        if ("ALREADY_PATCHED".equals(r)) return "已打补丁，无需再改";
        if ("OK_CACHED".equals(r)) return "已是最新补丁";
        if ("RESTORED".equals(r)) return "已还原为原版";
        if ("RESTORE_FAIL".equals(r)) return "还原失败：缺少原版备份";
        if ("STOPPED".equals(r)) return "补丁开关已关闭";
        if ("UPDATING".equals(r)) return "游戏正在更新，稍后自动处理";
        if ("UPDATING_RESTORED".equals(r)) return "游戏更新中，已临时还原原版";
        if ("UPDATING_NO_BACKUP".equals(r)) return "游戏更新中，但缺少原版备份";
        if ("NO_BACKEND".equals(r)) return "后台服务未运行，请先授权并启动";
        if ("NO_AUTH".equals(r)) return "还没有 Shizuku 授权";
        if ("NO_SCRIPT".equals(r)) return "没找到游戏脚本 script.npk";
        if ("DEAD".equals(r)) return "补丁点已失效，已停手不改文件";
        if ("DEPLOY_FAIL".equals(r)) return "后台服务没能启动";
        if ("PATCH_PARTIAL".equals(r)) return "补丁点不完整";
        if ("WRITE_FAIL".equals(r)) return "写回脚本失败";
        if ("BACKUP_FAIL".equals(r)) return "备份失败，未写回";
        if ("COPY_FAIL".equals(r)) return "复制脚本失败";
        if ("PATCH_ERR".equals(r)) return "补丁异常";
        if (r.startsWith("ERR")) return "出错";
        return r;
    }

    private static final class PermListener implements Shizuku.OnRequestPermissionResultListener {
        private final WeakReference<MainActivity> ref;

        PermListener(MainActivity a) {
            ref = new WeakReference<MainActivity>(a);
        }

        @Override
        public void onRequestPermissionResult(final int requestCode, final int grantResult) {
            final MainActivity a = ref.get();
            if (a == null) return;
            a.runOnUiThread(new Runnable() {
                @Override public void run() {
                    a.onPermResult(requestCode, grantResult);
                }
            });
        }
    }
}
