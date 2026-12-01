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
    private static final String LOG="vivo-ocr-v002-report.txt";
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        ScrollView scroll=new ScrollView(this);
        LinearLayout body=new LinearLayout(this);body.setOrientation(LinearLayout.VERTICAL);
        int pad=(int)(16*getResources().getDisplayMetrics().density);body.setPadding(pad,pad,pad,pad);
        scroll.addView(body);setContentView(scroll);
        TextView title=new TextView(this);title.setText("蓝星 vivo 视觉实验 0.0.2");title.setTextSize(24);body.addView(title);
        TextView help=new TextView(this);help.setText("自动从已安装的 vivo 看见 5.3.2.1 读取并校验原厂资源。支持拍照、选图、合成测试，OCR 在本应用内离线执行。只在具备原厂 SDK 使用许可时继续。导出的日志包含最近一次识别文字，请先检查隐私内容。");help.setTextSize(16);body.addView(help);
        scan=new Button(this);scan.setText("1. 检查本机视觉资源");body.addView(scan);
        test=new Button(this);test.setText("2. 本地 OCR 实测");body.addView(test);
        save=new Button(this);save.setText("3. 导出诊断日志");body.addView(save);
        output=new TextView(this);output.setTextIsSelectable(true);output.setTextSize(15);body.addView(output);
        scan.setOnClickListener(v->startScan());
        test.setOnClickListener(v->new AlertDialog.Builder(this).setTitle("原厂 OCR 兼容性实验")
          .setMessage("自动检查已安装的原版 5.3.2.1，SHA-256 必须与 v0.0.1 成功样本一致。仅在具备使用许可时继续。不调用受保护的服务；拍照时打开系统相机，识别时返回实验页。语音只选声明为离线的系统语音。")
          .setNegativeButton("取消",null).setPositiveButton("有权使用，继续",(d,w)->startActivityForResult(new Intent(this,OcrActivity.class),TEST)).show());
        save.setOnClickListener(v->{refresh();exportSnapshot=report;Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain").putExtra(Intent.EXTRA_TITLE,"BlueStar_Vivo_Vision_Probe_0.0.2.txt");startActivityForResult(i,SAVE);});
        refresh();
    }
    @Override protected void onResume(){super.onResume();if(output!=null)refresh();}
    private void refresh(){
        String last="尚未进行 OCR 实测";
        try{File f=new File(getFilesDir(),LOG);if(f.isFile()&&f.length()<65536)last=new String(Files.readAllBytes(f.toPath()),StandardCharsets.UTF_8);}catch(Exception ignored){}
        report="BLUESTAR_VIVO_VISION_PROBE=0.0.2\nMODEL="+Build.MODEL+" SDK="+Build.VERSION.SDK_INT+"\nABI="+String.join(",",Build.SUPPORTED_ABIS)+"\nNO_INTERNET_PERMISSION; NO_OEM_SERVICE; USER_SELECTED_IMAGE\n\n"+inventory+"\n\n"+last;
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
