package com.whale.eggy120;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 主界面：状态卡 + 一键激活 + 快捷操作 + 设置 + 自启入口 */
public final class MainActivity extends Activity {

    private static final String DEV_PKG = "com." + "whale.eggy120.helper";

    private boolean night;
    private int cBg, cCard, cText, cSub, cPrim, cPrim2, cGreen, cOrange, cRed, cStroke;
    private TextView tvBackend, tvPort, tvPatch;
    private EditText portInput;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService exec = Executors.newCachedThreadPool();

    private int dp(float v) {
        return (int) (getResources().getDisplayMetrics().density * v + 0.5f);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (DEV_PKG.equals(getPackageName())) {
            buildBlocked();
            return;
        }
        night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        if (night) {
            cBg = 0xFF0D1117; cCard = 0xFF161C26; cText = 0xFFE9EEF6; cSub = 0xFF93A0B4;
            cStroke = 0x1AFFFFFF; cPrim = 0xFF4C7DFF; cPrim2 = 0xFF22B8E6;
            cGreen = 0xFF4ADE80; cOrange = 0xFFFBBF24; cRed = 0xFFF87171;
        } else {
            cBg = 0xFFF3F5FA; cCard = 0xFFFFFFFF; cText = 0xFF17202E; cSub = 0xFF5F6B7D;
            cStroke = 0x14000000; cPrim = 0xFF2557E8; cPrim2 = 0xFF0EA5E9;
            cGreen = 0xFF16A34A; cOrange = 0xFFD97706; cRed = 0xFFDC2626;
        }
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
        refresh();
        CoreBridge.startGuard(this);

        if (Build.VERSION.SDK_INT >= 33) {
            try {
                if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") != 0) {
                    requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 9);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    // ---------------------------------------------------------------- 主题

    private GradientDrawable round(int fill, float radiusDp, int strokeColor) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) g.setStroke(dp(1), strokeColor);
        return g;
    }

    private GradientDrawable grad(int[] colors, float radiusDp) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, colors);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private TextView lab(String s, float sp, int color, boolean bold) {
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
        c.setBackground(round(cCard, 20, cStroke));
        c.setElevation(dp(1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        c.setLayoutParams(lp);
        return c;
    }

    private TextView btn(String text, int fill, int fg) {
        TextView b = lab(text, 15, fg, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(12), dp(14), dp(12), dp(14));
        b.setBackground(round(fill, 16, 0));
        return b;
    }

    private View statusRow(String key, TextView value) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(7), 0, dp(7));
        TextView k = lab(key, 13, cSub, false);
        k.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        value.setTextSize(13);
        value.setTextColor(cText);
        value.setGravity(Gravity.END);
        r.addView(k);
        r.addView(value);
        return r;
    }

    // ---------------------------------------------------------------- UI

    private View buildUi() {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(cBg);
        sv.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(18), dp(18), dp(28));
        sv.addView(root, new ScrollView.LayoutParams(-1, -2));

        // 头部
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setPadding(dp(22), dp(22), dp(22), dp(22));
        head.setBackground(grad(new int[]{0xFF1D4ED8, 0xFF0EA5E9}, 26));
        head.setElevation(dp(3));
        TextView title = lab("蛋仔120帧助手", 23, 0xFFFFFFFF, true);
        head.addView(title);
        TextView subt = lab("本机免 root · 内建无线调试激活 · 60 秒前先看日志", 12, 0xFFDDEBFF, false);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = dp(6);
        subt.setLayoutParams(slp);
        head.addView(subt);
        root.addView(head);

        // 状态卡
        LinearLayout st = card();
        st.addView(lab("运行状态", 14, cText, true));
        tvBackend = new TextView(this);
        tvPort = new TextView(this);
        tvPatch = new TextView(this);
        st.addView(statusRow("后端服务", tvBackend));
        st.addView(statusRow("连接端口", tvPort));
        st.addView(statusRow("补丁状态", tvPatch));
        root.addView(st);

        // 主按钮
        TextView mainBtn = lab("一键激活（无线调试）", 17, 0xFFFFFFFF, true);
        mainBtn.setGravity(Gravity.CENTER);
        mainBtn.setPadding(dp(16), dp(17), dp(16), dp(17));
        mainBtn.setBackground(grad(new int[]{cPrim, cPrim2}, 18));
        mainBtn.setElevation(dp(3));
        LinearLayout.LayoutParams mb = new LinearLayout.LayoutParams(-1, -2);
        mb.topMargin = dp(16);
        mainBtn.setLayoutParams(mb);
        mainBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showPairDialog(); }
        });
        root.addView(mainBtn);

        TextView hint = lab("首次要在 开发者选项 → 无线调试 里配对一次（输 6 位码）；之后会自动切到固定端口，开机自动重连。", 12, cSub, false);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, -2);
        hlp.topMargin = dp(8);
        hlp.leftMargin = dp(4);
        hlp.rightMargin = dp(4);
        hint.setLayoutParams(hlp);
        root.addView(hint);

        // 快捷按钮
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
        rlp.topMargin = dp(14);
        row1.setLayoutParams(rlp);
        TextView bPatch = btn("立即补丁", cCard, cText);
        bPatch.setBackground(round(cCard, 16, cStroke));
        bPatch.setElevation(dp(1));
        TextView bRestore = btn("还原原版", cCard, cText);
        bRestore.setBackground(round(cCard, 16, cStroke));
        bRestore.setElevation(dp(1));
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, -2, 1);
        half.rightMargin = dp(6);
        row1.addView(bPatch, half);
        LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(0, -2, 1);
        half2.leftMargin = dp(6);
        row1.addView(bRestore, half2);
        root.addView(row1);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp2 = new LinearLayout.LayoutParams(-1, -2);
        rlp2.topMargin = dp(10);
        row2.setLayoutParams(rlp2);
        TextView bGame = btn("启动游戏", cPrim, 0xFFFFFFFF);
        TextView bPc = btn("电脑脚本", cCard, cText);
        bPc.setBackground(round(cCard, 16, cStroke));
        bPc.setElevation(dp(1));
        row2.addView(bGame, half);
        row2.addView(bPc, half2);
        root.addView(row2);

        bPatch.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                bg("正在检查脚本…", new java.util.concurrent.Callable<String>() {
                    @Override public String call() { return CoreBridge.tick(MainActivity.this); }
                }, true);
            }
        });
        bRestore.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                bg("正在还原…", new java.util.concurrent.Callable<String>() {
                    @Override public String call() { return CoreBridge.forceRestore(MainActivity.this); }
                }, true);
            }
        });
        bGame.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { launchGame(); }
        });
        bPc.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showPcDialog(); }
        });

        // 设置卡
        LinearLayout set = card();
        set.addView(lab("设置", 14, cText, true));
        LinearLayout portRow = new LinearLayout(this);
        portRow.setOrientation(LinearLayout.HORIZONTAL);
        portRow.setGravity(Gravity.CENTER_VERTICAL);
        portRow.setPadding(0, dp(10), 0, dp(4));
        TextView pk = lab("固定端口（adb tcpip）", 13, cSub, false);
        pk.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        portRow.addView(pk);
        portInput = new EditText(this);
        portInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        portInput.setTextSize(13);
        portInput.setTextColor(cText);
        portInput.setSingleLine(true);
        portInput.setGravity(Gravity.END);
        portInput.setText(String.valueOf(CoreBridge.fixedPort(this)));
        portInput.setLayoutParams(new LinearLayout.LayoutParams(dp(84), -2));
        portRow.addView(portInput);
        TextView save = lab("保存", 13, cPrim, true);
        save.setPadding(dp(10), dp(6), dp(4), dp(6));
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    int p = Integer.parseInt(portInput.getText().toString().trim());
                    if (p < 1024 || p > 65000) throw new NumberFormatException();
                    getSharedPreferences("st", MODE_PRIVATE).edit().putInt("s1", p).commit();
                    Toast.makeText(MainActivity.this, "已保存固定端口 " + p, Toast.LENGTH_SHORT).show();
                    refresh();
                } catch (Throwable t) {
                    Toast.makeText(MainActivity.this, "端口范围 1024-65000", Toast.LENGTH_SHORT).show();
                }
            }
        });
        portRow.addView(save);
        set.addView(portRow);

        Switch sw = new Switch(this);
        sw.setText("自动切固定端口（adb tcpip，断网也能连）");
        sw.setTextSize(13);
        sw.setTextColor(cSub);
        sw.setChecked(CoreBridge.autoTcp(this));
        sw.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(android.widget.CompoundButton b, boolean isChecked) {
                CoreBridge.setAutoTcp(MainActivity.this, isChecked);
            }
        });
        LinearLayout.LayoutParams swlp = new LinearLayout.LayoutParams(-1, -2);
        swlp.topMargin = dp(4);
        set.addView(sw, swlp);

        TextView clear = lab("清理临时文件与备份", 13, cSub, false);
        clear.setPadding(0, dp(12), 0, dp(2));
        clear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("清理数据")
                        .setMessage("会删除私有目录里的加密备份与工作副本，之后补丁会重新生成备份。继续？")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("清理", new android.content.DialogInterface.OnClickListener() {
                            @Override public void onClick(android.content.DialogInterface d, int w) {
                                CoreBridge.clearAll(MainActivity.this);
                                Toast.makeText(MainActivity.this, "已清理", Toast.LENGTH_SHORT).show();
                                refresh();
                            }
                        }).show();
            }
        });
        set.addView(clear);
        root.addView(set);

        // 自启卡
        LinearLayout auto = card();
        auto.addView(lab("后台常驻 / 开机自启", 14, cText, true));
        TextView ad = lab("开启无障碍服务后：系统开机自动拉起后台，进入游戏时立刻检查脚本。ColorOS 需要同时在「自启动」里放行。", 12, cSub, false);
        LinearLayout.LayoutParams adlp = new LinearLayout.LayoutParams(-1, -2);
        adlp.topMargin = dp(6);
        ad.setLayoutParams(adlp);
        auto.addView(ad);
        TextView ball1 = btn("去开启无障碍服务", cPrim, 0xFFFFFFFF);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
        blp.topMargin = dp(12);
        ball1.setLayoutParams(blp);
        ball1.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                } catch (Throwable t) {
                    Toast.makeText(MainActivity.this, "请手动到 设置→无障碍 里开启", Toast.LENGTH_SHORT).show();
                }
            }
        });
        auto.addView(ball1);
        TextView ball2 = btn("忽略电池优化（保活）", cBg, cText);
        ball2.setBackground(round(cBg, 16, cStroke));
        LinearLayout.LayoutParams blp2 = new LinearLayout.LayoutParams(-1, -2);
        blp2.topMargin = dp(8);
        ball2.setLayoutParams(blp2);
        ball2.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:" + getPackageName()));
                    startActivity(i);
                } catch (Throwable t) {
                    try {
                        startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                    } catch (Throwable ignored) {}
                }
            }
        });
        auto.addView(ball2);
        root.addView(auto);

        // 页脚
        TextView foot = lab("仅供学习研究，修改客户端存在账号风控/封禁风险，使用后果自负。完整免责声明见项目仓库 DISCLAIMER.md。", 11, cSub, false);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-1, -2);
        flp.topMargin = dp(16);
        flp.leftMargin = dp(6);
        flp.rightMargin = dp(6);
        foot.setLayoutParams(flp);
        foot.setLineSpacing(0, 1.25f);
        root.addView(foot);

        return sv;
    }

    private void buildBlocked() {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(0xFF101418);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(48), dp(24), dp(24));
        TextView t = lab("开发版不可用", 22, 0xFFFFFFFF, true);
        box.addView(t);
        TextView m = lab("当前是默认包名的开发构建，按设定不启用功能。\n请安装随机包名发布版（每个版本包名不同，升级需卸载重装并重新配对一次）。", 14, 0xFFB9C3D0, false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(14);
        m.setLayoutParams(lp);
        m.setLineSpacing(0, 1.3f);
        box.addView(m);
        TextView b = lab("退出", 16, 0xFF101418, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(round(0xFFFFFFFF, 16, 0));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
        blp.topMargin = dp(26);
        b.setLayoutParams(blp);
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finishAffinity(); }
        });
        box.addView(b);
        sv.addView(box);
        setContentView(sv);
    }

    // ---------------------------------------------------------------- 交互

    private void launchGame() {
        try {
            Intent i = getPackageManager().getLaunchIntentForPackage("com.netease.party");
            if (i == null) {
                Toast.makeText(this, "未安装游戏", Toast.LENGTH_SHORT).show();
                return;
            }
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(this, "启动失败：" + t.getClass().getSimpleName(), Toast.LENGTH_SHORT).show();
        }
    }

    private void showPairDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(16), dp(22), dp(8));
        box.setBackgroundColor(cCard);
        box.addView(lab("无线调试激活", 18, cText, true));
        TextView steps = lab(
                "① 开发者选项 → 无线调试：打开\n" +
                "② 点「使用配对码配对设备」，屏幕显示 6 位码\n" +
                "③ 保持这个系统窗口别关，下拉通知栏，点「输入配对码」通知，把 6 位码填进去\n" +
                "④ 配对成功后自动连上并切固定端口",
                13, cSub, false);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = dp(10);
        steps.setLayoutParams(slp);
        steps.setLineSpacing(0, 1.35f);
        box.addView(steps);

        TextView notifyBtn = lab("发送配对码输入通知（推荐）", 15, 0xFFFFFFFF, true);
        notifyBtn.setGravity(Gravity.CENTER);
        notifyBtn.setPadding(dp(12), dp(14), dp(12), dp(14));
        notifyBtn.setBackground(grad(new int[]{cPrim, cPrim2}, 16));
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-1, -2);
        nlp.topMargin = dp(14);
        notifyBtn.setLayoutParams(nlp);
        box.addView(notifyBtn);

        TextView manualHint = lab("分屏手动输入（把本应用和设置分屏，系统配对窗口才不会关）", 12, cSub, false);
        LinearLayout.LayoutParams mhl = new LinearLayout.LayoutParams(-1, -2);
        mhl.topMargin = dp(14);
        manualHint.setLayoutParams(mhl);
        box.addView(manualHint);

        final EditText codeIn = new EditText(this);
        codeIn.setHint("6 位配对码");
        codeIn.setInputType(InputType.TYPE_CLASS_NUMBER);
        codeIn.setTextColor(cText);
        codeIn.setHintTextColor(cSub);
        codeIn.setTextSize(14);
        box.addView(codeIn);

        final EditText portIn = new EditText(this);
        portIn.setHint("配对端口（可留空，自动发现）");
        portIn.setInputType(InputType.TYPE_CLASS_NUMBER);
        portIn.setTextColor(cText);
        portIn.setHintTextColor(cSub);
        portIn.setTextSize(14);
        box.addView(portIn);

        final TextView manualBtn = lab("开始配对", 15, cPrim, true);
        manualBtn.setGravity(Gravity.CENTER);
        manualBtn.setPadding(dp(12), dp(12), dp(12), dp(6));
        box.addView(manualBtn);

        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setView(box)
                .setNegativeButton("关闭", null)
                .create();
        notifyBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Notifier.pairInput(MainActivity.this);
                Toast.makeText(MainActivity.this, "通知已发送，去无线调试页面操作", Toast.LENGTH_LONG).show();
                dlg.dismiss();
            }
        });
        manualBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String code = codeIn.getText().toString().trim();
                String ps = portIn.getText().toString().trim();
                int pp = 0;
                if (ps.length() > 0) {
                    try { pp = Integer.parseInt(ps); } catch (Throwable ignored) {}
                }
                if (code.length() < 6) {
                    Toast.makeText(MainActivity.this, "配对码是 6 位数字", Toast.LENGTH_SHORT).show();
                    return;
                }
                final int fpp = pp;
                dlg.dismiss();
                bg("正在配对…", new java.util.concurrent.Callable<String>() {
                    @Override public String call() {
                        return CoreBridge.pairAndActivate(MainActivity.this, code, fpp);
                    }
                }, true);
            }
        });
        dlg.show();
    }

    private void showPcDialog() {
        final String cmd = CoreBridge.pcCommand(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(14), dp(20), dp(6));
        box.setBackgroundColor(cCard);
        box.addView(lab("电脑脚本启动（USB 调试）", 17, cText, true));
        TextView t = lab("手机打开 USB 调试并连电脑后，在电脑终端执行下面这条命令（需已安装并打开过本应用；不需要无线调试配对）：", 12, cSub, false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(8);
        t.setLayoutParams(lp);
        box.addView(t);
        TextView cmdv = lab(cmd, 12, cText, false);
        cmdv.setTypeface(Typeface.MONOSPACE);
        cmdv.setPadding(dp(10), dp(10), dp(10), dp(10));
        cmdv.setBackground(round(cBg, 12, cStroke));
        cmdv.setTextIsSelectable(true);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.topMargin = dp(10);
        cmdv.setLayoutParams(clp);
        box.addView(cmdv);
        new AlertDialog.Builder(this).setView(box).setPositiveButton("复制命令", new android.content.DialogInterface.OnClickListener() {
            @Override public void onClick(android.content.DialogInterface d, int w) {
                try {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("cmd", cmd));
                    Toast.makeText(MainActivity.this, "已复制", Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {}
            }
        }).setNegativeButton("关闭", null).show();
    }

    interface Done {
        void on(String result);
    }

    private void bg(final String toast, final java.util.concurrent.Callable<String> job, final boolean announce) {
        if (announce) Toast.makeText(this, toast, Toast.LENGTH_SHORT).show();
        exec.execute(new Runnable() {
            @Override public void run() {
                String r;
                try {
                    r = job.call();
                } catch (Throwable t) {
                    r = "ERR:" + t.getClass().getSimpleName();
                }
                final String res = r;
                main.post(new Runnable() {
                    @Override public void run() {
                        if (announce) Toast.makeText(MainActivity.this, describeResult(res), Toast.LENGTH_LONG).show();
                        refresh();
                    }
                });
            }
        });
    }

    private static String describeResult(String r) {
        if (r == null) return "失败";
        if (r.equals("IDLE") || r.equals("WAIT")) return "等待检查";
        if (r.equals("IDLE") || r.equals("WAIT")) return "等待检查";
        if (r.equals("OK") || r.equals("PATCHED") || r.equals("ALREADY_PATCHED") || r.equals("OK_CACHED")) return "完成";
        if (r.equals("RESTORED")) return "已还原原版";
        if (r.equals("RESTORE_FAIL")) return "还原失败（缺备份）";
        if (r.equals("RESTORED")) return "已还原原版";
        if (r.equals("RESTORE_FAIL")) return "还原失败（缺备份）";
        if (r.equals("UPDATING")) return "游戏正在更新，已暂停操作，等更新结束";
        if (r.equals("UPDATING_RESTORED")) return "更新中，已还原原版条目";
        if (r.equals("UPDATING_NO_BACKUP")) return "更新中，但缺少原版备份（未改动文件）";
        if (r.equals("NO_BACKEND")) return "后端未启动：请先激活";
        if (r.equals("NO_SCRIPT")) return "没找到 script.npk";
        if (r.equals("DEAD")) return "补丁点已失效，已停手";
        if (r.equals("PAIR_NO_PORT")) return "没发现配对端口：手填端口或开无线调试";
        if (r.equals("PAIR_CODE_BAD")) return "配对码格式不对";
        if (r.equals("PAIR_FAIL")) return "配对失败：码错/过期或窗口被关";
        if (r.equals("CONNECT_FAIL")) return "配对成功但连不上：重试一次";
        if (r.equals("DEPLOY_FAIL")) return "后端拉起失败：看日志或改电脑脚本启动";
        if (r.equals("BACKUP_FAIL")) return "备份失败，未写回文件";
        if (r.equals("WRITE_FAIL")) return "写回脚本失败";
        if (r.equals("PATCH_ERR")) return "补丁异常";
        if (r.equals("PATCH_PARTIAL")) return "补丁点不完整";
        return r;
    }

    private void refresh() {
        tvPort.setText("固定 " + CoreBridge.fixedPort(this) + (CoreBridge.autoTcp(this) ? "（自动切换）" : "（仅探测）")
                + (CoreBridge.lastPort(this) > 0 ? " · 上次 " + CoreBridge.lastPort(this) : ""));
        String st = CoreBridge.lastState(this);
        tvPatch.setText(describeResult(st));
        tvPatch.setTextColor(st.startsWith("UPDATING") || st.equals("NO_BACKEND") || st.equals("DEAD") ? cOrange : cText);
        exec.execute(new Runnable() {
            @Override public void run() {
                boolean ok = false;
                try {
                    BackendClient bc = BackendClient.open(MainActivity.this);
                    ok = bc != null && bc.ping();
                } catch (Throwable ignored) {
                }
                final boolean fok = ok;
                main.post(new Runnable() {
                    @Override public void run() {
                        tvBackend.setText(fok ? "已就绪（shell 2000）" : "未启动");
                        tvBackend.setTextColor(fok ? cGreen : cRed);
                    }
                });
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (tvBackend != null) refresh();
    }
}
