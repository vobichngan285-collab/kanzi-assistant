package com.vobich.bluestar.vivoprobe;

import android.app.Activity;
import android.content.Intent;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.widget.*;
import dalvik.system.DexClassLoader;
import java.io.*;
import java.lang.reflect.Method;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.zip.*;

public final class OcrActivity extends Activity {
    private static final int PICK=2001;
    private static final String EXPECTED="2e991dfc1e931290bd9aef0037388d63750bdc06a9955bfb10460a24143a406c";
    private static final long MAX=100L*1024*1024;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final StringBuilder trace=new StringBuilder();
    private TextView output;private Button pick;
    private volatile boolean active;
    private final Runnable timeout=()->{if(active){mark("TIMEOUT_120S_STOP_OWN_OCR_PROCESS");android.os.Process.killProcess(android.os.Process.myPid());}};
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        ScrollView sv=new ScrollView(this);LinearLayout body=new LinearLayout(this);body.setOrientation(LinearLayout.VERTICAL);
        int p=(int)(16*getResources().getDisplayMetrics().density);body.setPadding(p,p,p,p);sv.addView(body);setContentView(sv);
        TextView title=new TextView(this);title.setText("本地 OCR 测试（仅 CPU）");title.setTextSize(22);body.addView(title);
        TextView help=new TextView(this);help.setText("需要选择你之前提供的原版 base.apk（79 MB，5.3.2.1）。只使用合成文字，不读取相册，不调用 vivo 服务；最多运行一次。请勿选择其他 APK。");body.addView(help);
        pick=new Button(this);pick.setText("选择原版 base.apk 并测试");body.addView(pick);
        Button back=new Button(this);back.setText("返回实验主界面");body.addView(back);back.setOnClickListener(v->{if(!active)finish();else Toast.makeText(this,"测试运行中，可等待结束或系统超时",Toast.LENGTH_SHORT).show();});
        output=new TextView(this);output.setTextIsSelectable(true);body.addView(output);
        pick.setOnClickListener(v->{Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");startActivityForResult(i,PICK);});
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==PICK&&result==RESULT_OK&&data!=null&&data.getData()!=null&&!active){
            active=true;pick.setEnabled(false);Uri uri=data.getData();
            handler.postDelayed(timeout,120000);
            new Thread(()->runTest(uri),"vivo-ocr-test").start();
        }
    }
    private synchronized void mark(String line){
        if(trace.length()<48000)trace.append(line).append('\n');
        String value=trace.toString();
        try{
            File dest=new File(getFilesDir(),"vivo-ocr-report.txt"),tmp=new File(getFilesDir(),"vivo-ocr-report.tmp");
            try(FileOutputStream out=new FileOutputStream(tmp)){out.write(value.getBytes(StandardCharsets.UTF_8));out.getFD().sync();}
            if(!tmp.renameTo(dest))throw new IOException("report rename");
        }catch(IOException ignored){}
        runOnUiThread(()->{if(!isDestroyed())output.setText(value);});
    }
    private static void erase(File f){if(f.isDirectory()){File[] a=f.listFiles();if(a!=null)for(File child:a)erase(child);}f.delete();}
    private static void mkdir(File f)throws IOException{if(!f.mkdirs()&&!f.isDirectory())throw new IOException("mkdir");}
    private static long transfer(InputStream in,OutputStream out,long limit,MessageDigest digest)throws IOException{
        byte[] buffer=new byte[65536];long n=0;int k;
        while((k=in.read(buffer))!=-1){n+=k;if(n>limit)throw new IOException("size limit");if(digest!=null)digest.update(buffer,0,k);out.write(buffer,0,k);}
        return n;
    }
    private static String hex(byte[] bytes){StringBuilder s=new StringBuilder();for(byte b:bytes)s.append(String.format(java.util.Locale.ROOT,"%02x",b&255));return s.toString();}
    private static void extract(ZipFile z,String name,File dest,long limit)throws IOException{
        ZipEntry e=z.getEntry(name);if(e==null||e.isDirectory()||e.getSize()<1||e.getSize()>limit)throw new IOException("missing/oversize fixed entry");
        try(InputStream in=z.getInputStream(e);FileOutputStream out=new FileOutputStream(dest)){
            if(dest.getName().endsWith(".so")&&!dest.setReadOnly())throw new IOException("read-only native file");
            if(transfer(in,out,limit,null)!=e.getSize())throw new IOException("length mismatch");
        }
    }
    private void runTest(Uri uri){
        File dir=new File(getCodeCacheDir(),"verified-vivo-ocr");Method release=null;boolean initialized=false;
        long start=SystemClock.elapsedRealtime();
        try{
            mark("LOCAL_OCR_TEST; SYNTHETIC_BITMAP_ONLY; NO_NETWORK; NO_OEM_SERVICE");
            if(!android.os.Process.is64Bit()||!java.util.Arrays.asList(Build.SUPPORTED_ABIS).contains("arm64-v8a")){mark("UNSUPPORTED_ABI");return;}
            erase(dir);mkdir(dir);
            File apk=new File(dir,"verified.apk");MessageDigest digest=MessageDigest.getInstance("SHA-256");
            mark("VERIFYING_USER_SELECTED_APK");
            try(InputStream in=getContentResolver().openInputStream(uri);FileOutputStream out=new FileOutputStream(apk)){
                if(in==null)throw new IOException("no input");
                if(!apk.setReadOnly())throw new IOException("APK must be read-only");
                transfer(in,out,MAX,digest);
            }
            if(!EXPECTED.equals(hex(digest.digest()))){mark("APK_HASH_MISMATCH_STOP; only reviewed 5.3.2.1 accepted");return;}
            mark("APK_SHA256_MATCH");
            File libs=new File(dir,"libs"),models=new File(dir,"models"),opt=new File(dir,"opt"),cache=new File(dir,"ocrCache");
            mkdir(libs);mkdir(models);mkdir(opt);mkdir(cache);
            try(ZipFile z=new ZipFile(apk)){
                for(String n:new String[]{"libvcap_core.so","libvcap_opencl.so","libocr.so"})extract(z,"lib/arm64-v8a/"+n,new File(libs,n),24L*1024*1024);
                for(String n:new String[]{"det_model.vaimlite","rec_model.vaimlite"})extract(z,"assets/"+n,new File(models,n),8L*1024*1024);
            }
            mark("OCR_DEPENDENCIES_EXTRACTED_TO_OWN_PRIVATE_CACHE");
            // Execute the exact original wrapper, never a modified OEM package or protected service.
            // OEM runtime checks, if any, remain intact. No third-party APK is shipped with this app.
            mark("LOAD_VERIFIED_PUBLIC_OCR_WRAPPER");
            DexClassLoader loader=new DexClassLoader(apk.getAbsolutePath(),opt.getAbsolutePath(),libs.getAbsolutePath(),getClassLoader());
            Class<?> cls=Class.forName("com.example.vivo.VivoOCR",true,loader);
            if(cls.getClassLoader()!=loader)throw new IllegalStateException("unexpected class loader");
            Method init=cls.getMethod("InitOCR",String.class,String.class,String.class,String.class,int.class,int.class);
            Method run=cls.getMethod("RunDetectRecognOCR",Bitmap.class);
            release=cls.getMethod("ReleaseOCR");
            if(!java.lang.reflect.Modifier.isStatic(init.getModifiers())||!java.lang.reflect.Modifier.isStatic(run.getModifiers())||!java.lang.reflect.Modifier.isStatic(release.getModifiers()))throw new IllegalStateException("unexpected wrapper");
            mark("INIT_CPU_THREADS_4_FLAG_1");
            long t=SystemClock.elapsedRealtime();
            Object rc=init.invoke(null,new File(models,"det_model.vaimlite").getAbsolutePath(),new File(models,"rec_model.vaimlite").getAbsolutePath(),cache.getAbsolutePath(),"cpu",4,1);
            mark("INIT_RETURN="+rc+" ELAPSED_MS="+(SystemClock.elapsedRealtime()-t));
            if(!(rc instanceof Integer)||((Integer)rc)!=0){mark("INIT_NONZERO_STOP_NO_RETRY");return;}
            initialized=true;
            Bitmap bitmap=Bitmap.createBitmap(1280,520,Bitmap.Config.ARGB_8888);
            Canvas c=new Canvas(bitmap);c.drawColor(Color.WHITE);
            Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);p.setColor(Color.BLACK);p.setTextSize(80);p.setTypeface(Typeface.create("sans-serif",Typeface.NORMAL));
            c.drawText("蓝星视觉实验 12345",45,140,p);c.drawText("VIVO OCR TEST",45,270,p);c.drawText("今天是晴天",45,400,p);
            mark("SYNTHETIC_EXPECTED=蓝星视觉实验 12345 | VIVO OCR TEST | 今天是晴天");
            mark("RUN_DETECT_RECOGNIZE");
            try {
                t=SystemClock.elapsedRealtime();Object result=run.invoke(null,bitmap);
                mark("OCR_ELAPSED_MS="+(SystemClock.elapsedRealtime()-t));
                if(result==null){mark("OCR_NULL_RESULT");}
                else if(result instanceof org.json.JSONObject){String json=result.toString();mark("OCR_JSON="+json.substring(0,Math.min(12000,json.length())));mark("OCR_RETURNED_JSON; compare expected text manually");}
                else mark("OCR_UNEXPECTED_RESULT_TYPE");
            }finally{bitmap.recycle();}
        }catch(Throwable e){
            Throwable x=e instanceof InvocationTargetException&&e.getCause()!=null?e.getCause():e;
            mark("TEST_FAILED="+x.getClass().getName());
            String m=x.getMessage();if(m!=null){m=m.replaceAll("/[^\\s,;]+","[path]").replace('\n',' ');mark("DETAIL="+m.substring(0,Math.min(350,m.length())));}
        }finally{
            if(initialized&&release!=null){mark("RELEASING_OCR");try{release.invoke(null);mark("RELEASE_OK");}catch(Throwable e){mark("RELEASE_ERROR="+e.getClass().getSimpleName());}}
            mark("TOTAL_MS="+(SystemClock.elapsedRealtime()-start)+"\nEND_TEST");
            erase(dir);active=false;handler.removeCallbacks(timeout);
            runOnUiThread(()->{if(!isDestroyed())Toast.makeText(this,"测试结束，请返回并导出日志",Toast.LENGTH_LONG).show();});
        }
    }
}
