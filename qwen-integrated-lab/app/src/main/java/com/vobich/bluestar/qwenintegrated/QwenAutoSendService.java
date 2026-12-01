package com.vobich.bluestar.qwenintegrated;

import android.accessibilityservice.AccessibilityService;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.SystemClock;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Qwen accessibility probe: user-authorized one-time send; never stores chat text. */
public final class QwenAutoSendService extends AccessibilityService {
    private static final String TARGET = "com.aliyun.tongyi";
    private static final long SAMPLE_EVERY_MS = 900;
    private static final int MAX_NODES = 400;
    private final Handler answerHandler=new Handler(Looper.getMainLooper());
    private IncrementalSpeechController incrementalSpeech;
    private long lastSample;
    private final Runnable returnProbe=new Runnable(){
        @Override public void run(){
            HiddenWindowProbe.returnToBlueStar(QwenAutoSendService.this,
               getSharedPreferences("probe",MODE_PRIVATE));
        }
    };
    private final Runnable answerPoll=new Runnable(){
        @Override public void run(){
            SharedPreferences prefs=getSharedPreferences("probe",MODE_PRIVATE);
            if(System.currentTimeMillis()>prefs.getLong("observe_until_wall",0L))return;
            AccessibilityNodeInfo window=null;
            try{
                boolean probe=prefs.getBoolean("hidden_probe_requested",false)
                  &&System.currentTimeMillis()<prefs.getLong("hidden_probe_until_wall",0L);
                window=probe?HiddenWindowProbe.qwenWindow(QwenAutoSendService.this,prefs):getRootInActiveWindow();
                if(!prefs.getBoolean("voice_enabled",true) && incrementalSpeech!=null)incrementalSpeech.stop();
                if(window!=null && window.getPackageName()!=null && TARGET.contentEquals(window.getPackageName())){
                    int before=prefs.getInt("answer_change_count",0);
                    String candidate=QwenAnswerObserver.sample(window,prefs);
                    if(incrementalSpeech!=null)incrementalSpeech.onCandidate(candidate);
                    if(probe && prefs.getBoolean("hidden_probe_bluestar_foreground",false)
                       &&prefs.getInt("answer_change_count",0)>before)
                        prefs.edit().putInt("hidden_probe_answer_changes_after_return",
                          prefs.getInt("hidden_probe_answer_changes_after_return",0)+1).apply();
                }
            }catch(Exception e){prefs.edit().putString("answer_observer_status","OBSERVE_EXCEPTION_"+e.getClass().getSimpleName()).apply();}
            finally{if(window!=null)window.recycle();}
            answerHandler.postDelayed(this,350L);
        }
    };
    private int serial;

    private static final class Finding {
        int nodes, clickable, textNodes, maxTextLength, errors, editable, buttonCount;
        boolean truncated;
        final List<String> controls = new ArrayList<>();
        final List<String> longTexts = new ArrayList<>();
    }


    private static final long CLICK_TTL_MS = 20000L;

    private static final class SendCandidates {
        AccessibilityNodeInfo send;
        String sendPath = "-", photoPath = "-", editPath = "-";
        int sendCount, photoCount, editCount, errors, visited;
    }

    // Avoid reading or retaining user chat text; the only accepted label is
    // an exact sender control name.
    private static boolean isSendLabel(AccessibilityNodeInfo node) {
        CharSequence text = node.getText();
        CharSequence description = node.getContentDescription();
        String value = ((text == null ? "" : text.toString().trim()) + " "
                + (description == null ? "" : description.toString().trim())).trim()
                .toLowerCase(Locale.ROOT);
        return "发送".equals(value) || "发送消息".equals(value)
                || "send".equals(value) || "send message".equals(value);
    }

    // Identify the composer by its descendants, not by its dynamic sibling
    // index (.12 in older Qwen chats, .13 in the user's latest real log).
    // Expected internal hierarchy is validated separately for fail-closed safety.
    private void findSafeSend(AccessibilityNodeInfo node, String path,
                              SendCandidates result, int depth) {
        if (node == null || depth > 19 || result.visited >= 400) return;
        result.visited++;
        try {
            if ("iv_photo".equals(safeId(node)) && node.isVisibleToUser()) {
                result.photoCount++;
                result.photoPath = path;
            }
            if ("EditText".equals(shortClass(node)) && node.isVisibleToUser()) {
                result.editCount++;
                result.editPath = path;
            }
            if (isSendLabel(node) && "FrameLayout".equals(shortClass(node))
                    && node.isEnabled() && node.isClickable() && node.isVisibleToUser()) {
                result.sendCount++;
                result.sendPath = path;
                if (result.send == null) result.send = AccessibilityNodeInfo.obtain(node);
            }
            for (int i = 0, count = Math.min(node.getChildCount(), 80); i < count
                    && result.visited < 400; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    try { findSafeSend(child, path + "." + i, result, depth + 1); }
                    finally { child.recycle(); }
                }
            }
        } catch (Exception e) { result.errors++; }
    }

    private static boolean inSameComposer(SendCandidates c) {
        if (c.photoCount != 1 || c.editCount != 1 || c.sendCount != 1) return false;
        final String photoSuffix = ".0.0.0.0";
        if (!c.photoPath.endsWith(photoSuffix)) return false;
        String parent = c.photoPath.substring(0, c.photoPath.length() - photoSuffix.length());
        // Both screenshots show identical inner layout. Only the outer sibling
        // index changes as conversation content grows.
        return c.editPath.equals(parent + ".1.0.0")
                && c.sendPath.equals(parent + ".1.1.1");
    }

    /**
     * The user presses a dedicated consent button in the probe, not inside Qwen.
     * Consume the single-use permit BEFORE attempting a click. No retries.
     */
    private void maybeClickOnce(SharedPreferences prefs, AccessibilityNodeInfo root) {
        if (!prefs.getBoolean("click_pending", false)) return;
        long expires = prefs.getLong("click_expires_wall", 0L);
        long now = System.currentTimeMillis();
        if (expires <= now || expires - now > CLICK_TTL_MS) {
            prefs.edit().putBoolean("click_pending", false)
                .putString("click_status", "EXPIRED_OR_INVALID: no click").commit();
            return;
        }
        SendCandidates c = new SendCandidates();
        try {
            findSafeSend(root, "0", c, 0);
            if (!inSameComposer(c) || c.errors != 0) {
                // Never click if the expected photo composer is not independently verified.
                prefs.edit().putString("click_status", "WAITING_FOR_EXPECTED_COMPOSER"
                    + " send=" + c.sendCount + " photo=" + c.photoCount
                    + " edit=" + c.editCount + " errors=" + c.errors
                    + " photoPath=" + c.photoPath + " sendPath=" + c.sendPath
                    + " editPath=" + c.editPath).apply();
                return;
            }
            // Android AccessibilityNodeInfo performs a semantic click on the remote
            // node; its bounding rectangle is NOT a touch coordinate. The vivo/Qwen
            // accessibility subtree has offset coordinates (observed x=2323..2450
            // on a 1260px display). Do not reject a valid node for that reason.
            // Still require positive-size bounds and the exact user-visible
            // send/photo/edit structure before using ACTION_CLICK.
            Rect sendBounds = new Rect();
            c.send.getBoundsInScreen(sendBounds);
            boolean hasGeometry = sendBounds.width() > 20 && sendBounds.height() > 20;
            if (!hasGeometry) {
                prefs.edit().putBoolean("click_pending", false)
                    .putString("click_status", "ABORTED_EMPTY_SEND_BOUNDS_NO_CLICK").commit();
                return;
            }
            boolean consumed = prefs.edit().putBoolean("click_pending", false)
                .putString("click_status", "CLICK_ATTEMPT_STARTED_SEND_NODE"
                    + " bounds=" + sendBounds.flattenToString()
                    + " photo=" + c.photoCount + " edit=" + c.editCount
                    + " sendPath=" + c.sendPath).commit();
            if (!consumed) return;
            boolean accepted = c.send.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            prefs.edit().putString("click_status",
                (accepted ? "ACTION_CLICK_ACCEPTED_VERIFY_QWEN" : "ACTION_CLICK_REJECTED_NO_RETRY")
                + " bounds=" + sendBounds.flattenToString()
                + " photo=" + c.photoCount + " edit=" + c.editCount
                + " sendPath=" + c.sendPath).apply();
            if(accepted){
                prefs.edit().putLong("observe_start_elapsed",SystemClock.elapsedRealtime())
                    .putLong("observe_until_wall",System.currentTimeMillis()+90000L)
                    .putString("answer_observer_status","MONITORING_QWEN_90_SECONDS").apply();
                if(incrementalSpeech!=null)incrementalSpeech.shutdown();
                incrementalSpeech=prefs.getBoolean("voice_enabled",true)
                    ?new IncrementalSpeechController(this,prefs):null;
                answerHandler.removeCallbacks(answerPoll);
                answerHandler.postDelayed(answerPoll,350L);
                if(prefs.getBoolean("hidden_probe_requested",false)){
                    prefs.edit().putLong("hidden_probe_until_wall",System.currentTimeMillis()+30000L)
                       .putString("hidden_probe_status","RETURN_SCHEDULED_AFTER_SEND").commit();
                    answerHandler.removeCallbacks(returnProbe);
                    answerHandler.postDelayed(returnProbe,1500L);
                }
            }
        } catch (Exception e) {
            prefs.edit().putBoolean("click_pending", false)
                .putString("click_status", "ABORTED_EXCEPTION_" + e.getClass().getSimpleName()).commit();
        } finally {
            if (c.send != null) c.send.recycle();
        }
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || event.getPackageName() == null
                || !TARGET.contentEquals(event.getPackageName())) return;
        SharedPreferences prefs = getSharedPreferences("probe", MODE_PRIVATE);
        if (!prefs.getBoolean("armed", false)
                && !prefs.getBoolean("click_pending", false)) return;
        // Sampling can be throttled, but user-authorized one-time clicks should
        // be checked on every incoming Qwen event (20s permit already enforced).
        long elapsed = SystemClock.elapsedRealtime();
        boolean shouldSample = elapsed - lastSample >= SAMPLE_EVERY_MS;
        if (shouldSample) lastSample = elapsed;
        int mode = prefs.getInt("mode", 0);
        AccessibilityNodeInfo root = null;
        try {
            root = getRootInActiveWindow();
            if (root == null || root.getPackageName() == null
                    || !TARGET.contentEquals(root.getPackageName())) return;
            maybeClickOnce(prefs, root);
            if (!prefs.getBoolean("armed", false) || !shouldSample) return;
            Finding f = new Finding();
            traverse(root, f, 0, "0");
            StringBuilder out = new StringBuilder();
            out.append("version=integrated-0.1.3\n");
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

    @Override public void onInterrupt() {
        answerHandler.removeCallbacks(returnProbe);
        answerHandler.removeCallbacks(answerPoll);
        if(incrementalSpeech!=null)incrementalSpeech.stop();
    }
    @Override public void onDestroy(){
        answerHandler.removeCallbacks(returnProbe);
        answerHandler.removeCallbacks(answerPoll);
        if(incrementalSpeech!=null)incrementalSpeech.shutdown();
        super.onDestroy();
    }
}
