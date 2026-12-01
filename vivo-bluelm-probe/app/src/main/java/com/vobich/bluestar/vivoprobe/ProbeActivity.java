package com.vobich.bluestar.vivoprobe;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public final class ProbeActivity extends Activity {
    private static final int SAVE=1001, TEST=1002;
    private final java.util.concurrent.ExecutorService worker=java.util.concurrent.Executors.newSingleThreadExecutor();
    private TextView output;
    private Button scan,test,save;
    private String inventory="", report="", exportSnapshot="";
    private static final String LOG="vivo-ocr-report.txt";
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        ScrollView scroll=new ScrollView(this);
        LinearLayout body=new LinearLayout(this);body.setOrientation(LinearLayout.VERTICAL);
        int pad=(int)(16*getResources().getDisplayMetrics().density);body.setPadding(pad,pad,pad,pad);
        scroll.addView(body);setContentView(scroll);
        TextView title=new TextView(this);title.setText("蓝星 vivo 视觉实验 0.0.1");title.setTextSize(24);body.addView(title);
        TextView help=new TextView(this);help.setText("第一步检查本机 vivo 看见版本与模型；第二步使用已分析的 5.3.2.1 原版 APK，在本应用的独立进程中用固定测试文字验证 CPU OCR。仅在你有权使用原厂 SDK 时执行。没有网络权限，不启动 vivo 看见，不接触真实照片。");help.setTextSize(16);body.addView(help);
        scan=new Button(this);scan.setText("1. 检查本机视觉资源");body.addView(scan);
        test=new Button(this);test.setText("2. 本地 OCR 实测");body.addView(test);
        save=new Button(this);save.setText("3. 导出诊断日志");body.addView(save);
        output=new TextView(this);output.setTextIsSelectable(true);output.setTextSize(15);body.addView(output);
        scan.setOnClickListener(v->startScan());
        test.setOnClickListener(v->new AlertDialog.Builder(this).setTitle("原厂 OCR 兼容性实验")
          .setMessage("只接受你提供的已分析原版 APK（SHA-256 固定）。不上传、不修改或安装原版，不调用受保护的服务。仅在具备使用许可时继续。原生库可能不兼容或崩溃；主实验页和正式版不受影响。")
          .setNegativeButton("取消",null).setPositiveButton("有权使用，继续",(d,w)->startActivityForResult(new Intent(this,OcrActivity.class),TEST)).show());
        save.setOnClickListener(v->{refresh();exportSnapshot=report;Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain").putExtra(Intent.EXTRA_TITLE,"BlueStar_Vivo_Vision_Probe_0.0.1.txt");startActivityForResult(i,SAVE);});
        refresh();
    }
    @Override protected void onResume(){super.onResume();if(output!=null)refresh();}
    private void refresh(){
        String last="尚未进行 OCR 实测";
        try{File f=new File(getFilesDir(),LOG);if(f.isFile()&&f.length()<65536)last=new String(Files.readAllBytes(f.toPath()),StandardCharsets.UTF_8);}catch(Exception ignored){}
        report="BLUESTAR_VIVO_VISION_PROBE=0.0.1\nMODEL="+Build.MODEL+" SDK="+Build.VERSION.SDK_INT+"\nABI="+String.join(",",Build.SUPPORTED_ABIS)+"\nNO_INTERNET; NO_OEM_SERVICE; NO_REAL_PHOTO\n\n"+inventory+"\n\n"+last;
        output.setText(report);
    }
    private void startScan(){
        scan.setEnabled(false);test.setEnabled(false);save.setEnabled(false);output.setText("正在检查本机视觉资源…");
        worker.execute(()->{String value=VisionInventory.inspect(getPackageManager(),getPackageName());runOnUiThread(()->{if(isDestroyed())return;inventory=value;scan.setEnabled(true);test.setEnabled(true);save.setEnabled(true);refresh();});});
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==SAVE&&result==RESULT_OK&&data!=null&&data.getData()!=null){
            try(OutputStream out=getContentResolver().openOutputStream(data.getData())){
                if(out==null)throw new IOException("no stream");
                out.write(exportSnapshot.getBytes(StandardCharsets.UTF_8));Toast.makeText(this,"诊断日志已保存",Toast.LENGTH_SHORT).show();
            }catch(Exception e){Toast.makeText(this,"保存失败："+e.getClass().getSimpleName(),Toast.LENGTH_LONG).show();}
        }else if(request==TEST)refresh();
    }
    @Override protected void onDestroy(){worker.shutdownNow();super.onDestroy();}
}
