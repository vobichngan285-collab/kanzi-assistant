package com.vobich.bluestar.vivoprobe;

import android.app.Activity;
import android.content.Intent;
import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.Looper;
import android.os.IBinder;
import android.content.pm.*;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.widget.*;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Foreground, user-triggered bounded connection diagnostic. No model invocation or payload. */
public final class ProbeActivity extends Activity {
    private static final int SAVE=1001;
    private final Handler main=new Handler(Looper.getMainLooper());
    private static final String PKG="com.vivo.aiservice";
    private static final String[] TARGETS={
        "com.vivo.aiservice.jovikit.cv.JovikitCvService",
        "com.vivo.aiservice.jovikit.nlp.JovikitNlpService"
    };
    private static final long TIMEOUT_MS=10000L;
    private static final String[] DESCRIPTORS={"com.vivo.aiservice.jovikit.cv.ICVRequest","com.vivo.aiservice.jovikit.nlp.INLPRequest"};
    private ApplicationInfo verifiedApp;
    private boolean startedOnce;
    private Session active;
    private StringBuilder trace;
    private int index;
    private boolean running;
    private static final class Session {
        ServiceConnection connection;
        boolean bound,queryStarted;
        volatile boolean done;
        Runnable timeout;
        long started;
    }
    private TextView output;
    private Button scan,save;
    private String report="",exportSnapshot="";
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        ScrollView scroll=new ScrollView(this);
        LinearLayout body=new LinearLayout(this);body.setOrientation(LinearLayout.VERTICAL);
        int pad=(int)(16*getResources().getDisplayMetrics().density);body.setPadding(pad,pad,pad,pad);
        scroll.addView(body);setContentView(scroll);
        TextView title=new TextView(this);title.setText("蓝星 vivo JoviKit 能力查询 0.0.6");title.setTextSize(22);body.addView(title);
        TextView help=new TextView(this);help.setText("仅查询已验证的两个 JoviKit 服务。检查原厂 Stub 的公开方法声明，仅选取标准入口或唯一精确签名的公开静态工厂，以本应用身份调用无参数 getServiceInfo。不是官方 SDK 集成；拒绝或代理不可用即停止对应查询。不发送图片、提示词、模型请求，不访问受保护服务。建议开启飞行模式并关闭 Wi-Fi。");help.setTextSize(16);body.addView(help);
        scan=new Button(this);scan.setText("开始能力查询");body.addView(scan);
        save=new Button(this);save.setText("导出诊断日志");save.setEnabled(false);body.addView(save);
        output=new TextView(this);output.setText("尚未探测");output.setTextIsSelectable(true);output.setTextSize(14);body.addView(output);
        scan.setOnClickListener(v->startScan());
        save.setOnClickListener(v->{exportSnapshot=report;Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain").putExtra(Intent.EXTRA_TITLE,"BlueStar_Vivo_BlueLM_Probe_0.0.6.txt");startActivityForResult(i,SAVE);});
    }
    private void append(String s){trace.append(s).append('\n');output.setText(trace.toString());}
    private void startScan(){
        if(running||startedOnce)return;
        startedOnce=true;
        running=true;index=0;trace=new StringBuilder();
        scan.setEnabled(false);save.setEnabled(false);
        append("BLUESTAR_VIVO_JOVIKIT_PROBE=0.0.6");
        append("MODEL="+clean(Build.MODEL)+" ANDROID="+clean(Build.VERSION.RELEASE)+" SDK="+Build.VERSION.SDK_INT);
        append("OEM_PUBLIC_FACTORY_SIGNATURE_CHECK_GETSERVICEINFO_ONLY; NO_MODEL_CALL; NO_PAYLOAD; NO_INTERNET_PERMISSION");
        try{
            PackageInfo p=getPackageManager().getPackageInfo(PKG,0);
            if((p.applicationInfo.flags&(ApplicationInfo.FLAG_SYSTEM|ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))==0){
                append("REJECT_NON_SYSTEM_PACKAGE");finishRun();return;
            }
            append("PACKAGE="+PKG+" VERSION="+clean(p.versionName)+" ENABLED="+p.applicationInfo.enabled);
            if(!"2.3.65.52".equals(p.versionName)){append("VERSION_CHANGED_STOP");finishRun();return;}
            verifiedApp=p.applicationInfo;
        }catch(Exception e){append("PACKAGE_UNAVAILABLE "+e.getClass().getSimpleName());finishRun();return;}
        next();
    }
    private void next(){
        if(!running)return;
        if(index>=TARGETS.length){finishRun();return;}
        final int current=index++;
        String target=TARGETS[current];
        final String expected=DESCRIPTORS[current];
        ComponentName component=new ComponentName(PKG,target);
        append("\nTARGET="+target);
        try{
            ServiceInfo s=getPackageManager().getServiceInfo(component,PackageManager.MATCH_DISABLED_COMPONENTS);
            append("EXPORTED="+s.exported+" ENABLED="+s.enabled+" PERMISSION="+permission(getPackageManager(),s.permission));
            if(!s.exported||!s.enabled||!s.applicationInfo.enabled||s.permission!=null&&!s.permission.isEmpty()){
                append("SKIPPED_NOT_PUBLIC_WITHOUT_DECLARED_PERMISSION");main.post(this::next);return;
            }
        }catch(Exception e){append("METADATA_FAILED "+e.getClass().getSimpleName());main.post(this::next);return;}
        final Session t=new Session();
        active=t;t.started=SystemClock.elapsedRealtime();
        t.connection=new ServiceConnection(){
            @Override public void onServiceConnected(ComponentName n,IBinder binder){
                if(active!=t||t.done)return;
                if(!component.equals(n)||binder==null){complete(t,"UNEXPECTED_CONNECTION_OR_NULL");return;}
                append("CONNECTED elapsed_ms="+(SystemClock.elapsedRealtime()-t.started)+" binder_alive="+binder.isBinderAlive());
                if(t.queryStarted)return;
                t.queryStarted=true;
                Thread query=new Thread(()->{
                    String state;
                    try{
                        if(t.done)return;
                        String actual=binder.getInterfaceDescriptor();
                        if(!expected.equals(actual))state="DESCRIPTOR_MISMATCH";
                        else state=CapabilityReader.query(verifiedApp,binder,expected,()->!t.done);
                    }catch(Exception|LinkageError e){state="QUERY_FAILED "+e.getClass().getSimpleName();}
                    final String result=state;
                    main.post(()->{if(active==t&&!t.done)complete(t,result);});
                },"JoviKitCapability");
                query.setDaemon(true);query.start();
            }
            @Override public void onServiceDisconnected(ComponentName n){complete(t,"DISCONNECTED");}
            @Override public void onBindingDied(ComponentName n){complete(t,"BINDING_DIED");}
            @Override public void onNullBinding(ComponentName n){complete(t,"NULL_BINDING");}
        };
        t.timeout=()->complete(t,"TIMEOUT_STOP_NO_RETRY");
        main.postDelayed(t.timeout,TIMEOUT_MS);
        try{
            t.bound=bindService(new Intent().setComponent(component),t.connection,Context.BIND_AUTO_CREATE);
            append("BIND_RETURN="+t.bound);
            if(!t.bound)complete(t,"BIND_REJECTED");
        }catch(SecurityException e){complete(t,"SECURITY_DENIED");}
        catch(Exception e){complete(t,"BIND_FAILED "+e.getClass().getSimpleName());}
    }
    private void release(Session t){
        t.done=true;main.removeCallbacks(t.timeout);
        if(t.bound){
            t.bound=false;
            try{unbindService(t.connection);append("UNBOUND");}
            catch(Exception e){append("UNBIND_FAILED "+e.getClass().getSimpleName());}
        }
        if(active==t)active=null;
    }
    private void complete(Session t,String result){
        if(active!=t||t.done)return;
        append("RESULT="+result+" elapsed_ms="+(SystemClock.elapsedRealtime()-t.started));
        release(t);
        if(result.startsWith("TIMEOUT")||result.startsWith("SECURITY_DENIED")||result.startsWith("DISCONNECTED")||result.startsWith("BINDING_DIED")){finishRun();return;}
        main.post(this::next);
    }
    private void finishRun(){
        running=false;
        append("\nEND: getServiceInfo is capability metadata only; no model inference, offline proof or SDK support is established. Reopen app for another run.");
        report=trace.toString();scan.setEnabled(false);save.setEnabled(true);
    }
    @Override protected void onStop(){
        if(running){
            running=false;main.removeCallbacksAndMessages(null);
            if(active!=null)release(active);
            append("CANCELLED_ACTIVITY_NOT_VISIBLE");finishRun();
        }
        super.onStop();
    }
    private static String clean(CharSequence v){
        if(v==null)return "-";
        String s=v.toString().replace('\n',' ').replace('\r',' ').replace('\t',' ');
        return s.length()>240?s.substring(0,240):s;
    }
    private String permission(PackageManager pm,String p){
        if(p==null||p.isEmpty())return "none-declared";
        try{
            PermissionInfo info=pm.getPermissionInfo(p,0);
            return clean(p)+" protection="+info.getProtection()+" flags=0x"+Integer.toHexString(info.getProtectionFlags())+" caller="+(pm.checkPermission(p,getPackageName())==PackageManager.PERMISSION_GRANTED?"GRANTED":"NOT_GRANTED");
        }catch(Exception e){return clean(p)+" definition=unavailable";}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==SAVE&&result==RESULT_OK&&data!=null&&data.getData()!=null){
            try(OutputStream out=getContentResolver().openOutputStream(data.getData())){
                if(out==null)throw new java.io.IOException("no stream");
                out.write(exportSnapshot.getBytes(StandardCharsets.UTF_8));
                Toast.makeText(this,"诊断日志已保存",Toast.LENGTH_SHORT).show();
            }catch(Exception e){Toast.makeText(this,"保存失败："+e.getClass().getSimpleName(),Toast.LENGTH_LONG).show();}
        }
    }
    @Override protected void onDestroy(){running=false;main.removeCallbacksAndMessages(null);if(active!=null)release(active);super.onDestroy();}
}
