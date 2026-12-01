package com.vobich.bluestar.freshreader;

import android.app.Activity;
import android.content.*;
import android.content.pm.ResolveInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.speech.tts.TextToSpeech;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.webkit.*;
import android.widget.*;
import androidx.core.content.FileProvider;
import java.io.*;
import java.util.*;
import java.util.regex.*;
import org.json.*;

/** All-new native home, Qwen sharing and public reply reading. No old LabActivity dependency. */
public final class MainActivity extends Activity {
    static final int PICK=101, CAMERA=102;
    static final String QWEN="com.aliyun.tongyi";
    static final Pattern PUBLIC_LINK=Pattern.compile("https://qianwen\\.my\\.cn/share/chat/[A-Za-z0-9_-]+(?:\\?[^\\s<>\\\"']*)?");
    static final String SCAN_JS="""
        (function() {
          const list=[];
          for(const e of document.querySelectorAll('.answer-common-card .markdown-pc-special-class')){
            if(!e.getClientRects().length)continue;
            const s=getComputedStyle(e);
            if(s.display==='none'||s.visibility==='hidden'||!e.closest('.answer-common-card')||e.closest('[class*=question]'))continue;
            const v=(e.innerText||'').trim();
            if(v)list.push({text:v.slice(0,80000),length:v.length,truncated:v.length>80000});
          }
          return JSON.stringify({ready:document.readyState,path:location.pathname,exact:list});
        })()
        """;
    final Handler handler=new Handler(Looper.getMainLooper());
    final StringBuilder trace=new StringBuilder();
    LinearLayout layout;
    TextView status,answer;
    EditText linkInput;
    WebView web;
    TextToSpeech tts;
    boolean ttsReady=false, pageFinished=false, delivered=false, pageFailed=false;
    String pendingSpeech,expectedPath="",lastCandidate="";
    Uri cameraUri;
    long webStarted;
    int generation=0,stableCount=0;

    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        if(b!=null&&b.getString("photo_uri")!=null)cameraUri=Uri.parse(b.getString("photo_uri"));
        setTitle("蓝星重做版");
        ScrollView sc=new ScrollView(this);
        layout=new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(16),dp(16),dp(16),dp(20));
        sc.setFillViewport(true);sc.addView(layout);setContentView(sc);
        TextView title=label("蓝星重做版 0.2.0",24);
        title.setAccessibilityHeading(true);
        label("全新原生安卓程序。请先让保益悦听朗读标题和下方按钮。",17);
        status=label("准备就绪",17);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        btn("读屏测试按钮",()->{status.setText("读屏按钮已经点击");log("BUTTON_OK");});
        btn("拍照识别",this::camera);
        btn("相册选图",this::pick);
        label("请在千问手动发送图片；收到回答后，把千问公开分享链接发回蓝星。",16);
        linkInput=new EditText(this);
        linkInput.setSingleLine(true);
        linkInput.setHint("千问公开分享链接");
        linkInput.setContentDescription("千问公开分享链接输入框");
        layout.addView(linkInput,new LinearLayout.LayoutParams(-1,dp(54)));
        btn("读取分享链接",()->receiveText(linkInput.getText().toString(),"manual"));
        btn("手动粘贴并朗读",this::paste);
        label("识别文字",19).setAccessibilityHeading(true);
        answer=label("尚无识别结果",18);
        answer.setTextIsSelectable(true);
        btn("朗读识别文字",()->speak(answer.getText().toString()));
        btn("停止朗读",()->{pendingSpeech=null;if(tts!=null)tts.stop();status.setText("已停止朗读");});
        btn("分享诊断记录",this::shareLog);
        String saved=getPreferences(MODE_PRIVATE).getString("answer","");
        if(!saved.isEmpty())answer.setText(saved);
        log("FRESH_SESSION model="+Build.MODEL+" sdk="+Build.VERSION.SDK_INT+" package="+getPackageName());
        logA11y("CREATE");
        inbound(getIntent());
    }
    int dp(int v){return (int)(getResources().getDisplayMetrics().density*v+0.5f);}
    TextView label(String s,int size){
        TextView t=new TextView(this);
        t.setText(s);t.setTextSize(size);t.setPadding(0,dp(7),0,dp(9));
        layout.addView(t,new LinearLayout.LayoutParams(-1,-2));return t;
    }
    void btn(String text,Runnable action){
        Button b=new Button(this);b.setAllCaps(false);b.setText(text);
        b.setOnClickListener(v->{try{action.run();}catch(Exception e){status.setText("操作失败："+e.getClass().getSimpleName());log("ACTION_ERROR "+e.getClass().getSimpleName());}});
        layout.addView(b,new LinearLayout.LayoutParams(-1,dp(58)));
    }
    void log(String s){
        trace.append(SystemClock.elapsedRealtime()).append(" ").append(s).append('\n');
        if(trace.length()>48000)trace.delete(0,16000);
    }
    void logA11y(String stage){
        AccessibilityManager a=(AccessibilityManager)getSystemService(ACCESSIBILITY_SERVICE);
        log("A11Y stage="+stage+" enabled="+(a!=null&&a.isEnabled())
                +" spoken_services="+(a==null?0:a.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_SPOKEN).size())
                +" touch_exploration="+(a!=null&&a.isTouchExplorationEnabled())+" window_focus="+hasWindowFocus());
    }
    @Override protected void onResume(){super.onResume();logA11y("RESUME");}
    @Override public void onWindowFocusChanged(boolean b){super.onWindowFocusChanged(b);logA11y(b?"FOCUS_TRUE":"FOCUS_FALSE");}
    @Override protected void onNewIntent(Intent i){super.onNewIntent(i);setIntent(i);inbound(i);}
    void inbound(Intent i){
        if(i!=null&&Intent.ACTION_SEND.equals(i.getAction())&&"text/plain".equals(i.getType())){
            CharSequence text=i.getCharSequenceExtra(Intent.EXTRA_TEXT);
            if(text!=null)receiveText(text.toString(),"share");
        }
    }
    void receiveText(String raw,String origin){
        String s=raw==null?"":raw.trim();
        log("INBOUND "+origin+" chars="+s.length());
        Matcher matcher=PUBLIC_LINK.matcher(s);
        if(matcher.find()){
            String url=matcher.group();
            if(valid(Uri.parse(url))){linkInput.setText(url);readPage(url);return;}
        }
        if(s.isEmpty()){status.setText("请提供文字或千问公开链接");return;}
        if(s.startsWith("https://")||s.startsWith("http://")){status.setText("不是支持的千问公开分享链接");return;}
        accept(s,"direct_text");
    }
    static boolean valid(Uri u){
        return u!=null&&"https".equalsIgnoreCase(u.getScheme())&&"qianwen.my.cn".equalsIgnoreCase(u.getHost())
            &&u.getUserInfo()==null&&(u.getPort()==-1||u.getPort()==443)
            &&u.getPath()!=null&&u.getPath().matches("/share/chat/[A-Za-z0-9_-]+/?");
    }
    void pick(){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.setType("image/*");i.addCategory(Intent.CATEGORY_OPENABLE);
        log("PICK_OPEN");startActivityForResult(i,PICK);
    }
    void camera(){
        try{
            File folder=new File(getCacheDir(),"outgoing");
            if(!folder.exists()&&!folder.mkdirs())throw new IOException("cache folder");
            File file=File.createTempFile("photo_",".jpg",folder);
            cameraUri=FileProvider.getUriForFile(this,getPackageName()+".files",file);
            Intent i=new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            i.putExtra(MediaStore.EXTRA_OUTPUT,cameraUri);
            i.setClipData(ClipData.newRawUri("camera",cameraUri));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            log("CAMERA_OPEN");startActivityForResult(i,CAMERA);
        }catch(Exception e){status.setText("不能打开相机："+e.getClass().getSimpleName());}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(result!=RESULT_OK){status.setText("已取消图片操作");return;}
        Uri uri=request==CAMERA?cameraUri:(request==PICK&&data!=null?data.getData():null);
        if(uri==null){status.setText("未取得图片");return;}
        sharePhoto(uri);
    }
    void sharePhoto(Uri uri){
        Intent send=new Intent(Intent.ACTION_SEND);
        send.setPackage(QWEN);send.setType("image/*");
        send.putExtra(Intent.EXTRA_STREAM,uri);
        send.setClipData(ClipData.newRawUri("photo",uri));
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        List<ResolveInfo> apps=getPackageManager().queryIntentActivities(send,PackageManager.MATCH_DEFAULT_ONLY);
        if(apps.isEmpty()){status.setText("没有找到可以接收图片的千问应用");log("NO_QWEN_TARGET");return;}
        try{status.setText("图片已交给千问，请手动发送");log("QWEN_SHARE");startActivity(send);}
        catch(Exception e){status.setText("分享失败："+e.getClass().getSimpleName());}
    }
    void paste(){
        ClipboardManager cm=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
        if(cm==null||!cm.hasPrimaryClip()||cm.getPrimaryClip().getItemCount()==0){
            status.setText("剪贴板没有内容");return;
        }
        CharSequence t=cm.getPrimaryClip().getItemAt(0).coerceToText(this);
        receiveText(t==null?"":t.toString(),"manual_paste");
    }
    void prepareWeb(){
        if(web!=null)return;
        web=new WebView(this);
        WebSettings opt=web.getSettings();
        opt.setJavaScriptEnabled(true);opt.setDomStorageEnabled(true);
        opt.setAllowFileAccess(false);opt.setAllowContentAccess(false);
        opt.setAllowFileAccessFromFileURLs(false);opt.setAllowUniversalAccessFromFileURLs(false);
        opt.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        opt.setJavaScriptCanOpenWindowsAutomatically(false);opt.setSupportMultipleWindows(false);
        opt.setGeolocationEnabled(false);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web,false);
        web.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        web.setWebChromeClient(new WebChromeClient(){
            @Override public void onPermissionRequest(PermissionRequest request){request.deny();}
        });
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView w,WebResourceRequest r){
                return r.isForMainFrame()&&!valid(r.getUrl());
            }
            @Override public void onPageStarted(WebView w,String url,android.graphics.Bitmap icon){
                if(!valid(Uri.parse(url))){pageFailed=true;w.stopLoading();status.setText("网页跳转已阻止");}
            }
            @Override public void onPageFinished(WebView w,String url){
                if(valid(Uri.parse(url))&&expectedPath.equals(Uri.parse(url).getPath()))pageFinished=true;
            }
            @Override public void onReceivedError(WebView w,WebResourceRequest r,WebResourceError e){
                if(r.isForMainFrame()){pageFailed=true;status.setText("千问网页读取失败");}
            }
            @Override public void onReceivedHttpError(WebView w,WebResourceRequest r,WebResourceResponse e){
                if(r.isForMainFrame()){pageFailed=true;status.setText("千问网页访问错误："+e.getStatusCode());}
            }
            @Override public void onReceivedSslError(WebView w,SslErrorHandler h,android.net.http.SslError e){
                h.cancel();pageFailed=true;status.setText("网页证书有误，已停止读取");
            }
        });
        // Never created on startup. Only attach after a public link is explicitly supplied.
        layout.addView(web,new LinearLayout.LayoutParams(-1,dp(360)));
    }
    void readPage(String url){
        prepareWeb();
        generation++;int id=generation;handler.removeCallbacksAndMessages(null);
        pageFinished=false;pageFailed=false;delivered=false;stableCount=0;lastCandidate="";
        webStarted=SystemClock.elapsedRealtime();expectedPath=Uri.parse(url).getPath();
        status.setText("正在读取千问公开分享回复");
        log("WEB_BEGIN path_redacted=true");
        web.stopLoading();web.loadUrl(url);
        handler.postDelayed(()->poll(id),500);
    }
    void poll(int id){
        if(id!=generation||web==null||pageFailed||delivered||isDestroyed())return;
        if(SystemClock.elapsedRealtime()-webStarted>30000){
            status.setText("30 秒未找到唯一完整回复；可重试或手动分享文字");log("WEB_TIMEOUT");return;
        }
        Uri current=web.getUrl()==null?null:Uri.parse(web.getUrl());
        if(!pageFinished||!valid(current)||!expectedPath.equals(current.getPath())){
            handler.postDelayed(()->poll(id),350);return;
        }
        web.evaluateJavascript(SCAN_JS,raw->{
            if(id!=generation||pageFailed||delivered||isDestroyed())return;
            try{
                Object parsed=new JSONTokener(raw==null?"null":raw).nextValue();
                if(parsed instanceof String){
                    JSONObject data=new JSONObject((String)parsed);
                    if(expectedPath.equals(data.optString("path"))){
                        JSONArray items=data.optJSONArray("exact");String candidate="";
                        if(items!=null&&items.length()==1){
                            JSONObject item=items.optJSONObject(0);
                            if(item!=null&&!item.optBoolean("truncated")){
                                candidate=item.optString("text","").trim();
                                if(candidate.length()!=item.optInt("length",-1))candidate="";
                            }
                        }
                        if(!candidate.isEmpty()&&"complete".equals(data.optString("ready"))){
                            stableCount=candidate.equals(lastCandidate)?stableCount+1:1;lastCandidate=candidate;
                            if(stableCount>=2){delivered=true;accept(candidate,"QWEN_ANSWER_CARD");return;}
                        }else{stableCount=0;lastCandidate="";}
                    }
                }
            }catch(Exception e){log("WEB_PARSE_ERROR "+e.getClass().getSimpleName());}
            handler.postDelayed(()->poll(id),350);
        });
    }
    void accept(String s,String mode){
        String result=s==null?"":s.trim();
        if(result.isEmpty())return;
        answer.setText(result);getPreferences(MODE_PRIVATE).edit().putString("answer",result).apply();
        status.setText("已收到识别文字 "+result.length()+" 字");
        log("RESULT_ACCEPTED mode="+mode+" length="+result.length());
        speak(result);
    }
    void speak(String value){
        String s=value==null?"":value.trim();
        if(s.isEmpty()||"尚无识别结果".equals(s)){status.setText("没有可朗读的内容");return;}
        pendingSpeech=s;
        if(tts==null){
            log("TTS_LAZY_CREATE");
            tts=new TextToSpeech(this,code->{
                ttsReady=code==TextToSpeech.SUCCESS;
                if(!ttsReady){status.setText("手机语音引擎初始化失败");return;}
                tts.setLanguage(Locale.SIMPLIFIED_CHINESE);doSpeak();
            });
        }else if(ttsReady)doSpeak();
    }
    void doSpeak(){
        if(tts==null||!ttsReady||pendingSpeech==null||pendingSpeech.isEmpty())return;
        String s=pendingSpeech;pendingSpeech=null;
        tts.speak(s,TextToSpeech.QUEUE_FLUSH,null,"fresh-"+SystemClock.elapsedRealtime());
        status.setText("正在朗读识别结果");log("TTS_SPEAK chars="+s.length());
    }
    void shareLog(){
        logA11y("SHARE");
        Intent i=new Intent(Intent.ACTION_SEND);i.setType("text/plain");
        i.putExtra(Intent.EXTRA_TEXT,"BlueStar Fresh v0.2.0\n"+trace);
        startActivity(Intent.createChooser(i,"分享诊断日志"));
    }
    @Override protected void onSaveInstanceState(Bundle b){
        super.onSaveInstanceState(b);
        if(cameraUri!=null)b.putString("photo_uri",cameraUri.toString());
    }
    @Override protected void onDestroy(){
        generation++;handler.removeCallbacksAndMessages(null);
        if(web!=null){web.stopLoading();web.destroy();}
        if(tts!=null){tts.stop();tts.shutdown();}
        super.onDestroy();
    }
}
