package com.vobich.bluestar.qwenbridge;

import android.app.Activity;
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
    static final int PICK=101, CAMERA=102, EXPORT=103, SHARE_RESULT=104;
    static final String DEFAULT_PKG="com.aliyun.tongyi";
    static final String DEFAULT_PROMPT="请准确识别图片中的全部可见文字，按自然阅读顺序原样输出，不要解释、总结、补写或添加标题。";
    final StringBuilder history=new StringBuilder();
    EditText target,prompt,result;
    TextView photoStatus,logView;
    File photo,cameraFile;
    String mime="image/jpeg";
    TextToSpeech tts;
    boolean ttsReady=false;
    long sentAt=0, receivedAt=0;
    int trial=0;
    boolean active=false;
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
        label(root,"蓝星千问通信实验室 0.1.0");
        label(root,"独立实验 · 无无障碍 · 无网络权限 · 不读取后台剪贴板");
        label(root,"目标应用包名");
        target=new EditText(this);target.setSingleLine(true);target.setText(getPreferences(0).getString("target",DEFAULT_PKG));root.addView(target);
        button(root,"1. 检查千问公开接口",()->probe());
        photoStatus=label(root,"尚未选择图片");refreshPhoto();
        button(root,"2. 相册选择原图",()->pick());
        button(root,"2. 调用系统相机拍照",()->camera());
        label(root,"预设提示词");
        prompt=new EditText(this);prompt.setText(getPreferences(0).getString("prompt",DEFAULT_PROMPT));prompt.setMinLines(2);root.addView(prompt);
        button(root,"3A. 仅分享图片给千问",()->share(false,false));
        button(root,"3B. 图片 + 提示词一起分享",()->share(true,false));
        button(root,"3C. 图片 + 提示词（测试返回回调）",()->share(true,true));
        button(root,"3D. 仅分享提示词",()->shareText());
        label(root,"手动记录千问界面实际表现（返回本实验室后点击）");
        for(String s:new String[]{"图片已出现","提示词已出现","需手动点击发送","已自动发送","返回蓝星后千问仍在生成","返回蓝星后生成中断","千问回复支持文字分享","千问回复仅支持复制","千问无文字分享/复制"})button(root,s,()->log("USER_OBSERVATION "+s));
        label(root,"千问回复（文字分享自动接收；或手动复制后在本页粘贴）");
        result=new EditText(this);result.setMinLines(4);result.setHint("等待文字分享，或长按粘贴");root.addView(result);
        button(root,"4A. 粘贴剪贴板并朗读（手动触发）",()->paste());
        button(root,"4B. 朗读当前文字",()->speak(result.getText().toString()));
        button(root,"停止朗读",()->{if(tts!=null)tts.stop();log("TTS_STOP");});
        button(root,"5. 导出完整诊断 TXT",()->export());
        button(root,"清空诊断记录",()->{history.setLength(0);log("LOG_RESET");});
        logView=label(root,"");logView.setTextIsSelectable(true);
        log("SESSION sdk="+Build.VERSION.SDK_INT+" model="+Build.MODEL+" version=0.1.0");
        tts=new TextToSpeech(this,status->{
            ttsReady=status==TextToSpeech.SUCCESS;
            if(ttsReady){int lang=tts.setLanguage(Locale.SIMPLIFIED_CHINESE);log("TTS_INIT lang="+lang);}
            else log("TTS_INIT_FAILED "+status);
            if(ttsReady&&result.length()>0&&receivedAt>0)speak(result.getText().toString());
        });
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener(){
            public void onStart(String id){runOnUiThread(()->log("TTS_ON_START id="+id+" after_receive_ms="+(receivedAt>0?SystemClock.elapsedRealtime()-receivedAt:-1)));}
            public void onDone(String id){runOnUiThread(()->log("TTS_ON_DONE id="+id));}
            public void onError(String id){runOnUiThread(()->log("TTS_ON_ERROR id="+id));}
        });
        receive(getIntent(),"onCreate");
    }
    @Override protected void onNewIntent(Intent i){super.onNewIntent(i);setIntent(i);receive(i,"onNewIntent");}
    @Override protected void onResume(){super.onResume();active=true;log("LIFECYCLE RESUME");}
    @Override protected void onPause(){active=false;log("LIFECYCLE PAUSE");super.onPause();}
    @Override protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);if(photo!=null)b.putString("photo",photo.getAbsolutePath());if(cameraFile!=null)b.putString("camera",cameraFile.getAbsolutePath());b.putString("mime",mime);b.putLong("sentAt",sentAt);b.putInt("trial",trial);}
    @Override protected void onDestroy(){if(tts!=null){tts.stop();tts.shutdown();}super.onDestroy();}
    TextView label(LinearLayout root,String s){TextView t=new TextView(this);t.setTextSize(16);t.setText(s);root.addView(t);return t;}
    void button(LinearLayout root,String s,Runnable r){Button b=new Button(this);b.setAllCaps(false);b.setText(s);b.setOnClickListener(v->{try{r.run();}catch(Exception e){log("ERROR "+e.getClass().getSimpleName()+": "+e.getMessage());Toast.makeText(this,"操作失败："+e.getMessage(),Toast.LENGTH_LONG).show();}});root.addView(b);}
    void log(String s){
        String line="wall="+System.currentTimeMillis()+" elapsed="+SystemClock.elapsedRealtime()+" trial="+trial+" since_send_ms="+(sentAt>0?SystemClock.elapsedRealtime()-sentAt:-1)+" "+s+"\n";
        history.append(line);
        if(logView!=null){int start=Math.max(0,history.length()-12000);logView.setText(history.substring(start));}
        try(FileOutputStream out=openFileOutput("diagnostics.txt",MODE_PRIVATE)){out.write(history.toString().getBytes(StandardCharsets.UTF_8));}catch(Exception ignored){}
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
    void shareText(){savePrefs();trial++;sentAt=SystemClock.elapsedRealtime();receivedAt=0;Intent i=sendIntent("text/plain").putExtra(Intent.EXTRA_TEXT,prompt.getText().toString());log("SEND_TEXT_ONLY chars="+prompt.length());startActivity(i);}
    void receive(Intent i,String source){
        if(i==null||!Intent.ACTION_SEND.equals(i.getAction()))return;
        CharSequence cs=i.getCharSequenceExtra(Intent.EXTRA_TEXT);
        String t=cs==null?"":cs.toString();
        log("INBOUND_SHARE source="+source+" mime="+i.getType()+" chars="+t.length()+" has_stream="+i.hasExtra(Intent.EXTRA_STREAM));
        if(!t.isEmpty())accept(t,"ACTION_SEND");
        else log("INBOUND_NO_TEXT (link/file-only shares are not automatically fetched)");
        setIntent(new Intent(this,LabActivity.class));
    }
    void accept(String t,String source){
        receivedAt=SystemClock.elapsedRealtime();result.setText(t);
        log("REPLY_RECEIVED source="+source+" chars="+t.length()+" preview="+t.substring(0,Math.min(180,t.length())).replace("\n"," "));
        speak(t);
    }
    void paste(){
        if(!active||!hasWindowFocus()){log("CLIPBOARD_BLOCKED_NOT_FOREGROUND");return;}
        ClipboardManager c=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
        ClipData d=c.getPrimaryClip();if(d==null||d.getItemCount()==0){log("CLIPBOARD_EMPTY");return;}
        CharSequence t=d.getItemAt(0).getText();if(t==null){log("CLIPBOARD_NO_PLAIN_TEXT");return;}accept(t.toString(),"USER_PASTE");
    }
    void speak(String t){
        if(t.trim().isEmpty()){log("TTS_EMPTY");return;}
        if(!ttsReady||tts==null){log("TTS_NOT_READY");return;}
        int max=Math.min(1800,TextToSpeech.getMaxSpeechInputLength());int n=0;
        for(int p=0;p<t.length();){int e=Math.min(t.length(),p+max);if(e<t.length()&&Character.isHighSurrogate(t.charAt(e-1)))e--;String chunk=t.substring(p,e);int code=tts.speak(chunk,n==0?TextToSpeech.QUEUE_FLUSH:TextToSpeech.QUEUE_ADD,null,"qwen-"+trial+"-"+n);log("TTS_ENQUEUE chunk="+n+" chars="+chunk.length()+" code="+code);n++;p=e;}
    }
    void export(){Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/plain").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"BlueStar_Qwen_Bridge_Diagnostics.txt");startActivityForResult(i,EXPORT);}
    static String readText(InputStream in,int limit)throws IOException{ByteArrayOutputStream b=new ByteArrayOutputStream();byte[] a=new byte[8192];int n;while(b.size()<limit&&(n=in.read(a,0,Math.min(a.length,limit-b.size())))!=-1)b.write(a,0,n);return new String(b.toByteArray(),StandardCharsets.UTF_8);}
    @Override protected void onActivityResult(int req,int code,Intent data){
        super.onActivityResult(req,code,data);log("ACTIVITY_RESULT request="+req+" result="+code+" has_data="+(data!=null));
        try{
            if(req==SHARE_RESULT){
                CharSequence t=data==null?null:data.getCharSequenceExtra(Intent.EXTRA_TEXT);log("SHARE_CALLBACK chars="+(t==null?0:t.length())+" action="+(data==null?"none":data.getAction()));
                if(t!=null&&t.length()>0)accept(t.toString(),"ACTIVITY_RESULT");return;
            }
            if(code!=RESULT_OK)return;
            if(req==PICK&&data!=null&&data.getData()!=null)importPhoto(data.getData());
            if(req==CAMERA&&cameraFile!=null&&cameraFile.length()>0){photo=cameraFile;mime="image/jpeg";refreshPhoto();log("CAMERA_CAPTURE bytes="+photo.length());}
            if(req==EXPORT&&data!=null&&data.getData()!=null){try(OutputStream out=getContentResolver().openOutputStream(data.getData())){if(out==null)throw new IOException("export stream null");out.write(history.toString().getBytes(StandardCharsets.UTF_8));}Toast.makeText(this,"诊断日志已保存",Toast.LENGTH_SHORT).show();}
        }catch(Exception e){log("RESULT_ERROR "+e);}
    }
}
