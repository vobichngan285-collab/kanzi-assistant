package com.vobich.bluestar.qwenprobe;

import android.accessibilityservice.AccessibilityService;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Read-only Qwen UI structure probe. Never stores chat text or performs actions. */
public final class ReadOnlyProbeService extends AccessibilityService {
    private static final String TARGET = "com.aliyun.tongyi";
    private static final long SAMPLE_EVERY_MS = 900;
    private static final int MAX_NODES = 400;
    private long lastSample;
    private int serial;

    private static final class Finding {
        int nodes, clickable, textNodes, maxTextLength, errors, editable, buttonCount;
        boolean truncated;
        final List<String> controls = new ArrayList<>();
        final List<String> longTexts = new ArrayList<>();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || event.getPackageName() == null
                || !TARGET.contentEquals(event.getPackageName())) return;
        SharedPreferences prefs = getSharedPreferences("probe", MODE_PRIVATE);
        if (!prefs.getBoolean("armed", false)) return;
        long elapsed = SystemClock.elapsedRealtime();
        if (elapsed - lastSample < SAMPLE_EVERY_MS) return;
        lastSample = elapsed;
        int mode = prefs.getInt("mode", 0);
        AccessibilityNodeInfo root = null;
        try {
            root = getRootInActiveWindow();
            if (root == null || root.getPackageName() == null
                    || !TARGET.contentEquals(root.getPackageName())) return;
            Finding f = new Finding();
            traverse(root, f, 0, "0");
            StringBuilder out = new StringBuilder();
            out.append("version=0.1.1\n");
            out.append("time=").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date())).append('\n');
            out.append("mode=").append(mode == 1 ? "SEND_COMPOSER" : mode == 2 ? "ANSWER_SCREEN" : "GENERAL").append('\n');
            out.append("sample=").append(++serial).append('\n');
            out.append("nodes=").append(f.nodes).append(" clickable=").append(f.clickable)
                .append(" text_nodes=").append(f.textNodes).append(" editable=").append(f.editable)
                .append(" buttons=").append(f.buttonCount).append('\n');
            out.append("max_text_length=").append(f.maxTextLength).append(" errors=").append(f.errors)
                .append(" truncated=").append(f.truncated).append('\n');
            out.append("CONTROL_CANDIDATES (structure only):\n");
            for (String s : f.controls) out.append(s).append('\n');
            out.append("LONG_TEXT_CANDIDATES (length only, NO text):\n");
            for (String s : f.longTexts) out.append(s).append('\n');
            out.append("NO_CHAT_TEXT_SAVED_OR_EXPORTED\n");
            String report = out.toString();
            SharedPreferences.Editor editor = prefs.edit().putString("snapshot", report);
            if (mode == 1) editor.putString("send_snapshot", report);
            else if (mode == 2) editor.putString("answer_snapshot", report);
            editor.apply();
        } catch (Exception e) {
            prefs.edit().putString("snapshot", "ERROR=" + e.getClass().getSimpleName()).apply();
        } finally {
            if (root != null) root.recycle();
        }
    }

    private static String shortClass(AccessibilityNodeInfo n) {
        CharSequence c = n.getClassName();
        if (c == null) return "unknown";
        String s = c.toString();
        int pos = s.lastIndexOf('.');
        return pos >= 0 ? s.substring(pos + 1) : s;
    }

    private static String safeId(AccessibilityNodeInfo n) {
        // Resource entry only. No raw text, package contents, or user data.
        String v = n.getViewIdResourceName();
        if (v == null) return "-";
        int ix = v.lastIndexOf('/');
        v = ix >= 0 ? v.substring(ix + 1) : v;
        return v.replaceAll("[^a-zA-Z0-9_]", "").substring(0, Math.min(48, v.replaceAll("[^a-zA-Z0-9_]", "").length()));
    }

    private static String bounds(AccessibilityNodeInfo n) {
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        return r.left + "," + r.top + "," + r.right + "," + r.bottom;
    }

    private static String labelKind(AccessibilityNodeInfo n) {
        CharSequence text = n.getText();
        CharSequence desc = n.getContentDescription();
        String s = ((text == null ? "" : text.toString().trim()) + " " +
                (desc == null ? "" : desc.toString().trim())).trim().toLowerCase(Locale.ROOT);
        if (s.equals("发送") || s.equals("发送消息") || s.equals("send")
                || s.equals("send message") || s.equals("提交")) return "send";
        if (s.equals("分享") || s.equals("share")) return "share";
        if (s.equals("复制") || s.equals("copy")) return "copy";
        if (s.equals("停止") || s.equals("stop")) return "stop";
        return "unlabeled_or_other";
    }

    private static void traverse(AccessibilityNodeInfo n, Finding f, int depth, String path) {
        if (n == null || f.nodes >= MAX_NODES || depth >= 18) { f.truncated = true; return; }
        try {
            f.nodes++;
            String cls = shortClass(n);
            if (cls.contains("EditText")) f.editable++;
            if (cls.contains("Button")) f.buttonCount++;
            if (n.isClickable()) f.clickable++;
            CharSequence txt = n.getText();
            int len = txt == null ? 0 : txt.length();
            if (len > 0) f.textNodes++;
            f.maxTextLength = Math.max(f.maxTextLength, len);

            String id = safeId(n);
            String kind = labelKind(n);
            // Keep a small sample of clickable elements, including icon-only buttons.
            boolean candidate = n.isClickable() || cls.contains("Button") ||
                kind.equals("send") || kind.equals("share") || kind.equals("copy");
            if (candidate && f.controls.size() < 32) {
                f.controls.add("path=" + path + " class=" + cls + " id=" + id +
                    " rect=" + bounds(n) + " click=" + n.isClickable() +
                    " enabled=" + n.isEnabled() + " label_kind=" + kind);
            }
            if (len >= 24 && f.longTexts.size() < 18) {
                f.longTexts.add("path=" + path + " class=" + cls +
                    " rect=" + bounds(n) + " text_length=" + len +
                    " child_count=" + n.getChildCount() + " click=" + n.isClickable());
            }
            for (int i = 0, count = Math.min(n.getChildCount(), 100); i < count; i++) {
                if (f.nodes >= MAX_NODES) { f.truncated = true; break; }
                AccessibilityNodeInfo child = n.getChild(i);
                if (child != null) {
                    try { traverse(child, f, depth + 1, path + "." + i); }
                    finally { child.recycle(); }
                }
            }
        } catch (Exception e) { f.errors++; }
    }

    @Override public void onInterrupt() { /* No interaction to interrupt. */ }
}
