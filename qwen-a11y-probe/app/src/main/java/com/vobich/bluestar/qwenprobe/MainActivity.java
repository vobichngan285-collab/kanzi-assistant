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
        setTitle("蓝星千问一次发送实验");
        preferences = getSharedPreferences("probe", MODE_PRIVATE);
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(18), dp(18), dp(22));
        scroll.addView(root);
        setContentView(scroll);
        label(root, "蓝星千问客户端一次发送实验 0.1.4", 20);
        label(root, "本版只验证第1关：千问中的待发送照片能否自动发送。已修复输入区域从第12个节点变成第13个节点时无法识别的问题。先在千问准备一张无敏感信息的测试图片，确认缩略图出现后返回实验包授权。会尝试对已验证的发送节点执行一次点击；20秒后自动过期。不获取回答、不朗读、不保存聊天正文。", 16);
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
        button(root, "一次发送授权（先在千问准备待发图片）", () -> {
            if (!enabled()) {
                Toast.makeText(this, "请先启用千问诊断无障碍服务", Toast.LENGTH_LONG).show();
                return;
            }
            new android.app.AlertDialog.Builder(this)
                .setTitle("确认仅发送一次测试图片")
                .setMessage("请确认千问里当前有一张你愿意发送的无敏感测试图片。确认后仅尝试对千问执行一次无障碍发送按钮点击；20秒内未找到安全状态就不发送。")
                .setNegativeButton("取消", (d, which) -> {})
                .setPositiveButton("确认并打开千问", (d, which) -> {
                    Intent target = getPackageManager().getLaunchIntentForPackage(TARGET);
                    if (target == null) {
                        Toast.makeText(this, "未发现千问客户端", Toast.LENGTH_LONG).show(); return;
                    }
                    preferences.edit().putBoolean("click_pending", true)
                        .putLong("click_expires_wall", System.currentTimeMillis() + 20000L)
                        .putString("click_status", "AUTHORIZED_WAITING_FOR_QWEN")
                        .commit();
                    try { startActivity(target); }
                    catch (Exception e) {
                        preferences.edit().putBoolean("click_pending", false)
                            .putString("click_status", "ABORTED_LAUNCH_FAILED").commit();
                        Toast.makeText(this, "未能打开千问，授权已取消", Toast.LENGTH_LONG).show();
                    }
                }).show();
        });
        button(root, "取消本次发送授权", () -> {
            preferences.edit().putBoolean("click_pending", false)
                .putString("click_status", "CANCELLED_BY_USER").commit();
            refresh();
        });
        button(root, "刷新只读结果", this::refresh);
        button(root, "导出脱敏诊断文本", () -> {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.setType("text/plain");
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.putExtra(Intent.EXTRA_TITLE, "BlueStar_Qwen_A11y_Send_Once_v014.txt");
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
            + "\n本次发送授权：" + (preferences.getBoolean("click_pending", false) ? "待执行（最多20秒）" : "未授权") + "\n发送尝试结果：" + preferences.getString("click_status", "尚未试验") + "\n\n说明：ACTION_CLICK被系统接受，不代表千问已经收到消息；必须真机核实。";
        report.setText(status);
    }

    @Override protected void onResume() {
        super.onResume();
        if (preferences != null) refresh();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != SAVE_REPORT || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        String output = "BlueStar Qwen dynamic composer send probe 0.1.4\n"
            + "target=" + TARGET
            + "\nservice_enabled=" + enabled()
            + "\narmed=" + preferences.getBoolean("armed", false)
            + "\nSEND_SCREEN:\n" + preferences.getString("send_snapshot", "not_captured") + "\nANSWER_SCREEN:\n" + preferences.getString("answer_snapshot", "not_captured") + "\nLATEST:\n" + preferences.getString("snapshot", "no_snapshot")
            + "\nclick_pending=" + preferences.getBoolean("click_pending", false) + "\nclick_status=" + preferences.getString("click_status", "NOT_TRIED") + "\nNO_CHAT_TEXT_SAVED_OR_EXPORTED\n";
        try (OutputStream stream = getContentResolver().openOutputStream(data.getData())) {
            if (stream == null) throw new IllegalStateException("no_stream");
            stream.write(output.getBytes(StandardCharsets.UTF_8));
            Toast.makeText(this, "脱敏诊断已保存", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "保存失败：" + e.getClass().getSimpleName(), Toast.LENGTH_LONG).show();
        }
    }
}
