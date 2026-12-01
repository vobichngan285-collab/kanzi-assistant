package com.vobich.bluestar.qwenprobe;

import android.accessibilityservice.AccessibilityService;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * NO screen clicks, gestures, touch-exploration, key handling, TTS, overlays, network,
 * clipboard access, screenshots or raw chat-text persistence. Runs only if user opts in.
 */
public final class ReadOnlyProbeService extends AccessibilityService {
    private static final String TARGET = "com.aliyun.tongyi";
    private static final long SAMPLE_EVERY_MS = 1100L;
    private long lastSample;
    private int sampled;

    private static final class Counts {
        int nodes, buttons, clickable, enabled, textNodes, longTextNodes, maxTextLen;
        int editTexts, webViews, sendLabels, sendClickable, readErrors;
        boolean truncated;
    }

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        // XML restricts events to Qwen. Never request touch exploration, gestures or key filtering.
        getSharedPreferences("probe", MODE_PRIVATE).edit()
            .putString("service_state", "connected").apply();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || event.getPackageName() == null
            || !TARGET.contentEquals(event.getPackageName())) return;
        SharedPreferences prefs = getSharedPreferences("probe", MODE_PRIVATE);
        if (!prefs.getBoolean("armed", false)) return;
        long now = SystemClock.elapsedRealtime();
        if (now - lastSample < SAMPLE_EVERY_MS) return;
        lastSample = now;

        AccessibilityNodeInfo root = null;
        try {
            root = getRootInActiveWindow();
            if (root == null || root.getPackageName() == null
                || !TARGET.contentEquals(root.getPackageName())) {
                save(prefs, "千问事件已收到，但当前无法获得千问窗口节点；可能是切换窗口或系统限制。");
                return;
            }
            Counts c = new Counts();
            inspect(root, 0, c);
            sampled++;
            String status = "sample=" + sampled
                + "\nwindow=qwen"
                + "\nnodes=" + c.nodes + (c.truncated ? " (limit_reached)" : "")
                + "\nbuttons=" + c.buttons
                + "\nclickable=" + c.clickable
                + "\nenabled=" + c.enabled
                + "\neditable=" + c.editTexts
                + "\nwebviews=" + c.webViews
                + "\nreadable_text_nodes=" + c.textNodes
                + "\nlong_text_nodes(>=24)=" + c.longTextNodes
                + "\nmax_text_length=" + c.maxTextLen
                + "\nsend_label_candidates=" + c.sendLabels
                + "\nclickable_send_candidates=" + c.sendClickable
                + "\nnode_read_errors=" + c.readErrors
                + "\n所有统计均不包含实际聊天文字，也不执行任何操作。";
            save(prefs, status);
        } catch (Exception e) {
            save(prefs, "只读扫描发生异常：" + e.getClass().getSimpleName());
        } finally {
            if (root != null) root.recycle();
        }
    }

    private void inspect(AccessibilityNodeInfo node, int depth, Counts c) {
        if (node == null || c.nodes >= 360 || depth >= 20) {
            c.truncated = true;
            return;
        }
        try {
            c.nodes++;
            if (node.isClickable()) c.clickable++;
            if (node.isEnabled()) c.enabled++;
            CharSequence name = node.getClassName();
            String cls = name == null ? "" : name.toString();
            if (cls.endsWith("Button") || cls.contains("Button")) c.buttons++;
            if (cls.contains("EditText")) c.editTexts++;
            if (cls.contains("WebView")) c.webViews++;
            // Text and contentDescription are used transiently only to measure length or
            // detect the generic send button label. They are never persisted or exported.
            CharSequence raw = node.getText();
            int length = raw == null ? 0 : raw.length();
            if (length > 0) c.textNodes++;
            if (length >= 24) c.longTextNodes++;
            c.maxTextLen = Math.max(c.maxTextLen, length);
            CharSequence description = node.getContentDescription();
            String nodeId = node.getViewIdResourceName();
            String id = nodeId == null ? "" : nodeId.toLowerCase(Locale.ROOT);
            String label = ((raw == null ? "" : raw.toString()) + " "
                + (description == null ? "" : description.toString())).trim().toLowerCase(Locale.ROOT);
            boolean looksLikeSend =
                "发送".equals(label) || "发送消息".equals(label) ||
                "send".equals(label) || "send message".equals(label) ||
                "提交".equals(label) ||
                id.endsWith("/send") || id.endsWith("/send_button") || id.endsWith("/btn_send");
            if (looksLikeSend) {
                c.sendLabels++;
                if (node.isClickable()) c.sendClickable++;
            }
            int numChildren = Math.min(node.getChildCount(), 120);
            for (int i = 0; i < numChildren; i++) {
                if (c.nodes >= 360) { c.truncated = true; break; }
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    try { inspect(child, depth + 1, c); }
                    finally { child.recycle(); }
                }
            }
        } catch (Exception e) { c.readErrors++; }
    }

    private void save(SharedPreferences p, String summary) {
        String when = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
        p.edit().putString("snapshot", "time=" + when + "\n" + summary).apply();
    }

    @Override public void onInterrupt() {
        // No speech or gestures to interrupt.
    }
}
