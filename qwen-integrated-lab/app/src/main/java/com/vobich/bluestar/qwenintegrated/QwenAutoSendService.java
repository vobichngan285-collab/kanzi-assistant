package com.vobich.bluestar.qwenintegrated;

import android.accessibilityservice.AccessibilityService;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.SystemClock;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import java.io.File;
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
    private final QwenWindowLocator windowLocator=new QwenWindowLocator();
    private AccessibilityNodeInfo locateQwenWindow(){return windowLocator.locate(this);}
    private final Runnable answerPoll=new Runnable(){
        @Override public void run(){
            SharedPreferences prefs=getSharedPreferences("probe",MODE_PRIVATE);
            if(System.currentTimeMillis()>prefs.getLong("observe_until_wall",0L))return;
            AccessibilityNodeInfo window=null;
            try{
                window=locateQwenWindow();
                if(!prefs.getBoolean("voice_enabled",true) && incrementalSpeech!=null)incrementalSpeech.stop();
                if(window!=null && window.getPackageName()!=null && TARGET.contentEquals(window.getPackageName())){
                    String candidate=QwenAnswerObserver.sample(window,prefs);
                    if(incrementalSpeech!=null)incrementalSpeech.onCandidate(candidate);
                }
            }catch(Exception e){prefs.edit().putString("answer_observer_status","OBSERVE_EXCEPTION_"+e.getClass().getSimpleName()).apply();}
            finally{if(window!=null)window.recycle();}
            answerHandler.postDelayed(this,350L);
        }
    };

    // Bounded polling for user-authorized photo shares: inactive mini-windows
    // may not generate accessibility events. Never grant a new permit or retry a click.
    private long polledPermit;
    private String previousComposer="";
    private final Runnable sendWindowPoll=new Runnable(){
        @Override public void run(){
            if(quickInstance!=QwenAutoSendService.this)return;
            SharedPreferences p=getSharedPreferences("probe",MODE_PRIVATE);
            long permit=p.getLong("click_expires_wall",0L);
            if(permit!=polledPermit)return;
            if(!p.getBoolean("click_pending",false)){
                QuickTrace.add(QwenAutoSendService.this,"WINDOW_SEND_END "+p.getString("click_status","UNKNOWN"));return;
            }
            long now=System.currentTimeMillis();
            if(permit<=now||permit-now>CLICK_TTL_MS){
                p.edit().putBoolean("click_pending",false).putString("click_status","EXPIRED_WINDOW_NO_CLICK").commit();
                QuickTrace.add(QwenAutoSendService.this,"WINDOW_SEND_EXPIRED_NO_CLICK");return;
            }
            AccessibilityNodeInfo root=null;
            try{
                root=locateQwenWindow();
                if(root!=null){
                    logWindowComposer(root);
                    maybeClickOnce(p,root);
                }
            }catch(Exception e){QuickTrace.add(QwenAutoSendService.this,"WINDOW_SEND_ERROR_"+e.getClass().getSimpleName());}
            finally{if(root!=null)root.recycle();}
            if(p.getBoolean("click_pending",false))answerHandler.postDelayed(this,500L);
            else QuickTrace.add(QwenAutoSendService.this,"WINDOW_SEND_END "+p.getString("click_status","UNKNOWN"));
        }
    };
    private void logWindowComposer(AccessibilityNodeInfo root){
        SendCandidates c=new SendCandidates();
        try{
            findSafeSend(root,"0",c,0);
            Rect b=new Rect();if(c.send!=null)c.send.getBoundsInScreen(b);
            String state="photo="+c.photoCount+" edit="+c.editCount+" send="+c.sendCount
                +" same="+inSameComposer(c)+" errors="+c.errors+" nodes="+c.visited
                +" send_size="+b.width()+"x"+b.height()+" photoPath="+c.photoPath
                +" editPath="+c.editPath+" sendPath="+c.sendPath;
            if(!state.equals(previousComposer)){previousComposer=state;QuickTrace.add(this,"WINDOW_COMPOSER "+state);}
        }finally{if(c.send!=null)c.send.recycle();}
    }
    static void onPhotoShareLaunched(android.content.Context context){
        QwenAutoSendService s=quickInstance;
        if(s==null){QuickTrace.add(context,"A11Y_SHARE_SERVICE_MISSING");return;}
        s.answerHandler.removeCallbacks(s.sendWindowPoll);
        s.polledPermit=s.getSharedPreferences("probe",MODE_PRIVATE).getLong("click_expires_wall",0L);
        s.previousComposer="";
        QuickTrace.add(s,"WINDOW_SEND_POLL_START");
        s.answerHandler.postDelayed(s.sendWindowPoll,500L);
    }
    private static QwenAutoSendService quickInstance;
    private android.widget.Button quickButton;
    private boolean quickBusy;
    private final java.util.concurrent.ExecutorService quickWorker=java.util.concurrent.Executors.newSingleThreadExecutor();
    static void refreshQuickOverlay(){
        QwenAutoSendService s=quickInstance;
        if(s!=null)s.answerHandler.post(()->s.updateQuickOverlay());
    }
    @Override protected void onServiceConnected(){
        super.onServiceConnected();quickInstance=this;QuickTrace.add(this,"A11Y_SERVICE_CONNECTED");updateQuickOverlay();
    }
    private void updateQuickOverlay(){
        if(quickInstance!=this)return;
        if(QuickCameraService.ready==null||quickBusy){removeQuickOverlay();return;}
        if(quickButton!=null)return;
        try{
            android.widget.Button b=new android.widget.Button(this);
            b.setText("拍照");b.setContentDescription("蓝星快捷拍照");b.setAllCaps(false);
            b.setTextSize(16);b.setMinWidth(0);b.setMinimumWidth(0);
            b.setPadding(8,4,8,4);
            int dp=(int)(56*getResources().getDisplayMetrics().density);
            android.view.WindowManager.LayoutParams lp=new android.view.WindowManager.LayoutParams(dp,dp,
                android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                android.graphics.PixelFormat.TRANSLUCENT);
            lp.gravity=android.view.Gravity.TOP|android.view.Gravity.END;
            lp.y=(int)(120*getResources().getDisplayMetrics().density);
            b.setOnClickListener(v->beginQuickCapture());
            getSystemService(android.view.WindowManager.class).addView(b,lp);quickButton=b;
            QuickTrace.add(this,"OVERLAY_READY");
        }catch(Exception e){quickStatus("OVERLAY_FAILED_"+e.getClass().getSimpleName());}
    }
    private void removeQuickOverlay(){
        if(quickButton==null)return;
        try{getSystemService(android.view.WindowManager.class).removeViewImmediate(quickButton);}catch(Exception ignored){}
        quickButton=null;
    }
    private void quickStatus(String status){
        getSharedPreferences("probe",MODE_PRIVATE).edit().putString("quick_status",status).apply();
        QuickTrace.add(this,"QUICK "+status);
    }
    private boolean quickQwenReady(boolean checkDraft){
        android.app.KeyguardManager km=getSystemService(android.app.KeyguardManager.class);
        if(km!=null&&km.isKeyguardLocked())return false;
        AccessibilityNodeInfo root=locateQwenWindow();
        if(root==null)return false;
        try{
            if(root.getPackageName()==null||!TARGET.contentEquals(root.getPackageName()))return false;
            if(!checkDraft)return true;
            SendCandidates c=new SendCandidates();
            try{findSafeSend(root,"0",c,0);return c.photoCount==0&&c.errors==0&&c.visited<400;}
            finally{if(c.send!=null)c.send.recycle();}
        }finally{root.recycle();}
    }
    private void quickDone(String status,boolean error){
        quickStatus(status);quickBusy=false;updateQuickOverlay();
        if(error)android.widget.Toast.makeText(this,"蓝星快捷拍照："+status,android.widget.Toast.LENGTH_LONG).show();
    }
    static final String QUICK_CAPTURE_TOKEN="com.vobich.bluestar.qwenintegrated.QUICK_CAPTURE_TOKEN";
    private File quickHandoffPhoto;
    private String quickHandoffToken;
    private long quickHandoffDeadline;
    private boolean quickCaptureStarted;
    private void clearQuickTicket(boolean delete){
        File file=quickHandoffPhoto;
        quickHandoffPhoto=null;quickHandoffToken=null;quickHandoffDeadline=0;quickCaptureStarted=false;
        if(delete&&file!=null)file.delete();
    }
    private void beginQuickCapture(){
        if(quickBusy||QuickCameraService.ready==null)return;
        SharedPreferences p=getSharedPreferences("probe",MODE_PRIVATE);
        if(p.getBoolean("click_pending",false)&&System.currentTimeMillis()<p.getLong("click_expires_wall",0L)){
            android.widget.Toast.makeText(this,"上一张图片尚未发送，请稍后重试",android.widget.Toast.LENGTH_SHORT).show();return;
        }
        quickBusy=true;quickStatus("USER_CLICK");
        // Nonfocusable overlay normally leaves Qwen as the active root. Request
        // our existing foreground Activity directly within this user click.
        boolean qwenReady=quickQwenReady(true);
        removeQuickOverlay();
        if(qwenReady){requestForegroundCapture();return;}
        // Only if the overlay temporarily obscured the root, recheck once.
        answerHandler.postDelayed(()->{
            if(quickInstance!=this||QuickCameraService.ready==null){quickDone("CAMERA_NOT_READY",true);return;}
            if(!quickQwenReady(true)){quickDone("请在千问前台且没有待发送图片时拍照",true);return;}
            requestForegroundCapture();
        },250L);
    }
    private void requestForegroundCapture(){
        if(quickInstance!=this||QuickCameraService.ready==null){quickDone("CAMERA_NOT_READY",true);return;}
        quickStatus("QWEN_FOREGROUND_CHECK_OK");
        clearQuickTicket(true);
        final String token=java.util.UUID.randomUUID().toString();
        quickHandoffToken=token;
        quickHandoffDeadline=SystemClock.elapsedRealtime()+8000L;
        try{
            // Existing LabActivity, same task, no new entry point or camera UI.
            android.content.Intent i=new android.content.Intent(this,LabActivity.class)
                .putExtra(QUICK_CAPTURE_TOKEN,token)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK|android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP|android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP);
            quickStatus("LAB_FOREGROUND_REQUEST_BEFORE_CAPTURE");
            startActivity(i);
            answerHandler.postDelayed(()->{
                if(token.equals(quickHandoffToken)&&!quickCaptureStarted){
                    clearQuickTicket(true);quickDone("LAB_FOREGROUND_NOT_FOCUSED_NO_CAPTURE",true);
                }
            },8100L);
        }catch(Exception e){clearQuickTicket(true);quickDone("LAB_START_FAILED_"+e.getClass().getSimpleName(),true);}
    }
    static void onQuickLabFocused(LabActivity activity){
        if(!activity.hasWindowFocus()||activity.isFinishing()||activity.isDestroyed())return;
        android.content.Intent i=activity.getIntent();
        if(i==null||!i.hasExtra(QUICK_CAPTURE_TOKEN))return;
        String token=i.getStringExtra(QUICK_CAPTURE_TOKEN);
        i.removeExtra(QUICK_CAPTURE_TOKEN); // cannot replay on resume or recreation
        QwenAutoSendService s=quickInstance;
        if(s==null){QuickTrace.add(activity,"LAB_CAPTURE_REJECT_SERVICE_MISSING");return;}
        s.captureFromForeground(activity,token);
    }
    private boolean ticketValid(LabActivity a,String token){
        android.app.KeyguardManager km=getSystemService(android.app.KeyguardManager.class);
        return token!=null&&token.equals(quickHandoffToken)&&quickBusy&&QuickCameraService.ready!=null
            &&SystemClock.elapsedRealtime()<=quickHandoffDeadline&&a.hasWindowFocus()
            &&!a.isFinishing()&&!a.isDestroyed()&&(km==null||!km.isKeyguardLocked());
    }
    private void failTicket(String token,String reason){
        if(token!=null&&token.equals(quickHandoffToken)){clearQuickTicket(true);quickDone(reason,true);}
    }
    private void captureFromForeground(LabActivity activity,String token){
        if(!ticketValid(activity,token)||quickCaptureStarted){
            QuickTrace.add(this,"LAB_CAPTURE_REJECT_INVALID_TICKET");
            return;
        }
        SharedPreferences p=getSharedPreferences("probe",MODE_PRIVATE);
        if(p.getBoolean("click_pending",false)&&System.currentTimeMillis()<p.getLong("click_expires_wall",0L)){
            failTicket(token,"OTHER_SEND_PENDING");return;
        }
        quickCaptureStarted=true;
        quickHandoffDeadline=SystemClock.elapsedRealtime()+20000L;
        quickStatus("LAB_FOREGROUND_FOCUSED_CAPTURE_BEGIN");
        answerHandler.postDelayed(()->failTicket(token,"LAB_CAPTURE_OR_PREP_TIMEOUT"),20100L);
        QuickCameraService.ready.capture((image,status)->{
            if(image==null){failTicket(token,status);return;}
            if(!ticketValid(activity,token)){image.delete();failTicket(token,"LAB_LOST_FOCUS_AFTER_CAPTURE");return;}
            quickStatus("PHOTO_CAPTURED bytes="+image.length());
            File dir=new File(getCacheDir(),"outgoing");dir.mkdirs();
            File prepared=new File(dir,"quick-prompt-"+System.currentTimeMillis()+".jpg");
            String prompt=p.getString("quick_prompt",LabActivity.DEFAULT_PROMPT);
            quickWorker.execute(()->{
                try{
                    QuickPromptImage.prepare(image,prepared,prompt);
                    answerHandler.post(()->shareQuickPhoto(activity,token,prepared));
                }catch(Exception|OutOfMemoryError e){prepared.delete();answerHandler.post(()->failTicket(token,"PREP_FAILED_"+e.getClass().getSimpleName()));}
                finally{image.delete();}
            });
        });
    }
    private void shareQuickPhoto(LabActivity activity,String token,File photo){
        if(!ticketValid(activity,token)||!quickCaptureStarted){
            photo.delete();failTicket(token,"LAB_LOST_FOCUS_BEFORE_SHARE");return;
        }
        quickHandoffPhoto=photo;
        quickStatus("PHOTO_PREPARED bytes="+photo.length());
        shareFromActivity(activity,token);
    }
    private void shareFromActivity(LabActivity activity,String token){
        if(token==null||!token.equals(quickHandoffToken)){QuickTrace.add(this,"HANDOFF_REJECT_NO_TICKET");return;}
        File photo=quickHandoffPhoto;
        boolean valid=SystemClock.elapsedRealtime()<=quickHandoffDeadline&&quickBusy&&QuickCameraService.ready!=null
            &&activity.hasWindowFocus()&&photo!=null&&photo.isFile()&&photo.length()>0;
        android.app.KeyguardManager km=getSystemService(android.app.KeyguardManager.class);
        if(km!=null&&km.isKeyguardLocked())valid=false;
        clearQuickTicket(false); // single-use, consumed before any external action
        if(!valid){if(photo!=null)photo.delete();quickDone("HANDOFF_REJECT_INVALID_TICKET",true);return;}
        SharedPreferences p=getSharedPreferences("probe",MODE_PRIVATE);
        boolean armed=false;
        try{
            android.net.Uri uri=androidx.core.content.FileProvider.getUriForFile(activity,getPackageName()+".files",photo);
            // Match the working LabActivity album route: activity context, ACTION_SEND,
            // exact target package, EXTRA_STREAM + ClipData, read grant, NO NEW_TASK.
            android.content.Intent i=new android.content.Intent(android.content.Intent.ACTION_SEND).setPackage(TARGET).setType("image/jpeg");
            i.putExtra(android.content.Intent.EXTRA_STREAM,uri);
            i.setClipData(android.content.ClipData.newRawUri("image",uri));
            i.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
            android.content.pm.ResolveInfo target=activity.getPackageManager().resolveActivity(i,android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
            if(target==null||target.activityInfo==null||!TARGET.equals(target.activityInfo.packageName))throw new IllegalStateException("NO_SHARE_TARGET");
            quickStatus("HANDOFF_RESOLVED class="+target.activityInfo.name+" bytes="+photo.length()+" flags="+i.getFlags());
            // Verify no other fresh authorization is in flight, even if the user switched UI during preparation.
            if(p.getBoolean("click_pending",false)&&System.currentTimeMillis()<p.getLong("click_expires_wall",0L))
                throw new IllegalStateException("OTHER_SEND_PENDING");
            answerHandler.removeCallbacks(answerPoll);
            if(incrementalSpeech!=null){incrementalSpeech.shutdown();incrementalSpeech=null;}
            final long permit=System.currentTimeMillis()+CLICK_TTL_MS;
            boolean ok=p.edit().remove("answer_candidate").remove("answer_trace").remove("answer_change_count").remove("observe_until_wall")
                .putString("answer_observer_status","WAITING_AUTO_SEND").putString("speech_status","WAITING_AUTO_SEND")
                .putInt("speech_chunks",0).putInt("speech_queued_chars",0).putInt("speech_rewrite_pauses",0).putLong("speech_first_start_ms",-1L)
                .putBoolean("click_pending",true).putLong("click_expires_wall",permit)
                .putString("click_status","PHOTO_SHARE_ARMED_WAITING_FOR_QWEN").commit();
            if(!ok)throw new IllegalStateException("ARM_FAILED");
            armed=true;
            quickStatus("HANDOFF_ACTIVITY_SHARE_ARMED");
            activity.startActivity(i);
            quickStatus("HANDOFF_ACTIVITY_SHARE_REQUESTED");
            onPhotoShareLaunched(activity);
            // Read-only monitor; do not alter the validated semantic click or retry it.
            monitorQuickSend(permit,"",0);
        }catch(Exception e){
            if(armed)p.edit().putBoolean("click_pending",false).putString("click_status","ABORTED_QUICK_HANDOFF").apply();
            photo.delete();quickDone("HANDOFF_FAILED_"+e.getClass().getSimpleName(),true);
        }
    }
    private void monitorQuickSend(long permit,String previous,int sample){
        answerHandler.postDelayed(()->{
            if(quickInstance!=this)return;
            SharedPreferences p=getSharedPreferences("probe",MODE_PRIVATE);
            if(p.getLong("click_expires_wall",0L)!=permit){quickDone("HANDOFF_SUPERSEDED",false);return;}
            String status=p.getString("click_status","UNKNOWN");
            String rootPkg="none";String composer="";
            AccessibilityNodeInfo root=locateQwenWindow();
            if(root!=null)try{
                CharSequence pkg=root.getPackageName();
                rootPkg=pkg==null?"none":TARGET.contentEquals(pkg)?"QWEN":getPackageName().contentEquals(pkg)?"BLUESTAR":"OTHER";
                if("QWEN".equals(rootPkg)){
                    SendCandidates c=new SendCandidates();
                    try{findSafeSend(root,"0",c,0);composer=" photo="+c.photoCount+" edit="+c.editCount+" send="+c.sendCount+" nodes="+c.visited+" errors="+c.errors;}
                    finally{if(c.send!=null)c.send.recycle();}
                }
            }catch(Exception e){composer=" root_error="+e.getClass().getSimpleName();}
            finally{root.recycle();}
            String state="root="+rootPkg+composer+" click="+status;
            if(!state.equals(previous)||sample%8==0)QuickTrace.add(this,"HANDOFF_OBSERVE "+state);
            if(!p.getBoolean("click_pending",false)){
                quickDone("HANDOFF_RESULT "+status,!status.startsWith("ACTION_CLICK_ACCEPTED"));return;
            }
            if(System.currentTimeMillis()>=permit||sample>=44){
                p.edit().putBoolean("click_pending",false).putString("click_status","EXPIRED_QUICK_HANDOFF_NO_CLICK").commit();
                quickDone("HANDOFF_TIMEOUT_NO_CONFIRMED_COMPOSER",true);return;
            }
            monitorQuickSend(permit,state,sample+1);
        },500L);
    }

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
        // The send button can move among siblings as Qwen adds composer controls.
        // Keep the unique visible photo, editor and semantic send checks, and
        // require the send node to be a direct child of the same action row.
        String actionRow = parent + ".1.1.";
        return c.editPath.equals(parent + ".1.0.0")
                && c.sendPath.startsWith(actionRow)
                && c.sendPath.substring(actionRow.length()).matches("[0-9]+");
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
            root = locateQwenWindow();
            if (root == null || root.getPackageName() == null
                    || !TARGET.contentEquals(root.getPackageName())) return;
            if(prefs.getBoolean("click_pending",false))logWindowComposer(root);
            maybeClickOnce(prefs, root);
            if (!prefs.getBoolean("armed", false) || !shouldSample) return;
            Finding f = new Finding();
            traverse(root, f, 0, "0");
            StringBuilder out = new StringBuilder();
            out.append("version=integrated-0.1.8\n");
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
        QuickTrace.add(this,"A11Y_SERVICE_INTERRUPT");
        answerHandler.removeCallbacks(sendWindowPoll);
        answerHandler.removeCallbacks(answerPoll);
        if(incrementalSpeech!=null)incrementalSpeech.stop();
    }
    @Override public boolean onUnbind(android.content.Intent intent){
        QuickTrace.add(this,"A11Y_SERVICE_UNBOUND");
        answerHandler.removeCallbacks(sendWindowPoll);
        return super.onUnbind(intent);
    }
    @Override public void onDestroy(){
        QuickTrace.add(this,"A11Y_SERVICE_DESTROYED");
        answerHandler.removeCallbacks(sendWindowPoll);
        if(quickInstance==this){clearQuickTicket(true);quickInstance=null;removeQuickOverlay();stopService(new android.content.Intent(this,QuickCameraService.class));}
        quickWorker.shutdownNow();
        answerHandler.removeCallbacks(answerPoll);
        if(incrementalSpeech!=null)incrementalSpeech.shutdown();
        super.onDestroy();
    }
}
