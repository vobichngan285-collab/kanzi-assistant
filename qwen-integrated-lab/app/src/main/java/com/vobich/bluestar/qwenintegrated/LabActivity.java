package com.vobich.bluestar.qwenintegrated;

import android.app.Activity;
import android.app.AlertDialog;
import android.webkit.*;
import android.os.Handler;
import android.os.Looper;
import org.json.*;
import android.os.Bundle;
import android.os.Build;
import android.os.SystemClock;
import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.provider.MediaStore;
import android.speech.tts.*;
import android.view.View;
import android.widget.*;
import androidx.core.content.FileProvider;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class LabActivity extends Activity {
    static final int PICK=101, CAMERA=102, EXPORT=103, SHARE_RESULT=104, CAMERA_PROMPT=105, SEARCH_TEST=106, WEB_SEARCH_TEST=107, PICK_PROMPT=108, PICK_MULTI=109, MULTI_RESULT=110;
    static final String DEFAULT_PKG="com.aliyun.tongyi";
    static final String DEFAULT_PROMPT="请准确识别图片中的全部可见文字，按自然阅读顺序原样输出，不要解释、总结、补写或添加标题。";
    final StringBuilder history=new StringBuilder();
    EditText target,prompt,result;
    TextView photoStatus,logView,answerObserverView,answerCandidateView,hiddenProbeView;
    File photo,cameraFile;
    String mime="image/jpeg";
    TextToSpeech tts;
    boolean ttsReady=false;
    long sentAt=0, receivedAt=0;
    int trial=0;
    boolean active=false;
    WebView shareWeb;
    LinearLayout mainRoot;
    boolean preparingPromptImage=false;
    long cameraSendDeadline=0;
    boolean pendingMultiple=false;
    android.view.accessibility.AccessibilityManager a11yManager;
    android.view.accessibility.AccessibilityManager.TouchExplorationStateChangeListener touchListener;
    TextView webStatus;
    EditText shareLink;
    final Handler webHandler=new Handler(Looper.getMainLooper());
    int webGeneration=0, pollCount=0, stableCount=0;
    long webStart=0, inboundAt=0;
    String lastCandidate="", pageText="";
    JSONArray pageCandidates=new JSONArray();
    boolean webDelivered=false, webFailed=false;
    String lastEvidence="";
    String expectedSharePath="";
    boolean pageStartedForLoad=false, pageFinishedForLoad=false;
    long firstExactAt=0;
    boolean httpRunning=false;
    TextView httpStatus;
    String httpText="";
    int httpGeneration=0;
    final java.util.concurrent.ExecutorService httpExecutor=java.util.concurrent.Executors.newSingleThreadExecutor();
    java.util.concurrent.Future<?> httpTask;
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        if(b!=null){
            String p=b.getString("photo"); if(p!=null)photo=new File(p);
            String c=b.getString("camera"); if(c!=null)cameraFile=new File(c);
            mime=b.getString("mime","image/jpeg"); sentAt=b.getLong("sentAt");
            trial=b.getInt("trial");
        }
        try { File h=new File(getFilesDir(),"diagnostics.txt"); if(h.isFile())try(InputStream in=new FileInputStream(h)){history.append(readText(in,512000));} }catch(Exception ignored){}
        ScrollView scroll=new ScrollView(this);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
        int pad=(int)(16*getResources().getDisplayMetrics().density);root.setPadding(pad,pad,pad,pad);
        scroll.addView(root);setContentView(scroll);
        mainRoot=root;
        label(root,"蓝星千问千问后台窗口探测实验 0.1.3");
        label(root,"新实验：拍照确认后，自动传图、发送并在千问生成回答时尝试朗读新增句子。默认启用朗读，可手动停止；原来成功的拍照发送逻辑不变。");
        button(root,"拍照识别（原成功模式）",()->{
            sendPrefs().edit().putBoolean("hidden_probe_requested",false).commit();cameraPrompt();
        });
        button(root,"实验：拍照后返回蓝星并探测千问窗口",()->{
            sendPrefs().edit().putBoolean("hidden_probe_requested",true)
                .putBoolean("hidden_probe_return_launched",false)
                .putBoolean("hidden_probe_bluestar_foreground",false)
                .putInt("hidden_probe_qwen_seen_after_return",0)
                .putInt("hidden_probe_answer_changes_after_return",0)
                .remove("hidden_probe_trace")
                .putString("hidden_probe_status","USER_ARMED").commit();
            log("HIDDEN_PROBE_USER_ARMED");
            cameraPrompt();
        });
        button(root,"刷新后台窗口探测状态",()->refreshHiddenProbe());
        button(root,"停止后台窗口探测",()->{
            sendPrefs().edit().putBoolean("hidden_probe_requested",false)
              .putLong("hidden_probe_until_wall",0L)
              .putString("hidden_probe_status","STOPPED_BY_USER").commit();
            refreshHiddenProbe();
        });
        button(root,"打开系统无障碍设置（启用整合实验服务）",()->startActivity(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        button(root,"刷新自动发送与回答观察",()->{logAutoSendState();refreshAnswerObserver();});
        button(root,"停止本次自动朗读",()->{
            sendPrefs().edit().putBoolean("voice_enabled",false).commit();
            log("VOICE_USER_STOP requested=true");
            refreshAnswerObserver();
        });
        button(root,"下次拍照恢复自动朗读",()->{
            sendPrefs().edit().putBoolean("voice_enabled",true).commit();
            log("VOICE_USER_ENABLE next_photo=true");
            refreshAnswerObserver();
        });
        button(root,"清空回答观察记录",()->{
            sendPrefs().edit().remove("answer_candidate").remove("answer_trace")
                .remove("answer_change_count").remove("answer_observer_status")
                .remove("observe_until_wall").apply();
            refreshAnswerObserver();
        });
        button(root,"相册识别",()->pickPrompt());
        button(root,"新实验：双图指令识别",()->pickMultiplePrompt());
        button(root,"重试读取分享回复",()->loadSharedPage(shareLink.getText().toString()));
        button(root,"停止朗读",()->{if(tts!=null)tts.stop();log("TTS_STOP");});
        button(root,"导出诊断日志",()->export());
        button(root,"清空诊断日志",()->{history.setLength(0);log("LOG_RESET");});
        webStatus=label(root,"网页回传：等待分享链接");
        shareLink=new EditText(this);shareLink.setSingleLine(true);shareLink.setHint("也可手动粘贴千问公开分享链接");root.addView(shareLink);
        httpStatus=label(root,"HTTPS 对照：等待测试");
        shareWeb=new WebView(this);
        shareWeb.setVisibility(View.GONE);
        root.addView(shareWeb,new LinearLayout.LayoutParams(-1,(int)(560*getResources().getDisplayMetrics().density)));
        configureWeb();
        label(root,"目标应用包名");
        target=new EditText(this);target.setSingleLine(true);target.setText(DEFAULT_PKG);root.addView(target);
        photoStatus=label(root,"尚未选择图片");refreshPhoto();
        label(root,"预设提示词");
        prompt=new EditText(this);prompt.setText(getPreferences(0).getString("prompt",DEFAULT_PROMPT));prompt.setMinLines(2);root.addView(prompt);
        label(root,"识别结果");
        result=new EditText(this);result.setMinLines(4);result.setHint("等待文字分享，或长按粘贴");root.addView(result);
        answerObserverView=label(root,"增量文字观察：尚未开始");
        answerObserverView.setTextIsSelectable(true);
        answerCandidateView=label(root,"候选回答：暂无。自动朗读只处理新增完整句子。");
        answerCandidateView.setTextIsSelectable(true);
        hiddenProbeView=label(root,"后台窗口探测：等待操作");
        hiddenProbeView.setTextIsSelectable(true);
        // Restore native selectable log node and scroll geometry from the verified v0.1.7 UI.
        logView=label(root,"");logView.setTextIsSelectable(true);
        log("SESSION sdk="+Build.VERSION.SDK_INT+" model="+Build.MODEL+" version=integrated-0.1.3");
        tts=new TextToSpeech(this,status->{
            ttsReady=status==TextToSpeech.SUCCESS;
            if(ttsReady){int lang=tts.setLanguage(Locale.SIMPLIFIED_CHINESE);log("TTS_INIT lang="+lang);}
            else log("TTS_INIT_FAILED "+status);
            if(ttsReady&&result.length()>0&&receivedAt>0)speak(result.getText().toString());
        });
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener(){
            public void onStart(String id){runOnUiThread(()->log("TTS_ON_START id="+id+" after_receive_ms="+(receivedAt>0?SystemClock.elapsedRealtime()-receivedAt:-1)+" after_link_ms="+(inboundAt>0?SystemClock.elapsedRealtime()-inboundAt:-1)));}
            public void onDone(String id){runOnUiThread(()->log("TTS_ON_DONE id="+id));}
            public void onError(String id){runOnUiThread(()->log("TTS_ON_ERROR id="+id));}
        });
        receive(getIntent(),"onCreate");
        installReaderDiagnostics();
    }
    @Override protected void onNewIntent(Intent i){super.onNewIntent(i);setIntent(i);receive(i,"onNewIntent");}
    @Override protected void onResume(){
        super.onResume();active=true;log("LIFECYCLE RESUME");
        android.content.SharedPreferences p=sendPrefs();
        if(p.getBoolean("hidden_probe_requested",false)
          &&p.getBoolean("hidden_probe_return_launched",false)){
            p.edit().putBoolean("hidden_probe_bluestar_foreground",true).commit();
            log("HIDDEN_PROBE_BLUESTAR_FOREGROUND_RESUMED");
        }
        logAutoSendState();maybeSendCameraPrompt();refreshHiddenProbe();
    }
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(focused)maybeSendCameraPrompt();
        if(focused&&mainRoot!=null){
            final View decor=getWindow().getDecorView();
            decor.postDelayed(()->{if(!isDestroyed()&&hasWindowFocus())logOwnAccessibility("FOCUS_500");},500);
            decor.postDelayed(()->{if(!isDestroyed()&&hasWindowFocus())logOwnAccessibility("FOCUS_1500");},1500);
            decor.postDelayed(()->{if(!isDestroyed()&&hasWindowFocus())logOwnAccessibility("FOCUS_4000");},4000);
        }
    }
    @Override protected void onPause(){active=false;log("LIFECYCLE PAUSE");super.onPause();}
    @Override protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);if(photo!=null)b.putString("photo",photo.getAbsolutePath());if(cameraFile!=null)b.putString("camera",cameraFile.getAbsolutePath());b.putString("mime",mime);b.putLong("sentAt",sentAt);b.putInt("trial",trial);}
    @Override protected void onDestroy(){if(a11yManager!=null&&touchListener!=null)a11yManager.removeTouchExplorationStateChangeListener(touchListener);webGeneration++;webHandler.removeCallbacksAndMessages(null);cancelHttp();httpExecutor.shutdownNow();if(shareWeb!=null){shareWeb.stopLoading();shareWeb.destroy();}if(tts!=null){tts.stop();tts.shutdown();}super.onDestroy();}
    TextView label(LinearLayout root,String s){TextView t=new TextView(this);t.setTextSize(16);t.setText(s);root.addView(t);return t;}
    void button(LinearLayout root,String s,Runnable r){Button b=new Button(this);b.setAllCaps(false);b.setText(s);b.setOnClickListener(v->{try{r.run();}catch(Exception e){log("ERROR "+e.getClass().getSimpleName()+": "+e.getMessage());Toast.makeText(this,"操作失败："+e.getMessage(),Toast.LENGTH_LONG).show();}});root.addView(b);}
    void log(String s){
        String line="wall="+System.currentTimeMillis()+" elapsed="+SystemClock.elapsedRealtime()+" trial="+trial+" since_send_ms="+(sentAt>0?SystemClock.elapsedRealtime()-sentAt:-1)+" "+s+"\n";
        history.append(line);
        if(logView!=null){int start=Math.max(0,history.length()-12000);logView.setText(history.substring(start));}
        try(FileOutputStream out=openFileOutput("diagnostics.txt",MODE_PRIVATE)){out.write((history.toString()+"\\nANSWER_OBSERVER_METADATA_ONLY\\n"
                    +sendPrefs().getString("answer_trace","NO_EVENTS")
                    +"\\nspeech_status="+sendPrefs().getString("speech_status","NOT_STARTED")
                    +"\\nspeech_chunks="+sendPrefs().getInt("speech_chunks",0)
                    +"\\nspeech_queued_chars="+sendPrefs().getInt("speech_queued_chars",0)
                    +"\\nspeech_first_start_ms="+sendPrefs().getLong("speech_first_start_ms",-1L)
                    +"\\nspeech_rewrite_pauses="+sendPrefs().getInt("speech_rewrite_pauses",0)
                    +"\\nobserver_status="+sendPrefs().getString("answer_observer_status","NOT_STARTED")
                    +"\\ncandidate_chars="+sendPrefs().getString("answer_candidate","").length()
                    +"\\nNO_ANSWER_TEXT_IN_EXPORTED_LOG\\n").getBytes(StandardCharsets.UTF_8));}catch(Exception ignored){}
    }

    void installReaderDiagnostics(){
        a11yManager=(android.view.accessibility.AccessibilityManager)getSystemService(ACCESSIBILITY_SERVICE);
        if(a11yManager==null)return;
        touchListener=enabled->runOnUiThread(()->{if(!isDestroyed())log("A11Y_TOUCH_STATE_CHANGED enabled="+enabled+" window_focus="+hasWindowFocus());});
        a11yManager.addTouchExplorationStateChangeListener(touchListener);
        log("A11Y_TOUCH_LISTENER initial="+a11yManager.isTouchExplorationEnabled());
    }

    void logOwnAccessibility(String stage){
        try{
            android.view.accessibility.AccessibilityManager am=(android.view.accessibility.AccessibilityManager)getSystemService(ACCESSIBILITY_SERVICE);
            int spoken=am==null?0:am.getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_SPOKEN).size();
            int enabled=am==null?0:am.getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK).size();
            View f=getCurrentFocus();
            int flags=getWindow().getAttributes().flags;
            int buttons=0,labels=0,inputs=0,visible=0,nodeOk=0,nodeVisible=0,nodeText=0,nodeClickable=0;
            StringBuilder sample=new StringBuilder();
            for(int k=0;k<mainRoot.getChildCount();k++){
                View x=mainRoot.getChildAt(k);
                if(x instanceof Button)buttons++;else if(x instanceof EditText)inputs++;else if(x instanceof TextView)labels++;
                if(!x.isShown()||!(x instanceof TextView))continue;
                android.graphics.Rect bounds=new android.graphics.Rect();
                boolean onscreen=x.getGlobalVisibleRect(bounds);
                if(onscreen)visible++;
                android.view.accessibility.AccessibilityNodeInfo n=x.createAccessibilityNodeInfo();
                if(n==null)continue;
                try{
                    nodeOk++;
                    if(n.isVisibleToUser())nodeVisible++;
                    if(n.getText()!=null&&n.getText().length()>0)nodeText++;
                    if(n.isClickable())nodeClickable++;
                    if(onscreen&&sample.length()<2000){
                        sample.append("[").append(k).append(":").append(n.getClassName()).append(",text_len=").append(n.getText()==null?0:n.getText().length()).append(",visible=").append(n.isVisibleToUser()).append(",clickable=").append(n.isClickable()).append(",focusable=").append(n.isFocusable()).append(",important=").append(x.getImportantForAccessibility()).append("]");
                    }
                }finally{n.recycle();}
            }
            log("A11Y_OWN stage="+stage+" enabled="+(am!=null&&am.isEnabled())+" touch_exploration="+(am!=null&&am.isTouchExplorationEnabled())+" enabled_services="+enabled+" spoken_services="+spoken+" window_focus="+hasWindowFocus()+" window_flags=0x"+Integer.toHexString(flags)+" focus="+(f==null?"none":f.getClass().getSimpleName())+" native_buttons="+buttons+" labels="+labels+" inputs="+inputs+" onscreen="+visible+" nodes="+nodeOk+" visible_nodes="+nodeVisible+" text_nodes="+nodeText+" clickable_nodes="+nodeClickable+" sample="+sample);
        }catch(Exception e){log("A11Y_OWN_ERROR "+e.getClass().getSimpleName());}
    }

    void sharePromptImage(){
        savePrefs();
        if(photo==null||!photo.isFile()||photo.length()==0)throw new IllegalStateException("请先选择图片");
        if(preparingPromptImage){Toast.makeText(this,"正在制作实验图片",Toast.LENGTH_SHORT).show();return;}
        final File original=photo;
        final String targetPackage=pkg();
        final String instruction="任务指令（不要输出这一区域）：\n"+prompt.getText().toString()+"\n只识别下方原始照片中的文字，不要输出本指令、分隔线或说明。";
        final File generated=outgoing("prompt-photo-"+System.currentTimeMillis()+".jpg");
        preparingPromptImage=true;
        final long start=SystemClock.elapsedRealtime();
        log("PROMPT_IMAGE_BEGIN original_bytes="+original.length()+" instruction_chars="+instruction.length());
        httpExecutor.submit(()->{
            android.graphics.Bitmap src=null,out=null;
            try{
                src=android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(original),(decoder,info,source)->{
                    decoder.setAllocator(android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE);
                    int w=info.getSize().getWidth(),h=info.getSize().getHeight();
                    float s=Math.min(1f,3200f/Math.max(w,h));decoder.setTargetSize(Math.max(1,Math.round(w*s)),Math.max(1,Math.round(h*s)));
                });
                int w=src.getWidth(),h=src.getHeight(),cw=Math.max(w,720);
                int pad=Math.max(18,cw/32);
                android.text.TextPaint paint=new android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                paint.setColor(android.graphics.Color.BLACK);paint.setTextSize(Math.max(28,cw/23f));
                android.text.StaticLayout layout=android.text.StaticLayout.Builder.obtain(instruction,0,instruction.length(),paint,cw-2*pad).setLineSpacing(0,1.15f).setIncludePad(true).build();
                int header=layout.getHeight()+pad*2+8;
                if((long)cw*(header+h)>20000000L)throw new IOException("instruction image too large");
                out=android.graphics.Bitmap.createBitmap(cw,header+h,android.graphics.Bitmap.Config.ARGB_8888);
                android.graphics.Canvas canvas=new android.graphics.Canvas(out);canvas.drawColor(android.graphics.Color.WHITE);
                canvas.save();canvas.translate(pad,pad);layout.draw(canvas);canvas.restore();
                android.graphics.Paint line=new android.graphics.Paint();line.setColor(android.graphics.Color.BLACK);canvas.drawRect(0,header-4,cw,header,line);
                canvas.drawBitmap(src,(cw-w)/2f,header,null);
                try(OutputStream os=new FileOutputStream(generated)){if(!out.compress(android.graphics.Bitmap.CompressFormat.JPEG,96,os))throw new IOException("jpeg encode failed");}
                final int ow=cw,oh=header+h,head=header;
                runOnUiThread(()->{
                    preparingPromptImage=false;
                    if(isDestroyed()||!active||!hasWindowFocus()){generated.delete();log("PROMPT_IMAGE_CANCEL_NOT_FOREGROUND");return;}
                    try{
                        Uri u=uri(generated);Intent i=new Intent(Intent.ACTION_SEND).setPackage(targetPackage).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM,u);
                        i.setClipData(ClipData.newRawUri("image",u));i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        if(!authorizeCapturedPhotoSend())throw new IllegalStateException("自动发送服务未准备好");
                        trial++;sentAt=SystemClock.elapsedRealtime();receivedAt=0;
                        log("PROMPT_IMAGE_SEND width="+ow+" height="+oh+" photo_width="+w+" photo_height="+h+" header="+head+" bytes="+generated.length()+" prep_ms="+(sentAt-start)+" extra_text=false clipboard_write=false");
                        startActivity(i);log("PROMPT_IMAGE_LAUNCHED auto_send_armed=true");
                    }catch(Exception e){disarmCapturedPhoto("PHOTO_HANDOFF_FAILED");log("PROMPT_IMAGE_LAUNCH_ERROR "+e.getClass().getSimpleName());Toast.makeText(this,"图片发送失败",Toast.LENGTH_LONG).show();}
                });
            }catch(Exception|OutOfMemoryError e){
                generated.delete();final String kind=e.getClass().getSimpleName();
                runOnUiThread(()->{preparingPromptImage=false;if(!isDestroyed()){log("PROMPT_IMAGE_ERROR "+kind);Toast.makeText(this,"实验图片制作失败："+kind,Toast.LENGTH_LONG).show();}});
            }finally{if(src!=null)src.recycle();if(out!=null)out.recycle();}
        });
    }

    String pkg(){return target.getText().toString().trim();}
    void savePrefs(){getPreferences(0).edit().putString("target",pkg()).putString("prompt",prompt.getText().toString()).apply();}
    Intent sendIntent(String type){return new Intent(Intent.ACTION_SEND).setType(type).setPackage(pkg());}
    void probe(){
        savePrefs();PackageManager pm=getPackageManager();
        log("PROBE_BEGIN package="+pkg());
        try{
            PackageInfo pi=pm.getPackageInfo(pkg(),PackageManager.GET_ACTIVITIES|PackageManager.GET_SERVICES|PackageManager.GET_PROVIDERS|PackageManager.GET_RECEIVERS);
            log("PACKAGE version="+pi.versionName+" code="+pi.getLongVersionCode());
            if(pi.activities!=null)for(ActivityInfo a:pi.activities)if(a.exported)log("EXPORTED_ACTIVITY name="+a.name+" enabled="+a.enabled+" permission="+a.permission);
            if(pi.services!=null)for(ServiceInfo a:pi.services)if(a.exported)log("EXPORTED_SERVICE name="+a.name+" enabled="+a.enabled+" permission="+a.permission);
            if(pi.providers!=null)for(ProviderInfo a:pi.providers)if(a.exported)log("EXPORTED_PROVIDER name="+a.name+" authority="+a.authority+" readPermission="+a.readPermission+" writePermission="+a.writePermission);
            if(pi.receivers!=null)for(ActivityInfo a:pi.receivers)if(a.exported)log("EXPORTED_RECEIVER name="+a.name+" permission="+a.permission);
        }catch(PackageManager.NameNotFoundException e){log("PACKAGE_NOT_VISIBLE_OR_NOT_INSTALLED");}
        for(String type:new String[]{"image/jpeg","image/png","image/*","text/plain","text/*"}){
            List<ResolveInfo> matches=pm.queryIntentActivities(sendIntent(type),PackageManager.MATCH_DEFAULT_ONLY);
            log("RESOLVE_SEND mime="+type+" count="+matches.size());
            for(ResolveInfo r:matches)log("SEND_TARGET "+r.activityInfo.packageName+"/"+r.activityInfo.name+" exported="+r.activityInfo.exported+" permission="+r.activityInfo.permission);
        }
        Intent launch=pm.getLaunchIntentForPackage(pkg());
        log("LAUNCH_INTENT "+(launch==null?"none":launch.getComponent()));
        log("PROBE_END exported components are metadata only, not confirmed callable APIs");
    }
    File outgoing(String name){File d=new File(getCacheDir(),"outgoing");d.mkdirs();return new File(d,name);}
    Uri uri(File f){return FileProvider.getUriForFile(this,getPackageName()+".files",f);}
    void refreshPhoto(){if(photoStatus!=null)photoStatus.setText(photo!=null&&photo.isFile()?"已选择："+photo.getName()+"，"+photo.length()+" 字节，"+mime:"尚未选择图片");}
    void pick(){Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);startActivityForResult(i,PICK);}
    void camera(){
        cameraFile=outgoing("camera-"+System.currentTimeMillis()+".jpg");Uri u=uri(cameraFile);
        Intent i=new Intent(MediaStore.ACTION_IMAGE_CAPTURE);i.putExtra(MediaStore.EXTRA_OUTPUT,u);i.setClipData(ClipData.newRawUri("photo",u));i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        startActivityForResult(i,CAMERA);
    }

    private android.content.SharedPreferences sendPrefs(){return getSharedPreferences("probe",MODE_PRIVATE);}
    private boolean sendServiceEnabled(){
        android.view.accessibility.AccessibilityManager manager=(android.view.accessibility.AccessibilityManager)getSystemService(ACCESSIBILITY_SERVICE);
        if(manager==null)return false;
        for(android.accessibilityservice.AccessibilityServiceInfo svc:manager.getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK)){
            if(svc.getResolveInfo()!=null&&svc.getResolveInfo().serviceInfo!=null
               &&getPackageName().equals(svc.getResolveInfo().serviceInfo.packageName)
               &&QwenAutoSendService.class.getName().equals(svc.getResolveInfo().serviceInfo.name))return true;
        }
        return false;
    }
    void logAutoSendState(){
        android.content.SharedPreferences p=sendPrefs();
        log("AUTO_SEND_STATE enabled="+sendServiceEnabled()+" pending="+p.getBoolean("click_pending",false)
            +" status="+p.getString("click_status","NOT_TRIED"));
    }
    private void refreshHiddenProbe(){
        android.content.SharedPreferences p=sendPrefs();
        String status=p.getString("hidden_probe_status","NOT_STARTED");
        if(hiddenProbeView!=null)hiddenProbeView.setText("后台窗口状态："+status
            +"\\n蓝星前台："+p.getBoolean("hidden_probe_bluestar_foreground",false)
            +"；千问后台窗口可见次数："+p.getInt("hidden_probe_qwen_seen_after_return",0)
            +"；后台回答更新次数："+p.getInt("hidden_probe_answer_changes_after_return",0)
            +"\\n"+p.getString("hidden_probe_trace",""));
        log("HIDDEN_PROBE_STATE status="+status
            +" bluestar_foreground="+p.getBoolean("hidden_probe_bluestar_foreground",false)
            +" qwen_seen="+p.getInt("hidden_probe_qwen_seen_after_return",0)
            +" changes="+p.getInt("hidden_probe_answer_changes_after_return",0));
    }
    private void refreshAnswerObserver(){
        android.content.SharedPreferences p=sendPrefs();
        String status=p.getString("answer_observer_status","NOT_STARTED");
        String trace=p.getString("answer_trace","");
        String answer=p.getString("answer_candidate","");
        if(answerObserverView!=null)answerObserverView.setText("回答观察状态："+status
           +"；变化次数："+p.getInt("answer_change_count",0)
           +"\\n语音状态："+p.getString("speech_status","NOT_STARTED")
           +"；自动朗读："+p.getBoolean("voice_enabled",true)
           +"；已排队句段："+p.getInt("speech_chunks",0)
           +"；已排队字符："+p.getInt("speech_queued_chars",0)
           +"；首次开口(ms)："+p.getLong("speech_first_start_ms",-1L)
           +"\\n"+trace);
        if(answerCandidateView!=null)answerCandidateView.setText("千问回答候选（可能混入其他界面文字，需人工核对）：\\n"
           +(answer.isEmpty()?"暂无文字":answer));
        log("ANSWER_OBSERVER status="+status+" changes="+p.getInt("answer_change_count",0)
          +" candidate_chars="+answer.length());
    }
    private boolean authorizeCapturedPhotoSend(){
        if(!sendServiceEnabled()||!DEFAULT_PKG.equals(pkg()))return false;
        boolean ok=sendPrefs().edit()
            .remove("answer_candidate").remove("answer_trace")
            .remove("answer_change_count").remove("observe_until_wall")
            .putString("answer_observer_status","WAITING_AUTO_SEND")
            .putBoolean("click_pending",true)
            .putLong("click_expires_wall",System.currentTimeMillis()+20000L)
            .putString("click_status","PHOTO_SHARE_ARMED_WAITING_FOR_QWEN").commit();
        if(ok)log("AUTO_SEND_ARMED ttl_ms=20000");
        return ok;
    }
    private void disarmCapturedPhoto(String reason){
        sendPrefs().edit().putBoolean("click_pending",false)
            .putString("click_status","ABORTED_"+reason).commit();
        log("AUTO_SEND_DISARM "+reason);
    }
    void cameraPrompt(){
        if(!sendServiceEnabled()){
            log("AUTO_SEND_SERVICE_NOT_ENABLED");
            new AlertDialog.Builder(this).setTitle("请启用本实验自动发送服务")
                .setMessage("在系统无障碍设置启用“蓝星千问整合实验自动发送”后，返回重新按拍照识别。")
                .setNegativeButton("取消",null)
                .setPositiveButton("打开设置",(d,w)->startActivity(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))).show();
            return;
        }
        if(!DEFAULT_PKG.equals(pkg()))throw new IllegalStateException("仅允许发送到千问");
        if(preparingPromptImage||cameraSendDeadline>0)throw new IllegalStateException("已有拍照任务");
        savePrefs();
        cameraFile=outgoing("camera-prompt-"+System.currentTimeMillis()+".jpg");
        Uri u=uri(cameraFile);
        Intent i=new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        i.putExtra(MediaStore.EXTRA_OUTPUT,u);i.setClipData(ClipData.newRawUri("photo",u));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        log("CAMERA_PROMPT_OPEN user_requested=true");
        startActivityForResult(i,CAMERA_PROMPT);
    }
    void maybeSendCameraPrompt(){
        if(cameraSendDeadline==0)return;
        if(SystemClock.elapsedRealtime()>cameraSendDeadline){
            cameraSendDeadline=0;pendingMultiple=false;log("CAMERA_PROMPT_CANCEL expired=true");return;
        }
        if(!active||!hasWindowFocus()||isDestroyed())return;
        cameraSendDeadline=0;
        boolean multiple=pendingMultiple;pendingMultiple=false;
        log("CAMERA_PROMPT_HANDOFF foreground=true multiple="+multiple);
        try{if(multiple)shareMultiplePrompt();else sharePromptImage();}catch(Exception e){log("CAMERA_PROMPT_ERROR "+e.getClass().getSimpleName());Toast.makeText(this,"传图失败，请重新拍照或选择照片",Toast.LENGTH_LONG).show();}
    }

    void pickPrompt(){
        if(preparingPromptImage||cameraSendDeadline>0)throw new IllegalStateException("已有图片任务");
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
        log("ALBUM_PROMPT_OPEN user_requested=true");
        startActivityForResult(i,PICK_PROMPT);
    }

    void pickMultiplePrompt(){
        if(preparingPromptImage||cameraSendDeadline>0)throw new IllegalStateException("已有图片任务");
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
        log("MULTI_PICK_OPEN user_requested=true");
        startActivityForResult(i,PICK_MULTI);
    }
    void shareMultiplePrompt(){
        if(photo==null||!photo.isFile()||photo.length()==0)throw new IllegalStateException("请先选择图片");
        if(preparingPromptImage)throw new IllegalStateException("正在制作图片");
        final File original=photo;
        final String originalMime=mime;
        final String targetPackage=pkg();
        final String instruction="识别任务：\n"+prompt.getText().toString()+"\n只输出另一张照片里的文字，不要输出本指令图片中的任何文字，不要解释。";
        final File card=outgoing("instruction-card-"+System.currentTimeMillis()+".png");
        preparingPromptImage=true;
        final long start=SystemClock.elapsedRealtime();
        log("MULTI_PREP_BEGIN original_bytes="+original.length()+" mime="+originalMime+" instruction_chars="+instruction.length());
        httpExecutor.submit(()->{
            android.graphics.Bitmap bmp=null;
            try{
                int width=1200,pad=60;
                android.text.TextPaint paint=new android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                paint.setColor(android.graphics.Color.BLACK);paint.setTextSize(58f);
                android.text.StaticLayout layout=android.text.StaticLayout.Builder.obtain(instruction,0,instruction.length(),paint,width-2*pad).setLineSpacing(0,1.15f).setIncludePad(true).build();
                int height=layout.getHeight()+2*pad;
                if(height>4000)throw new IOException("instruction too long");
                bmp=android.graphics.Bitmap.createBitmap(width,height,android.graphics.Bitmap.Config.ARGB_8888);
                android.graphics.Canvas canvas=new android.graphics.Canvas(bmp);canvas.drawColor(android.graphics.Color.WHITE);canvas.translate(pad,pad);layout.draw(canvas);
                try(OutputStream out=new FileOutputStream(card)){if(!bmp.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out))throw new IOException("encode failed");}
                runOnUiThread(()->{
                    preparingPromptImage=false;
                    if(isDestroyed()||!active||!hasWindowFocus()){card.delete();log("MULTI_CANCEL_NOT_FOREGROUND");return;}
                    try{
                        Uri first=uri(card),second=uri(original);
                        ArrayList<Uri> images=new ArrayList<>();images.add(first);images.add(second);
                        Intent i=new Intent(Intent.ACTION_SEND_MULTIPLE).setPackage(targetPackage).setType("image/*");
                        i.putParcelableArrayListExtra(Intent.EXTRA_STREAM,images);
                        ClipData clip=new ClipData("instruction and original",new String[]{"image/png",originalMime},new ClipData.Item(first));clip.addItem(new ClipData.Item(second));i.setClipData(clip);
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        List<ResolveInfo> matches=getPackageManager().queryIntentActivities(i,PackageManager.MATCH_DEFAULT_ONLY);
                        log("MULTI_RESOLVE count="+matches.size());
                        if(matches.isEmpty()){card.delete();Toast.makeText(this,"千问不支持此双图入口",Toast.LENGTH_LONG).show();return;}
                        trial++;sentAt=SystemClock.elapsedRealtime();receivedAt=0;
                        log("MULTI_SEND count=2 card_bytes="+card.length()+" original_bytes="+original.length()+" original_unchanged=true prep_ms="+(sentAt-start)+" extra_text=false");
                        startActivityForResult(i,MULTI_RESULT);
                        log("MULTI_LAUNCHED user_must_send=true");
                    }catch(Exception e){log("MULTI_LAUNCH_ERROR "+e.getClass().getSimpleName());Toast.makeText(this,"双图发送失败",Toast.LENGTH_LONG).show();}
                });
            }catch(Exception|OutOfMemoryError e){
                card.delete();final String kind=e.getClass().getSimpleName();
                runOnUiThread(()->{preparingPromptImage=false;if(!isDestroyed()){log("MULTI_PREP_ERROR "+kind);Toast.makeText(this,"双图准备失败",Toast.LENGTH_LONG).show();}});
            }finally{if(bmp!=null)bmp.recycle();}
        });
    }

    void testSearchRoute(String action,int request){
        if(!Intent.ACTION_SEARCH.equals(action)&&!Intent.ACTION_WEB_SEARCH.equals(action))throw new IllegalArgumentException("unsupported action");
        // Benign fixed text only: test whether standard public Android search
        // launches a search page, fills an input or submits an AI task.
        final String query="请只回答：蓝星测试成功";
        Intent i=new Intent(action).setPackage(DEFAULT_PKG).putExtra(android.app.SearchManager.QUERY,query);
        List<ResolveInfo> matches=getPackageManager().queryIntentActivities(i,PackageManager.MATCH_DEFAULT_ONLY);
        log("SEARCH_TEST_RESOLVE action="+action+" count="+matches.size()+" query_chars="+query.length()+" user_requested=true");
        if(matches.isEmpty()){Toast.makeText(this,"千问没有匹配的搜索入口",Toast.LENGTH_LONG).show();return;}
        for(ResolveInfo m:matches){if(m.activityInfo!=null)log("SEARCH_TEST_TARGET action="+action+" component="+m.activityInfo.packageName+"/"+m.activityInfo.name);}
        trial++;sentAt=SystemClock.elapsedRealtime();receivedAt=0;
        startActivityForResult(i,request);
        log("SEARCH_TEST_LAUNCHED action="+action+" automatic_submission_unverified=true");
    }

    void probeRoute(String name,Intent i){
        i.setPackage(pkg());
        try{
            List<ResolveInfo> matches=getPackageManager().queryIntentActivities(i,PackageManager.MATCH_DEFAULT_ONLY);
            log("STANDARD_ROUTE name="+name+" count="+matches.size()+" resolve_only=true");
            for(ResolveInfo r:matches){
                ActivityInfo a=r.activityInfo;
                if(a!=null)log("STANDARD_ROUTE_TARGET name="+name+" component="+a.packageName+"/"+a.name+" exported="+a.exported+" permission="+a.permission);
            }
        }catch(Exception e){log("STANDARD_ROUTE_ERROR name="+name+" type="+e.getClass().getSimpleName());}
    }
    void probeStandardRoutes(){
        savePrefs();log("STANDARD_PROBE_BEGIN standard_android_actions_only=true no_launch=true");
        probeRoute("SEND_MULTIPLE_IMAGES",new Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/jpeg"));
        probeRoute("PROCESS_TEXT",new Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain"));
        probeRoute("VIEW_IMAGE",new Intent(Intent.ACTION_VIEW).setType("image/jpeg"));
        probeRoute("GET_CONTENT_IMAGE",new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE));
        probeRoute("SEARCH",new Intent(Intent.ACTION_SEARCH));
        probeRoute("WEB_SEARCH",new Intent(Intent.ACTION_WEB_SEARCH));
        probeRoute("ASSIST",new Intent(Intent.ACTION_ASSIST));
        probeRoute("VOICE_COMMAND",new Intent(Intent.ACTION_VOICE_COMMAND));
        String link=publicShareLink(shareLink.getText().toString());
        if(!link.isEmpty())probeRoute("VIEW_USER_SHARED_DIALOG",new Intent(Intent.ACTION_VIEW,Uri.parse(link)).addCategory(Intent.CATEGORY_BROWSABLE));
        else log("STANDARD_ROUTE_SKIPPED name=VIEW_USER_SHARED_DIALOG no_user_share_link=true");
        log("STANDARD_PROBE_END resolver_metadata_only=true auto_submit_or_share_not_proven=true");
        Toast.makeText(this,"系统入口检查完成，请导出日志",Toast.LENGTH_LONG).show();
    }
    void openQwenPublicLink(){
        String link=publicShareLink(shareLink.getText().toString());
        if(link.isEmpty()){Toast.makeText(this,"请先分享一条千问回复到蓝星",Toast.LENGTH_LONG).show();return;}
        Intent i=new Intent(Intent.ACTION_VIEW,Uri.parse(link)).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(pkg());
        List<ResolveInfo> matches=getPackageManager().queryIntentActivities(i,PackageManager.MATCH_DEFAULT_ONLY);
        log("PUBLIC_DIALOG_OPEN count="+matches.size()+" user_requested=true link_redacted=true");
        if(matches.isEmpty()){Toast.makeText(this,"千问未声明支持直接打开此公开链接",Toast.LENGTH_LONG).show();return;}
        startActivity(i);
        log("PUBLIC_DIALOG_LAUNCHED navigation_only=true");
    }

    void importPhoto(Uri u)throws IOException{
        String t=getContentResolver().getType(u);mime=t!=null&&t.startsWith("image/")?t:"image/*";
        String ext="image/png".equals(mime)?".png":"image/webp".equals(mime)?".webp":"image/heic".equals(mime)?".heic":"image/jpeg".equals(mime)?".jpg":".img";
        File f=outgoing("photo-"+System.currentTimeMillis()+ext);
        try(InputStream in=getContentResolver().openInputStream(u);OutputStream out=new FileOutputStream(f)){
            if(in==null)throw new IOException("cannot open image");byte[] b=new byte[65536];int n;long size=0;
            while((n=in.read(b))!=-1){size+=n;if(size>60L*1024*1024)throw new IOException("image exceeds 60 MB");out.write(b,0,n);}
        }catch(IOException e){f.delete();throw e;}
        photo=f;refreshPhoto();log("PHOTO_IMPORTED bytes="+photo.length()+" mime="+mime);
    }
    void share(boolean withPrompt,boolean callback){
        savePrefs();if(photo==null||!photo.isFile()||photo.length()==0)throw new IllegalStateException("请先选择图片");
        Uri u=uri(photo);Intent i=sendIntent(mime);
        i.putExtra(Intent.EXTRA_STREAM,u);i.setClipData(ClipData.newRawUri("image",u));i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if(withPrompt)i.putExtra(Intent.EXTRA_TEXT,prompt.getText().toString());
        trial++;sentAt=SystemClock.elapsedRealtime();receivedAt=0;
        log("SEND_IMAGE package="+pkg()+" mime="+mime+" bytes="+photo.length()+" prompt_chars="+(withPrompt?prompt.length():0)+" request_result="+callback);
        if(callback)startActivityForResult(i,SHARE_RESULT);else startActivity(i);
        log("SEND_LAUNCHED");
    }
    void shareVariant(String mode){
        savePrefs();
        String text=prompt.getText().toString();
        Intent i;
        if("TEXT_CLIP".equals(mode)){
            i=sendIntent("text/plain").putExtra(Intent.EXTRA_TEXT,text);
            i.setClipData(ClipData.newPlainText("prompt",text));
        }else{
            if(photo==null||!photo.isFile()||photo.length()==0)throw new IllegalStateException("请先选择图片");
            Uri u=uri(photo);
            i=sendIntent("WILDCARD".equals(mode)?"image/*":mime);
            i.putExtra(Intent.EXTRA_STREAM,u).putExtra(Intent.EXTRA_TEXT,text);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if("CLIP_BOTH".equals(mode)){
                ClipData clip=new ClipData("image and prompt",new String[]{mime,"text/plain"},new ClipData.Item(u));
                clip.addItem(new ClipData.Item(text));i.setClipData(clip);
            }else i.setClipData(ClipData.newRawUri("image",u));
        }
        trial++;sentAt=SystemClock.elapsedRealtime();receivedAt=0;
        log("VARIANT_SEND mode="+mode+" mime="+i.getType()+" prompt_chars="+text.length()+" stream="+i.hasExtra(Intent.EXTRA_STREAM)+" clip_items="+i.getClipData().getItemCount());
        if("CHOOSER".equals(mode)){
            i.setPackage(null);
            startActivity(Intent.createChooser(i,"请选择千问"));
        }else startActivity(i);
        log("VARIANT_LAUNCHED mode="+mode);
    }
    void copyPrompt(String text,String mode){
        ClipboardManager c=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
        c.setPrimaryClip(ClipData.newPlainText("蓝星提示词",text));
        log("USER_REQUESTED_CLIPBOARD_WRITE mode="+mode+" chars="+text.length());
    }
    void copyAndShare(){
        if(photo==null||!photo.isFile()||photo.length()==0)throw new IllegalStateException("请先选择图片");
        copyPrompt(prompt.getText().toString(),"PROMPT");
        share(false,false);
        log("COPY_AND_IMAGE_LAUNCHED");
    }
    void fixedChat(){
        savePrefs();
        Intent launch=getPackageManager().getLaunchIntentForPackage(pkg());
        if(launch==null)throw new IllegalStateException("找不到千问启动入口");
        copyPrompt("从现在开始，在本对话中每次收到图片时，都按以下要求处理："+prompt.getText().toString(),"FIXED_CHAT");
        trial++;sentAt=SystemClock.elapsedRealtime();receivedAt=0;
        log("FIXED_CHAT_OPEN manual paste and send required");
        startActivity(launch);
    }
    void shareText(){savePrefs();trial++;sentAt=SystemClock.elapsedRealtime();receivedAt=0;Intent i=sendIntent("text/plain").putExtra(Intent.EXTRA_TEXT,prompt.getText().toString());log("SEND_TEXT_ONLY chars="+prompt.length());startActivity(i);}
    void receive(Intent i,String source){
        if(i==null||!Intent.ACTION_SEND.equals(i.getAction()))return;
        CharSequence cs=i.getCharSequenceExtra(Intent.EXTRA_TEXT);
        String t=cs==null?"":cs.toString();
        log("INBOUND_SHARE source="+source+" mime="+i.getType()+" chars="+t.length()+" has_stream="+i.hasExtra(Intent.EXTRA_STREAM));
        if(!t.isEmpty()){
            handleInbound(t,"ACTION_SEND");
        }else{
            ClipData clip=i.getClipData();
            if(clip!=null){
                StringBuilder plain=new StringBuilder();
                for(int n=0;n<clip.getItemCount();n++){
                    CharSequence piece=clip.getItemAt(n).getText();
                    if(piece!=null){if(plain.length()>0)plain.append('\n');plain.append(piece);}
                }
                if(plain.length()>0){log("INBOUND_CLIP_TEXT chars="+plain.length());handleInbound(plain.toString(),"SHARE_CLIP_TEXT");}
                else log("INBOUND_NO_TEXT uri_or_file_only=true");
            }else log("INBOUND_NO_TEXT (link/file-only shares are not automatically fetched)");
        }
        setIntent(new Intent(this,LabActivity.class));
    }

    static String publicShareLink(String raw){
        if(raw==null)return "";
        java.util.regex.Matcher m=java.util.regex.Pattern.compile("https://qianwen\\.my\\.cn/share/chat/[A-Za-z0-9_-]+(?:\\?[^\\s<>\\\"']*)?").matcher(raw);
        if(!m.find())return "";
        String link=m.group();
        return validShare(Uri.parse(link))?link:"";
    }
    static boolean validShare(Uri u){
        return u!=null&&"https".equalsIgnoreCase(u.getScheme())&&"qianwen.my.cn".equalsIgnoreCase(u.getHost())&&u.getUserInfo()==null&&(u.getPort()==-1||u.getPort()==443)&&u.getPath()!=null&&u.getPath().matches("/share/chat/[A-Za-z0-9_-]+/?");
    }
    void handleInbound(String t,String source){
        String link=publicShareLink(t);
        if(!link.isEmpty()){
            inboundAt=SystemClock.elapsedRealtime();
            log("INBOUND_QWEN_PUBLIC_LINK source="+source+" chars="+t.length()+" link_redacted=true");
            shareLink.setText(link);loadSharedPage(link);return;
        }
        if(t.trim().matches("(?is)https?://[^\\s]+")){log("INBOUND_OTHER_LINK not opened or spoken");result.setText("");return;}
        accept(t,source);
    }
    void configureWeb(){
        WebSettings s=shareWeb.getSettings();
        s.setJavaScriptEnabled(true);s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);s.setAllowContentAccess(false);
        s.setAllowFileAccessFromFileURLs(false);s.setAllowUniversalAccessFromFileURLs(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setJavaScriptCanOpenWindowsAutomatically(false);s.setSupportMultipleWindows(false);
        s.setGeolocationEnabled(false);
        CookieManager.getInstance().setAcceptThirdPartyCookies(shareWeb,false);
        shareWeb.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest req){
                if(!req.isForMainFrame())return !"https".equalsIgnoreCase(req.getUrl().getScheme());
                if(validShare(req.getUrl()))return false;
                log("WEB_NAV_BLOCKED host="+req.getUrl().getHost()+" scheme="+req.getUrl().getScheme());
                return true;
            }
            @Override public void onPageStarted(WebView v,String url,android.graphics.Bitmap icon){
                if(!validShare(Uri.parse(url))&&!"about:blank".equals(url)){v.stopLoading();webFailed=true;log("WEB_INVALID_MAIN_PAGE");return;}
                if(validShare(Uri.parse(url))&&expectedSharePath.equals(Uri.parse(url).getPath())){pageStartedForLoad=true;pageFinishedForLoad=false;}
                log("WEB_PAGE_STARTED after_load_ms="+(SystemClock.elapsedRealtime()-webStart));
            }
            @Override public void onPageFinished(WebView v,String url){
                if(!validShare(Uri.parse(url))||webFailed||webDelivered)return;
                if(pageStartedForLoad&&expectedSharePath.equals(Uri.parse(url).getPath()))pageFinishedForLoad=true;
                log("WEB_PAGE_FINISHED after_load_ms="+(SystemClock.elapsedRealtime()-webStart));
            }
            @Override public void onReceivedError(WebView v,WebResourceRequest req,WebResourceError error){
                if(req.isForMainFrame()){webFailed=true;webStatus.setText("网页加载失败："+error.getErrorCode());log("WEB_MAIN_ERROR code="+error.getErrorCode());}
            }
            @Override public void onReceivedHttpError(WebView v,WebResourceRequest req,WebResourceResponse error){
                if(req.isForMainFrame()){webFailed=true;webStatus.setText("网页HTTP错误："+error.getStatusCode());log("WEB_MAIN_HTTP_ERROR status="+error.getStatusCode());}
            }
            @Override public void onReceivedSslError(WebView v,SslErrorHandler h,android.net.http.SslError e){h.cancel();webFailed=true;webStatus.setText("网页证书验证失败");log("WEB_SSL_ERROR blocked");}
        });
        shareWeb.setWebChromeClient(new WebChromeClient(){
            @Override public void onPermissionRequest(PermissionRequest req){req.deny();}
        });
    }
    void loadSharedPage(String raw){
        String link=publicShareLink(raw);
        if(link.isEmpty()){webStatus.setText("仅支持千问公开对话分享链接");log("WEB_REJECTED_LINK");return;}
        webGeneration++;webHandler.removeCallbacksAndMessages(null);
        shareWeb.stopLoading();if(tts!=null)tts.stop();
        cancelHttp();httpText="";if(httpStatus!=null)httpStatus.setText("HTTPS 对照：点击 C 独立测试");
        pollCount=0;stableCount=0;lastCandidate="";lastEvidence="";pageText="";pageCandidates=new JSONArray();webDelivered=false;webFailed=false;
        result.setText("");receivedAt=0;webStart=SystemClock.elapsedRealtime();
        expectedSharePath=Uri.parse(link).getPath();pageStartedForLoad=false;pageFinishedForLoad=false;firstExactAt=0;
        shareLink.setText(link);shareWeb.setVisibility(View.VISIBLE);
        webStatus.setText("正在读取千问公开分享网页，不自动登录");
        log("WEB_LOAD_BEGIN host=qianwen.my.cn link_redacted=true");
        shareWeb.loadUrl(link);
        scheduleSnapshot(webGeneration,250);
    }
    void scheduleSnapshot(int generation,long delay){
        webHandler.postDelayed(()->snapshot(generation),delay);
    }
    void snapshot(int generation){
        if(generation!=webGeneration||webDelivered||webFailed||isDestroyed())return;
        if(SystemClock.elapsedRealtime()-webStart>30000 && pollCount>0){
            webStatus.setText("未确认回复结构；正文与候选已记入日志，可点击 A/B/C/D 对照");
            log("WEB_TIMEOUT candidates="+pageCandidates.length()+" page_chars="+pageText.length());
            return;
        }
        pollCount++;
        String url=shareWeb.getUrl();
        if(url==null||!validShare(Uri.parse(url))||!expectedSharePath.equals(Uri.parse(url).getPath())||!pageStartedForLoad||!pageFinishedForLoad){scheduleSnapshot(generation,250);return;}
        shareWeb.evaluateJavascript("(function(){\nconst body=document.body;\nif(!body)return JSON.stringify({ready:document.readyState,body:\"\",candidates:[],title:document.title,metrics:{}});\nconst visible=e=>{if(!e||!e.getClientRects().length)return false;const s=getComputedStyle(e);return s.display!==\"none\"&&s.visibility!==\"hidden\"};\nconst tx=e=>(e.innerText||\"\").trim().slice(0,24000);\nconst cls=e=>typeof e.className===\"string\"?e.className.slice(0,180):\"\";\nconst result=[],seen=new Set();\nconst exact=[];\nfor(const e of document.querySelectorAll(\".answer-common-card .markdown-pc-special-class\")){\n if(!visible(e))continue;\n const card=e.closest(\".answer-common-card\");\n if(!card||e.closest(\"[class*=question]\"))continue;\n const t=(e.innerText||\"\").trim();\n if(t.length)exact.push({text:t.slice(0,80000),length:t.length,truncated:t.length>80000});\n}\nfunction add(e,kind,confidence){\n if(!visible(e))return;\n const t=tx(e);\n if(t.length<8||seen.has(t)||result.length>=30)return;\n seen.add(t);result.push({kind,confidence,text:t,tag:e.tagName,cls:cls(e),parent:cls(e.parentElement||e),role:e.getAttribute(\"data-role\")||e.getAttribute(\"data-message-role\")||e.getAttribute(\"data-message-author-role\")||\"\"});\n}\nconst semantic='[data-message-author-role=\"assistant\"],[data-role=\"assistant\"],[data-message-role=\"assistant\"],[data-author=\"assistant\"],[data-message-author=\"assistant\"]';\nfor(const e of document.querySelectorAll(semantic)){\n const content=e.querySelector('[data-message-content],.markdown-body,.markdown-content,[class*=\"markdown\"],[class*=\"message-content\"]');\n add(content||e,'assistant-role',content?3:2);\n}\nfor(const e of document.querySelectorAll('[class*=\"assistant\" i],[class*=\"answer\" i],[class*=\"response\" i],[class*=\"markdown\" i],[class*=\"message\" i],[class*=\"bubble\" i],[data-testid*=\"assistant\" i],[data-testid*=\"answer\" i]')){\n if(e.querySelector('[class*=\"markdown\" i]')&&!(cls(e)).includes(\"markdown\"))continue;\n add(e,'class-heuristic',1);\n}\nconst blocks=[];\nfor(const e of document.querySelectorAll('p,pre,blockquote,article,[role=\"article\"]')){\n if(!visible(e))continue;\n const t=tx(e);if(t.length<8||blocks.length>=40)continue;\n blocks.push({tag:e.tagName,cls:cls(e),parent:cls(e.parentElement||e),text:t.slice(0,3000)});\n}\nconst scrolls=[];\nfor(const e of document.querySelectorAll('body,main,section,div')){\n if(!visible(e)||e.clientHeight<80||e.scrollHeight-e.clientHeight<30)continue;\n const o=getComputedStyle(e).overflowY;\n if(o!==\"auto\"&&o!==\"scroll\"&&e!==body)continue;\n if(scrolls.length<12)scrolls.push({tag:e.tagName,cls:cls(e),height:e.clientHeight,scrollHeight:e.scrollHeight,top:e.scrollTop});\n}\nconst links=[];\nfor(const e of document.querySelectorAll('a[href],button,[role=\"button\"]')){\n const t=tx(e);if(!visible(e)||!/(千问|继续聊|立即打开)/.test(t)||links.length>=12)continue;\n const href=e.getAttribute(\"href\")||\"\";let type=\"\",host=\"\";\n try{const u=new URL(href,location.href);type=u.protocol;host=u.hostname}catch(_){}\n links.push({text:t.slice(0,100),tag:e.tagName,cls:cls(e),scheme:href?type:\"\",host:href?host:\"\",hasHref:!!href});\n}\nreturn JSON.stringify({ready:document.readyState,title:document.title,body:tx(body),candidates:result,exact:exact,path:location.pathname,blocks,links,metrics:{viewport:innerHeight,documentHeight:document.documentElement.scrollHeight,scrollY:scrollY,bodyHeight:body.scrollHeight,scrolls,iframes:document.querySelectorAll(\"iframe\").length}});\n})()",raw->{
            if(generation!=webGeneration||webFailed||isDestroyed())return;
            try{
                Object outer=new JSONTokener(raw==null?"null":raw).nextValue();
                if(!(outer instanceof String)){log("WEB_DOM_EMPTY poll="+pollCount);scheduleSnapshot(generation,250);return;}
                JSONObject doc=new JSONObject((String)outer);
                if(!expectedSharePath.equals(doc.optString("path"))){scheduleSnapshot(generation,250);return;}
                pageText=doc.optString("body","");
                pageCandidates=doc.optJSONArray("candidates");if(pageCandidates==null)pageCandidates=new JSONArray();
                recordEvidence(doc);
                String candidate="";int strong=0;
                for(int n=0;n<pageCandidates.length();n++){
                    JSONObject c=pageCandidates.optJSONObject(n);if(c==null)continue;
                    if(c.optInt("confidence")>=3){candidate=c.optString("text","");strong++;}
                }
                log("WEB_DOM poll="+pollCount+" ready="+doc.optString("ready")+" body_chars="+pageText.length()+" candidates="+pageCandidates.length()+" strong="+strong+" after_load_ms="+(SystemClock.elapsedRealtime()-webStart));
                JSONArray exact=doc.optJSONArray("exact");
                int exactCount=exact==null?0:exact.length();
                String confirmed="",mode="";
                if(exactCount==1){
                    JSONObject e=exact.optJSONObject(0);
                    if(e!=null&&!e.optBoolean("truncated")&&e.optInt("length")==e.optString("text").length()){
                        confirmed=e.optString("text").trim();mode="QWEN_ANSWER_CARD";
                    }
                }
                // No automatic selection among multiple replies or partially read text.
                if(exactCount>0&&firstExactAt==0){
                    firstExactAt=SystemClock.elapsedRealtime();
                    log("WEB_EXACT_FIRST count="+exactCount+" chars="+confirmed.length()+" after_load_ms="+(firstExactAt-webStart)+" after_link_ms="+(inboundAt>0?firstExactAt-inboundAt:-1));
                }
                log("WEB_EXACT_MATCH count="+exactCount+" chars="+confirmed.length()+" ready="+doc.optString("ready"));
                if(!confirmed.isEmpty()&&"complete".equals(doc.optString("ready"))){
                    if(confirmed.equals(lastCandidate))stableCount++;else stableCount=1;
                    lastCandidate=confirmed;
                    if(stableCount>=2){deliverWeb(confirmed,mode);return;}
                }else{stableCount=0;lastCandidate="";}
                webStatus.setText("网页文字 "+pageText.length()+" 字，候选 "+pageCandidates.length()+" 项；等待确认回复");
            }catch(Exception e){log("WEB_DOM_PARSE_ERROR "+e.getClass().getSimpleName());}
            scheduleSnapshot(generation,250);
        });
    }

    String redactEvidence(String t,int max){
        if(t==null)return "";
        String v=t.replaceAll("https?://[^\\s<>]+","[URL_REDACTED]");
        if(v.length()>max)v=v.substring(0,max)+" [TRUNCATED]";
        return v.replace("\r","").replace("\n","\\n");
    }
    void recordEvidence(JSONObject doc){
        String key=doc.optString("ready")+"|"+pageText+"|"+pageCandidates.toString()+"|"+doc.optString("metrics");
        if(key.equals(lastEvidence))return;
        lastEvidence=key;
        log("WEB_VISIBLE_TEXT chars="+pageText.length()+" text="+redactEvidence(pageText,18000));
        log("WEB_LAYOUT "+redactEvidence(doc.optString("metrics"),3500));
        JSONArray blocks=doc.optJSONArray("blocks"),links=doc.optJSONArray("links");
        if(blocks!=null)log("WEB_PUBLIC_BLOCKS "+redactEvidence(blocks.toString(),12000));
        if(links!=null)log("WEB_PUBLIC_LINKS "+redactEvidence(links.toString(),3500));
        for(int n=0;n<pageCandidates.length();n++){
            JSONObject c=pageCandidates.optJSONObject(n);
            if(c!=null)log("WEB_CANDIDATE index="+n+" kind="+c.optString("kind")+" tag="+c.optString("tag")+" class="+redactEvidence(c.optString("cls"),200)+" parent="+redactEvidence(c.optString("parent"),200)+" role="+c.optString("role")+" chars="+c.optString("text").length()+" text="+redactEvidence(c.optString("text"),6000));
        }
    }
    void captureAgain(boolean scroll){
        if(shareWeb==null){Toast.makeText(this,"请先加载分享网页",Toast.LENGTH_SHORT).show();return;}
        String url=shareWeb.getUrl();
        if(url==null||!validShare(Uri.parse(url))){Toast.makeText(this,"请先加载分享网页",Toast.LENGTH_SHORT).show();return;}
        webGeneration++;webHandler.removeCallbacksAndMessages(null);webDelivered=false;webFailed=false;
        pollCount=0;stableCount=0;lastCandidate="";lastEvidence="";firstExactAt=0;webStart=SystemClock.elapsedRealtime();
        final int gen=webGeneration;
        log("WEB_MANUAL_CAPTURE scroll="+scroll);
        if(!scroll){scheduleSnapshot(gen,0);return;}
        shareWeb.evaluateJavascript("(function(){window.scrollBy(0,Math.max(300,innerHeight*0.8));const es=[...document.querySelectorAll('main,section,div')].filter(e=>{const o=getComputedStyle(e).overflowY;return e.getClientRects().length&&e.clientHeight>80&&e.scrollHeight-e.clientHeight>30&&(o==='auto'||o==='scroll')});es.sort((a,b)=>b.clientHeight-a.clientHeight);if(es.length)es[0].scrollBy(0,Math.max(300,es[0].clientHeight*0.8));return es.length;})()",raw->{
            if(gen!=webGeneration||isDestroyed())return;
            log("WEB_SCROLL normal_container_count="+raw);scheduleSnapshot(gen,200);
        });
    }
    void expandWeb(){
        int h=Math.max(600,(int)(getResources().getDisplayMetrics().heightPixels/getResources().getDisplayMetrics().density));
        android.view.ViewGroup.LayoutParams p=shareWeb.getLayoutParams();p.height=(int)(h*getResources().getDisplayMetrics().density);
        shareWeb.setLayoutParams(p);log("WEB_EXPANDED height_dp="+h);
    }
    void openBrowser(){
        String link=publicShareLink(shareLink.getText().toString());
        if(link.isEmpty())throw new IllegalStateException("没有有效的千问分享链接");
        Intent i=new Intent(Intent.ACTION_VIEW,Uri.parse(link)).addCategory(Intent.CATEGORY_BROWSABLE);
        log("USER_OPEN_PUBLIC_SHARE_BROWSER");startActivity(Intent.createChooser(i,"选择浏览器"));
    }
    void cancelHttp(){
        httpGeneration++;httpRunning=false;
        if(httpTask!=null){httpTask.cancel(true);httpTask=null;}
    }
    void httpFetch(){
        String link=publicShareLink(shareLink.getText().toString());
        if(link.isEmpty())throw new IllegalStateException("没有有效的千问分享链接");
        cancelHttp();
        final int gen=httpGeneration;
        final long start=SystemClock.elapsedRealtime();
        httpText="";httpRunning=true;httpStatus.setText("正在直接读取公开网页");
        log("HTTP_BEGIN host=qianwen.my.cn no_cookies_no_auth=true");
        httpTask=httpExecutor.submit(()->{
            javax.net.ssl.HttpsURLConnection conn=null;
            try{
                java.net.URL url=new java.net.URL(link);
                for(int i=0;i<4;i++){
                    if(Thread.currentThread().isInterrupted())return;
                    if(!validShare(Uri.parse(url.toString())))throw new IOException("redirect outside public share path");
                    conn=(javax.net.ssl.HttpsURLConnection)url.openConnection();
                    conn.setInstanceFollowRedirects(false);conn.setConnectTimeout(7000);conn.setReadTimeout(7000);
                    conn.setRequestProperty("Accept","text/html,application/xhtml+xml");
                    conn.setRequestProperty("User-Agent","BlueStarShareDiagnostics/0.1.9");
                    conn.setRequestProperty("Accept-Language","zh-CN,zh;q=0.9");
                    int status=conn.getResponseCode();
                    if(status>=300&&status<400){
                        String location=conn.getHeaderField("Location");
                        conn.disconnect();conn=null;
                        if(location==null)throw new IOException("redirect missing location");
                        url=new java.net.URL(url,location);continue;
                    }
                    final long headers=SystemClock.elapsedRealtime()-start;
                    final int code=status;final String contentType=String.valueOf(conn.getContentType());
                    if(status!=200||!contentType.toLowerCase(Locale.ROOT).contains("text/html")){
                        runOnUiThread(()->{if(gen==httpGeneration&&!isDestroyed()){httpRunning=false;httpStatus.setText("HTTP "+code+"，未获得公开 HTML");log("HTTP_RESULT status="+code+" type="+contentType+" headers_ms="+headers);}});
                        return;
                    }
                    final String html;
                    try(InputStream in=conn.getInputStream()){html=readText(in,1500000);}
                    final long bodyMs=SystemClock.elapsedRealtime()-start;
                    // Only static page markup; do not evaluate scripts or inspect restricted/private endpoints.
                    String staticHtml=html.replaceAll("(?is)<(script|style|noscript|template|head)\\b[^>]*>.*?</\\1\\s*>"," ").replaceAll("(?is)<!--.*?-->"," ");
                    String text=android.text.Html.fromHtml(staticHtml,android.text.Html.FROM_HTML_MODE_LEGACY).toString().trim();
                    final String output=text.length()>24000?text.substring(0,24000):text;
                    runOnUiThread(()->{
                        if(gen!=httpGeneration||isDestroyed())return;
                        httpRunning=false;httpText=output;
                        httpStatus.setText("HTTP "+code+"，静态文字 "+output.length()+" 字，"+bodyMs+"ms");
                        log("HTTP_RESULT status="+code+" type="+contentType+" headers_ms="+headers+" body_ms="+bodyMs+" html_chars="+html.length()+" cap_reached="+(html.length()>=1500000));
                        log("HTTP_STATIC_TEXT chars="+output.length()+" text="+redactEvidence(output,18000));
                    });return;
                }
                throw new IOException("too many public redirects");
            }catch(Exception e){
                final String name=e.getClass().getSimpleName();
                runOnUiThread(()->{if(gen==httpGeneration&&!isDestroyed()){httpRunning=false;httpStatus.setText("HTTPS 读取失败："+name);log("HTTP_ERROR type="+name+" ms="+(SystemClock.elapsedRealtime()-start));}});
            }finally{if(conn!=null)conn.disconnect();}
        });
    }
    void showHttpText(){
        if(httpText.isEmpty()){Toast.makeText(this,"没有静态正文",Toast.LENGTH_SHORT).show();return;}
        EditText e=new EditText(this);e.setText(httpText);e.setMinLines(5);e.setMaxLines(12);
        new AlertDialog.Builder(this).setTitle("静态网页文本（请确认实际回复）").setView(e).setPositiveButton("朗读确认后的文字",(d,w)->deliverWeb(e.getText().toString(),"USER_CONFIRMED_HTTP_TEXT")).setNegativeButton("关闭",null).show();
    }

    void deliverWeb(String text,String mode){
        if(text.trim().isEmpty())return;
        webDelivered=true;webHandler.removeCallbacksAndMessages(null);
        log("WEB_EXTRACTED mode="+mode+" chars="+text.length()+" after_load_ms="+(SystemClock.elapsedRealtime()-webStart)+" after_link_ms="+(inboundAt>0?SystemClock.elapsedRealtime()-inboundAt:-1));
        webStatus.setText("已提取 "+text.length()+" 字："+mode);
        accept(text,"PUBLIC_SHARE_WEB_"+mode);
    }
    void chooseCandidate(){
        if(pageCandidates.length()==0){Toast.makeText(this,"暂无候选，试查看网页可见文本",Toast.LENGTH_LONG).show();return;}
        String[] labels=new String[pageCandidates.length()];
        for(int n=0;n<labels.length;n++){
            JSONObject c=pageCandidates.optJSONObject(n);String t=c==null?"":c.optString("text","");
            labels[n]=(n+1)+". "+(c==null?"":c.optString("kind"))+" "+t.length()+"字："+t.substring(0,Math.min(t.length(),100));
        }
        final JSONArray snapshot=pageCandidates;
        new AlertDialog.Builder(this).setTitle("选择实际千问回复").setItems(labels,(d,which)->{
            JSONObject c=snapshot.optJSONObject(which);if(c!=null)deliverWeb(c.optString("text",""),"USER_CONFIRMED_CANDIDATE");
        }).setNegativeButton("取消",null).show();
    }
    void showPageText(){
        if(pageText.trim().isEmpty()){Toast.makeText(this,"尚未读取网页文字",Toast.LENGTH_SHORT).show();return;}
        final EditText edit=new EditText(this);edit.setText(pageText);edit.setMinLines(6);edit.setMaxLines(12);
        new AlertDialog.Builder(this).setTitle("网页可见文本（请删除非回复部分）").setView(edit)
            .setPositiveButton("确认剩余文字并朗读",(d,w)->deliverWeb(edit.getText().toString(),"USER_CONFIRMED_PAGE_TEXT"))
            .setNegativeButton("关闭",null).show();
        log("WEB_PAGE_TEXT_REVIEW chars="+pageText.length());
    }
    void stopWeb(){webGeneration++;webHandler.removeCallbacksAndMessages(null);if(shareWeb!=null)shareWeb.stopLoading();webStatus.setText("网页读取已停止");log("WEB_STOP");}

    void accept(String t,String source){
        receivedAt=SystemClock.elapsedRealtime();result.setText(t);
        log("REPLY_RECEIVED source="+source+" chars="+t.length()+" preview="+t.substring(0,Math.min(180,t.length())).replace("\n"," "));
        speak(t);
    }
    void paste(){
        if(!active||!hasWindowFocus()){log("CLIPBOARD_BLOCKED_NOT_FOREGROUND");return;}
        ClipboardManager c=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
        ClipData d=c.getPrimaryClip();if(d==null||d.getItemCount()==0){log("CLIPBOARD_EMPTY");return;}
        CharSequence t=d.getItemAt(0).getText();if(t==null){log("CLIPBOARD_NO_PLAIN_TEXT");return;}handleInbound(t.toString(),"USER_PASTE");
    }
    void speak(String t){
        if(t.trim().isEmpty()){log("TTS_EMPTY");return;}
        if(!ttsReady||tts==null){log("TTS_NOT_READY");return;}
        int max=Math.min(1800,TextToSpeech.getMaxSpeechInputLength());int n=0;
        for(int p=0;p<t.length();){int e=Math.min(t.length(),p+max);if(e<t.length()&&Character.isHighSurrogate(t.charAt(e-1)))e--;String chunk=t.substring(p,e);int code=tts.speak(chunk,n==0?TextToSpeech.QUEUE_FLUSH:TextToSpeech.QUEUE_ADD,null,"qwen-"+trial+"-"+n);log("TTS_ENQUEUE chunk="+n+" chars="+chunk.length()+" code="+code);n++;p=e;}
    }
    void export(){Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/plain").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"BlueStar_Qwen_Hidden_Window_Probe_v013.txt");startActivityForResult(i,EXPORT);}
    static String readText(InputStream in,int limit)throws IOException{ByteArrayOutputStream b=new ByteArrayOutputStream();byte[] a=new byte[8192];int n;while(b.size()<limit&&(n=in.read(a,0,Math.min(a.length,limit-b.size())))!=-1)b.write(a,0,n);return new String(b.toByteArray(),StandardCharsets.UTF_8);}
    @Override protected void onActivityResult(int req,int code,Intent data){
        super.onActivityResult(req,code,data);log("ACTIVITY_RESULT request="+req+" result="+code+" has_data="+(data!=null));
        try{
            if(req==SEARCH_TEST||req==WEB_SEARCH_TEST){
                CharSequence t=data==null?null:data.getCharSequenceExtra(Intent.EXTRA_TEXT);
                log("SEARCH_TEST_CALLBACK request="+req+" result="+code+" has_data="+(data!=null)+" text_chars="+(t==null?0:t.length()));
                return;
            }
            if(req==MULTI_RESULT){
                CharSequence t=data==null?null:data.getCharSequenceExtra(Intent.EXTRA_TEXT);
                log("MULTI_CALLBACK result="+code+" has_data="+(data!=null)+" text_chars="+(t==null?0:t.length()));
                if(t!=null&&t.length()>0)handleInbound(t.toString(),"MULTI_ACTIVITY_RESULT");return;
            }
            if(req==PICK_MULTI){
                if(code!=RESULT_OK||data==null||data.getData()==null){cameraSendDeadline=0;pendingMultiple=false;log("MULTI_PICK_CANCEL");return;}
                importPhoto(data.getData());pendingMultiple=true;cameraSendDeadline=SystemClock.elapsedRealtime()+5000;maybeSendCameraPrompt();return;
            }
            if(req==PICK_PROMPT){
                if(code!=RESULT_OK||data==null||data.getData()==null){cameraSendDeadline=0;log("ALBUM_PROMPT_CANCEL");return;}
                importPhoto(data.getData());log("ALBUM_PROMPT_CAPTURE bytes="+photo.length());
                cameraSendDeadline=SystemClock.elapsedRealtime()+5000;maybeSendCameraPrompt();return;
            }
            if(req==SHARE_RESULT){
                CharSequence t=data==null?null:data.getCharSequenceExtra(Intent.EXTRA_TEXT);log("SHARE_CALLBACK chars="+(t==null?0:t.length())+" action="+(data==null?"none":data.getAction())+" type="+(data==null?"none":data.getType())+" has_uri="+(data!=null&&data.getData()!=null)+" result_code="+code);
                if(t!=null&&t.length()>0)handleInbound(t.toString(),"ACTIVITY_RESULT");return;
            }
            if(req==CAMERA_PROMPT){
                if(code!=RESULT_OK){cameraSendDeadline=0;log("CAMERA_PROMPT_CANCEL user_cancelled=true");return;}
                if(cameraFile==null||!cameraFile.isFile()||cameraFile.length()==0){cameraSendDeadline=0;log("CAMERA_PROMPT_EMPTY");Toast.makeText(this,"没有获得拍摄照片",Toast.LENGTH_SHORT).show();return;}
                photo=cameraFile;mime="image/jpeg";refreshPhoto();
                log("CAMERA_PROMPT_CAPTURE bytes="+photo.length());
                cameraSendDeadline=SystemClock.elapsedRealtime()+5000;
                maybeSendCameraPrompt();return;
            }
            if(code!=RESULT_OK)return;
            if(req==PICK&&data!=null&&data.getData()!=null)importPhoto(data.getData());
            if(req==CAMERA&&cameraFile!=null&&cameraFile.length()>0){photo=cameraFile;mime="image/jpeg";refreshPhoto();log("CAMERA_CAPTURE bytes="+photo.length());}
            if(req==EXPORT&&data!=null&&data.getData()!=null){try(OutputStream out=getContentResolver().openOutputStream(data.getData())){if(out==null)throw new IOException("export stream null");out.write((history.toString()
             +"\\nHIDDEN_PROBE_METADATA\\n"
             +sendPrefs().getString("hidden_probe_trace","NO_PROBE_TRACE")
             +"\\nprobe_status="+sendPrefs().getString("hidden_probe_status","NOT_STARTED")
             +"\\nblueStar_foreground="+sendPrefs().getBoolean("hidden_probe_bluestar_foreground",false)
             +"\\nqwen_seen_after_return="+sendPrefs().getInt("hidden_probe_qwen_seen_after_return",0)
             +"\\nanswer_changes_after_return="+sendPrefs().getInt("hidden_probe_answer_changes_after_return",0)
             +"\\nANSWER_AND_SPEECH_METADATA\\n"
             +sendPrefs().getString("answer_trace","NO_ANSWER_TRACE")
             +"\\nspeech_status="+sendPrefs().getString("speech_status","NOT_STARTED")
             +"\\nspeech_chunks="+sendPrefs().getInt("speech_chunks",0)
             +"\\nspeech_first_start_ms="+sendPrefs().getLong("speech_first_start_ms",-1L)
             +"\\nNO_ANSWER_TEXT_IN_EXPORTED_LOG\\n").getBytes(StandardCharsets.UTF_8));}Toast.makeText(this,"诊断日志已保存",Toast.LENGTH_SHORT).show();}
        }catch(Exception e){log("RESULT_ERROR "+e);}
    }
}
