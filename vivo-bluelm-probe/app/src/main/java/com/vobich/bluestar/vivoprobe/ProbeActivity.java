package com.vobich.bluestar.vivoprobe;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.*;
import android.os.Build;
import android.os.Bundle;
import android.widget.*;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/** User-triggered public installation metadata inspection. No invocation. */
public final class ProbeActivity extends Activity {
    private static final int SAVE=1001;
    private final java.util.concurrent.ExecutorService worker=java.util.concurrent.Executors.newSingleThreadExecutor();
    private static final String PKG="com.vivo.aiservice";
    private TextView output;
    private Button scan,save;
    private String report="",exportSnapshot="";
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        ScrollView scroll=new ScrollView(this);
        LinearLayout body=new LinearLayout(this);body.setOrientation(LinearLayout.VERTICAL);
        int pad=(int)(16*getResources().getDisplayMetrics().density);body.setPadding(pad,pad,pad,pad);
        scroll.addView(body);setContentView(scroll);
        TextView title=new TextView(this);title.setText("蓝星 vivo JoviKit 接口声明探测 0.0.3");title.setTextSize(22);body.addView(title);
        TextView help=new TextView(this);help.setText("仅通过公开安装路径只读检查 AIService 安装包中的 ICVRequest 和 INLPRequest 接口声明。仅记录公开方法名、参数和返回类型，不读取业务实现、模型、用户数据，不绑定服务、不发送请求、不联网。如果系统不允许读取则停止。");help.setTextSize(16);body.addView(help);
        scan=new Button(this);scan.setText("开始接口声明探测");body.addView(scan);
        save=new Button(this);save.setText("导出诊断日志");save.setEnabled(false);body.addView(save);
        output=new TextView(this);output.setText("尚未探测");output.setTextIsSelectable(true);output.setTextSize(14);body.addView(output);
        scan.setOnClickListener(v->startScan());
        save.setOnClickListener(v->{exportSnapshot=report;Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain").putExtra(Intent.EXTRA_TITLE,"BlueStar_Vivo_BlueLM_Probe_0.0.3.txt");startActivityForResult(i,SAVE);});
    }
    private void startScan(){
        scan.setEnabled(false);save.setEnabled(false);output.setText("正在读取接口声明…");
        worker.execute(()->{
            String result;
            try{
                PackageInfo p=getPackageManager().getPackageInfo(PKG,0);
                ApplicationInfo a=p.applicationInfo;
                if(a==null||(a.flags&(ApplicationInfo.FLAG_SYSTEM|ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))==0)
                    throw new SecurityException("not OEM system package");
                java.util.List<String> paths=new java.util.ArrayList<>();
                if(a.publicSourceDir!=null)paths.add(a.publicSourceDir);
                if(a.splitPublicSourceDirs!=null)java.util.Collections.addAll(paths,a.splitPublicSourceDirs);
                result="BLUESTAR_VIVO_JOVIKIT_DECLARATIONS=0.0.3\nMODEL="+Build.MODEL+" SDK="+Build.VERSION.SDK_INT+" AISERVICE_VERSION="+p.versionName+"\n"+DexDeclarations.inspect(paths);
            }catch(Exception e){result="SCAN_FAILED "+e.getClass().getSimpleName();}
            final String value=result;
            runOnUiThread(()->{if(isDestroyed())return;report=value;output.setText(value);scan.setEnabled(true);save.setEnabled(true);});
        });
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
    @Override protected void onDestroy(){worker.shutdownNow();super.onDestroy();}
}
