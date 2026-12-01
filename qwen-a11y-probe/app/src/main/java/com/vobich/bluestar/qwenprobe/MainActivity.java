package com.vobich.bluestar.qwenprobe;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.view.accessibility.AccessibilityManager;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

public final class MainActivity extends Activity {
    private static final String TARGET = "com.aliyun.tongyi";
    private static final int SAVE_REPORT = 301;
    private TextView report;
    private SharedPreferences preferences;

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private TextView label(LinearLayout root, String text, int sp) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(sp);
        v.setPadding(0, dp(8), 0, dp(8));
        root.addView(v);
        return v;
    }

    private void button(LinearLayout root, String name, Runnable action) {
        Button b = new Button(this);
        b.setText(name);
        b.setAllCaps(false);
        root.addView(b, new LinearLayout.LayoutParams(-1, -2));
        b.setOnClickListener(view -> action.run());
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle("蓝星千问只读探针");
        preferences = getSharedPreferences("probe", MODE_PRIVATE);
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(18), dp(18), dp(22));
        scroll.addView(root);
        setContentView(scroll);
        label(root, "蓝星千问客户端无障碍只读实验 0.1.1", 20);
        label(root, "保益悦听继续负责读屏。本实验包不接管触摸探索、不自动点击、不朗读、不记录或导出聊天正文。\n先在系统无障碍设置中手动启用“蓝星千问诊断（只读）”，然后按“开始观察”并打开千问。返回本页查看计数。", 16);
        button(root, "打开系统无障碍设置", () -> {
            try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
            catch (Exception e) { Toast.makeText(this, "无法打开系统设置", Toast.LENGTH_LONG).show(); }
        });
        button(root, "开始只读观察", () -> {
            preferences.edit().putBoolean("armed", true).apply();
            refresh();
        });
        button(root, "停止只读观察", () -> {
            preferences.edit().putBoolean("armed", false).apply();
            refresh();
        });
        button(root, "打开千问（仅打开，不发送）", () -> {
            Intent launch = getPackageManager().getLaunchIntentForPackage(TARGET);
            if (launch == null) {
                Toast.makeText(this, "找不到千问客户端 com.aliyun.tongyi", Toast.LENGTH_LONG).show();
            } else {
                try { startActivity(launch); }
                catch (Exception e) { Toast.makeText(this, "打开千问失败", Toast.LENGTH_LONG).show(); }
            }
        });
        button(root, "观察发送界面（先点此按钮）", () -> {
            preferences.edit().putInt("mode", 1).apply(); refresh();
        });
        button(root, "观察回答界面（先点此按钮）", () -> {
            preferences.edit().putInt("mode", 2).apply(); refresh();
        });
        button(root, "刷新只读结果", this::refresh);
        button(root, "导出脱敏诊断文本", () -> {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.setType("text/plain");
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.putExtra(Intent.EXTRA_TITLE, "BlueStar_Qwen_A11y_Structure_v011.txt");
            startActivityForResult(intent, SAVE_REPORT);
        });
        report = label(root, "", 17);
        refresh();
    }

    private boolean enabled() {
        AccessibilityManager manager = (AccessibilityManager) getSystemService(ACCESSIBILITY_SERVICE);
        if (manager == null) return false;
        List<AccessibilityServiceInfo> services =
            manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
        for (AccessibilityServiceInfo info : services) {
            if (info.getResolveInfo() != null && info.getResolveInfo().serviceInfo != null
                && getPackageName().equals(info.getResolveInfo().serviceInfo.packageName)
                && ReadOnlyProbeService.class.getName().equals(info.getResolveInfo().serviceInfo.name)) return true;
        }
        return false;
    }

    private void refresh() {
        if (report == null) return;
        boolean serviceEnabled = enabled();
        boolean armed = preferences.getBoolean("armed", false);
        String status = "诊断服务：" + (serviceEnabled ? "已启用" : "未启用")
            + "\n只读观察：" + (armed ? "已开始" : "未开始")
            + "\n监测对象：" + TARGET
            + "\n最新快照：\n" + preferences.getString("snapshot", "尚无千问界面记录。请启用诊断、开始观察、打开千问，再返回刷新。")
            + "\n发送页快照：\n" + preferences.getString("send_snapshot", "尚未采集")
            + "\n回答页快照：\n" + preferences.getString("answer_snapshot", "尚未采集")
            + "\n\n说明：仅采集节点位置、类型、长度和控件标识，不保存正文。";
        report.setText(status);
    }

    @Override protected void onResume() {
        super.onResume();
        if (preferences != null) refresh();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != SAVE_REPORT || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        String output = "BlueStar Qwen read-only accessibility probe 0.1.1\n"
            + "target=" + TARGET
            + "\nservice_enabled=" + enabled()
            + "\narmed=" + preferences.getBoolean("armed", false)
            + "\nSEND_SCREEN:\n" + preferences.getString("send_snapshot", "not_captured") + "\nANSWER_SCREEN:\n" + preferences.getString("answer_snapshot", "not_captured") + "\nLATEST:\n" + preferences.getString("snapshot", "no_snapshot")
            + "\nNO_CHAT_TEXT_SAVED_OR_EXPORTED\n";
        try (OutputStream stream = getContentResolver().openOutputStream(data.getData())) {
            if (stream == null) throw new IllegalStateException("no_stream");
            stream.write(output.getBytes(StandardCharsets.UTF_8));
            Toast.makeText(this, "脱敏诊断已保存", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "保存失败：" + e.getClass().getSimpleName(), Toast.LENGTH_LONG).show();
        }
    }
}
