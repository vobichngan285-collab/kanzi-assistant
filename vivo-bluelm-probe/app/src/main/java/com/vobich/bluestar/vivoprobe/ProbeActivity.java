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
    private TextView output;
    private Button scan,save;
    private String report="",exportSnapshot="";
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        ScrollView scroll=new ScrollView(this);
        LinearLayout body=new LinearLayout(this);body.setOrientation(LinearLayout.VERTICAL);
        int pad=(int)(16*getResources().getDisplayMetrics().density);body.setPadding(pad,pad,pad,pad);
        scroll.addView(body);setContentView(scroll);
        TextView title=new TextView(this);title.setText("蓝星 vivo 视觉辅助入口探测 0.0.8");title.setTextSize(22);body.addView(title);
        TextView help=new TextView(this);help.setText("只使用 Android PackageManager 查询视觉辅助及其他候选 AI 系统组件，检查标准图片分享、查看、编辑入口、声明权限及调用方权限。不会启动应用、绑定服务、读取数据库、加载第三方代码或发送图片。");help.setTextSize(16);body.addView(help);
        scan=new Button(this);scan.setText("开始公开入口探测");body.addView(scan);
        save=new Button(this);save.setText("导出诊断日志");save.setEnabled(false);body.addView(save);
        output=new TextView(this);output.setText("尚未探测");output.setTextIsSelectable(true);output.setTextSize(14);body.addView(output);
        scan.setOnClickListener(v->startScan());
        save.setOnClickListener(v->{exportSnapshot=report;Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain").putExtra(Intent.EXTRA_TITLE,"BlueStar_Vivo_BlueLM_Probe_0.0.8.txt");startActivityForResult(i,SAVE);});
    }
    private void startScan(){
        scan.setEnabled(false);save.setEnabled(false);output.setText("正在查询公开入口…");
        worker.execute(()->{
            String result;
            try{
                result="BLUESTAR_VIVO_PUBLIC_ENTRY_PROBE=0.0.8\nMODEL="+Build.MODEL+" SDK="+Build.VERSION.SDK_INT+"\n"+PublicEntryReader.inspect(getPackageManager(),getPackageName());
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
