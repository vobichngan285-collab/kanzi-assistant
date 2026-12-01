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
    private static final int PICK=2001, CAMERA=2002;
    private static final String EXPECTED="2e991dfc1e931290bd9aef0037388d63750bdc06a9955bfb10460a24143a406c";
    private static final long MAX=100L*1024*1024;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final StringBuilder trace=new StringBuilder();
    private TextView output,recognized;private Button pick,camera,synthetic,replay;
    private CheckBox autoSpeak;
    private volatile boolean active;
    private String lastText="";
    private android.speech.tts.TextToSpeech tts;
    private boolean ttsReady;
    private static Class<?> engineClass;
    private static DexClassLoader engineLoader;
    private final Runnable timeout=()->{if(active){mark("TIMEOUT_120S_STOP_OWN_OCR_PROCESS");android.os.Process.killProcess(android.os.Process.myPid());}};
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        ScrollView sv=new ScrollView(this);LinearLayout body=new LinearLayout(this);body.setOrientation(LinearLayout.VERTICAL);
        int p=(int)(16*getResources().getDisplayMetrics().density);body.setPadding(p,p,p,p);sv.addView(body);setContentView(sv);
        TextView title=new TextView(this);title.setText("vivo 原厂 OCR · 0.0.2");title.setTextSize(24);body.addView(title);
        TextView help=new TextView(this);help.setText("无需再选择 APK。自动校验已安装的 vivo 看见 5.3.2.1；选择照片后在本页识别。拍照会暂时打开系统相机。自动播报仅使用声明无需联网的系统语音；无离线语音时只显示结果。日志含文字。");help.setTextSize(16);body.addView(help);
        camera=new Button(this);camera.setText("拍照识别");body.addView(camera);
        pick=new Button(this);pick.setText("相册图片识别");body.addView(pick);
        synthetic=new Button(this);synthetic.setText("合成文字回归测试");body.addView(synthetic);
        autoSpeak=new CheckBox(this);autoSpeak.setText("自动语音播报（仅离线语音）");autoSpeak.setChecked(true);body.addView(autoSpeak);
        replay=new Button(this);replay.setText("重新朗读");replay.setEnabled(false);body.addView(replay);
        Button stop=new Button(this);stop.setText("停止朗读");body.addView(stop);stop.setOnClickListener(v->{if(tts!=null)tts.stop();});
        recognized=new TextView(this);recognized.setText("尚未识别");recognized.setTextSize(21);recognized.setTextIsSelectable(true);body.addView(recognized);
        Button back=new Button(this);back.setText("返回实验主界面（导出日志）");body.addView(back);back.setOnClickListener(v->onBackPressed());
        output=new TextView(this);output.setTextIsSelectable(true);body.addView(output);
        pick.setOnClickListener(v->{stopSpeech();Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");try{startActivityForResult(i,PICK);}catch(Exception e){Toast.makeText(this,"无法打开图片选择器",Toast.LENGTH_LONG).show();}});
        camera.setOnClickListener(v->openCamera());
        synthetic.setOnClickListener(v->begin(null,"SYNTHETIC"));
        replay.setOnClickListener(v->speak(lastText));
        tts=new android.speech.tts.TextToSpeech(this,status->handler.post(()->{if(!isDestroyed())ttsReady=status==android.speech.tts.TextToSpeech.SUCCESS;}));
    }
    private void stopSpeech(){if(tts!=null)tts.stop();}
    private void openCamera(){
        stopSpeech();
        try{
            File f=CaptureProvider.file(this);if(f.exists()&&!f.delete())throw new IOException("delete");if(!f.createNewFile())throw new IOException("create");
            Intent i=new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE);
            i.putExtra(android.provider.MediaStore.EXTRA_OUTPUT,CaptureProvider.URI);
            i.setClipData(android.content.ClipData.newRawUri("capture",CaptureProvider.URI));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            startActivityForResult(i,CAMERA);
        }catch(Exception e){CaptureProvider.file(this).delete();Toast.makeText(this,"系统相机不可用："+e.getClass().getSimpleName(),Toast.LENGTH_LONG).show();}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==CAMERA){revokeUriPermission(CaptureProvider.URI,Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            if(result==RESULT_OK&&CaptureProvider.file(this).length()>0)begin(CaptureProvider.URI,"CAMERA");
            else{CaptureProvider.file(this).delete();if(result==RESULT_OK)Toast.makeText(this,"相机未返回完整照片",Toast.LENGTH_LONG).show();}
        }else if(request==PICK&&result==RESULT_OK&&data!=null&&data.getData()!=null){begin(data.getData(),"ALBUM");}
    }
    private void begin(Uri uri,String kind){
        if(active)return;stopSpeech();active=true;trace.setLength(0);lastText="";replay.setEnabled(false);
        pick.setEnabled(false);camera.setEnabled(false);synthetic.setEnabled(false);recognized.setText("正在识别…");
        handler.postDelayed(timeout,120000);
        new Thread(()->runTest(uri,kind),"vivo-ocr-test").start();
    }
    @Override public void onBackPressed(){if(active){Toast.makeText(this,"识别进行中",Toast.LENGTH_SHORT).show();return;}stopSpeech();super.onBackPressed();}
    @Override protected void onPause(){super.onPause();stopSpeech();}
    @Override protected void onDestroy(){if(tts!=null){tts.stop();tts.shutdown();}super.onDestroy();}
    private void speak(String text){
        if(text.isEmpty())return;
        if(!ttsReady||tts==null){Toast.makeText(this,"系统离线语音未就绪",Toast.LENGTH_LONG).show();return;}
        try{
            android.speech.tts.Voice voice=null;
            boolean chinese=text.codePoints().anyMatch(cp->Character.UnicodeScript.of(cp)==Character.UnicodeScript.HAN);
            String lang=chinese?"zh":"en";
            java.util.Set<android.speech.tts.Voice> voices=tts.getVoices();
            if(voices!=null)for(android.speech.tts.Voice v:voices){
                if(!v.isNetworkConnectionRequired()&&lang.equals(v.getLocale().getLanguage())&&!v.getFeatures().contains("notInstalled")){
                    if(voice==null||v.getQuality()>voice.getQuality())voice=v;
                }
            }
            if(voice==null||tts.setVoice(voice)!=android.speech.tts.TextToSpeech.SUCCESS){Toast.makeText(this,"没有可用离线语音，仅显示文字",Toast.LENGTH_LONG).show();return;}
            int max=android.speech.tts.TextToSpeech.getMaxSpeechInputLength();
            for(int i=0;i<text.length();){int j=Math.min(text.length(),i+Math.min(max,2000));if(j<text.length()&&Character.isHighSurrogate(text.charAt(j-1)))j--;
                int rc=tts.speak(text.substring(i,j),i==0?android.speech.tts.TextToSpeech.QUEUE_FLUSH:android.speech.tts.TextToSpeech.QUEUE_ADD,null,"ocr-"+i);
                if(rc!=android.speech.tts.TextToSpeech.SUCCESS){Toast.makeText(this,"语音播报失败",Toast.LENGTH_SHORT).show();break;}i=j;}
        }catch(Exception e){Toast.makeText(this,"语音不可用",Toast.LENGTH_SHORT).show();}
    }
    private synchronized void mark(String line){
        if(trace.length()<48000)trace.append(line).append('\n');
        String value=trace.toString();
        try{
            File dest=new File(getFilesDir(),"vivo-ocr-v002-report.txt"),tmp=new File(getFilesDir(),"vivo-ocr-v002-report.tmp");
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
    private void runTest(Uri uri,String kind){
        File dir=new File(getCodeCacheDir(),"verified-vivo-ocr");Method release=null;boolean initialized=false;
        long start=SystemClock.elapsedRealtime();
        try{
            mark("LOCAL_OCR_TEST; SOURCE="+kind+"; NO_INTERNET_PERMISSION; NO_OEM_SERVICE");
            if(!android.os.Process.is64Bit()||!java.util.Arrays.asList(Build.SUPPORTED_ABIS).contains("arm64-v8a")){mark("UNSUPPORTED_ABI");return;}
            File libs=new File(dir,"libs"),models=new File(dir,"models"),opt=new File(dir,"opt"),cache=new File(dir,"ocrCache");
            if(engineClass==null){
            erase(dir);mkdir(dir);
            File apk=new File(dir,"verified.apk");MessageDigest digest=MessageDigest.getInstance("SHA-256");
            mark("VERIFYING_INSTALLED_VIVO_VISIONAID_APK");
            android.content.pm.PackageInfo pi=getPackageManager().getPackageInfo("com.vivo.visionaid",0);
            if(!"5.3.2.1".equals(pi.versionName)||pi.applicationInfo==null){mark("INSTALLED_VERSION_MISMATCH_STOP");return;}
            try(InputStream in=new FileInputStream(pi.applicationInfo.publicSourceDir);FileOutputStream out=new FileOutputStream(apk)){
                if(in==null)throw new IOException("no input");
                if(!apk.setReadOnly())throw new IOException("APK must be read-only");
                transfer(in,out,MAX,digest);
            }
            if(!EXPECTED.equals(hex(digest.digest()))){mark("APK_HASH_MISMATCH_STOP; only reviewed 5.3.2.1 accepted");return;}
            mark("APK_SHA256_MATCH");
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
            engineLoader=loader;engineClass=cls;
            }else mark("REUSE_VERIFIED_ENGINE_SAME_PROCESS");
            Class<?> cls=engineClass;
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
            long decodeStart=SystemClock.elapsedRealtime();
            Bitmap bitmap;
            if(uri==null){
                bitmap=Bitmap.createBitmap(1280,520,Bitmap.Config.ARGB_8888);
                Canvas c=new Canvas(bitmap);c.drawColor(Color.WHITE);
                Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);p.setColor(Color.BLACK);p.setTextSize(80);p.setTypeface(Typeface.create("sans-serif",Typeface.NORMAL));
                c.drawText("蓝星视觉实验 12345",45,140,p);c.drawText("VIVO OCR TEST",45,270,p);c.drawText("今天是晴天",45,400,p);
                mark("SYNTHETIC_EXPECTED=蓝星视觉实验 12345 | VIVO OCR TEST | 今天是晴天");
            }else{
                ImageDecoder.Source source=ImageDecoder.createSource(getContentResolver(),uri);
                bitmap=ImageDecoder.decodeBitmap(source,(decoder,info,s)->{
                    int w=info.getSize().getWidth(),h=info.getSize().getHeight();
                    double ratio=Math.min(1,Math.min(2400.0/Math.max(w,h),Math.sqrt(4000000.0/((double)w*h))));
                    decoder.setTargetSize(Math.max(1,(int)(w*ratio)),Math.max(1,(int)(h*ratio)));
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                });
                if(bitmap.getConfig()!=Bitmap.Config.ARGB_8888){Bitmap copy=bitmap.copy(Bitmap.Config.ARGB_8888,false);bitmap.recycle();bitmap=copy;}
            }
            if(bitmap==null)throw new IOException("bitmap unavailable");
            mark("IMAGE="+bitmap.getWidth()+"x"+bitmap.getHeight()+" DECODE_MS="+(SystemClock.elapsedRealtime()-decodeStart));
            mark("RUN_DETECT_RECOGNIZE");
            try {
                t=SystemClock.elapsedRealtime();Object result=run.invoke(null,bitmap);
                mark("OCR_ELAPSED_MS="+(SystemClock.elapsedRealtime()-t));
                if(result==null){mark("OCR_NULL_RESULT");}
                else if(result instanceof org.json.JSONObject){
                    org.json.JSONObject json=(org.json.JSONObject)result;
                    String code=json.optString("errorCode","missing");mark("OCR_ERROR_CODE="+code);
                    if(!"0".equals(code)){mark("OCR_ENGINE_ERROR_STOP");return;}
                    org.json.JSONArray lines=json.optJSONArray("offlineOcrRectify");
                    StringBuilder text=new StringBuilder();
                    if(lines!=null)for(int i=0;i<Math.min(lines.length(),2000);i++){
                        org.json.JSONObject line=lines.optJSONObject(i);if(line==null)continue;
                        String value=line.optString("mRec","");if(value.isEmpty())continue;
                        if(text.length()>0)text.append('\n');
                        text.append(value);if(text.length()>20000){text.setLength(20000);break;}
                    }
                    final String value=text.toString();
                    mark("OCR_LINES="+(lines==null?0:lines.length())+"\nOCR_TEXT_BEGIN\n"+value+"\nOCR_TEXT_END");
                    runOnUiThread(()->{if(isDestroyed())return;lastText=value;recognized.setText(value.isEmpty()?"未识别到文字":value);replay.setEnabled(!value.isEmpty());if(autoSpeak.isChecked())speak(value);});
                }
                else mark("OCR_UNEXPECTED_RESULT_TYPE");
            }finally{bitmap.recycle();}
        }catch(Throwable e){
            Throwable x=e instanceof InvocationTargetException&&e.getCause()!=null?e.getCause():e;
            mark("TEST_FAILED="+x.getClass().getName());
            String m=x.getMessage();if(m!=null){m=m.replaceAll("/[^\\s,;]+","[path]").replace('\n',' ');mark("DETAIL="+m.substring(0,Math.min(350,m.length())));}
        }finally{
            if(initialized&&release!=null){mark("RELEASING_OCR");try{release.invoke(null);mark("RELEASE_OK");}catch(Throwable e){mark("RELEASE_ERROR="+e.getClass().getSimpleName());}}
            mark("TOTAL_MS="+(SystemClock.elapsedRealtime()-start)+"\nEND_TEST");
            if(engineClass==null)erase(dir);
            if("CAMERA".equals(kind))CaptureProvider.file(this).delete();
            active=false;handler.removeCallbacks(timeout);
            runOnUiThread(()->{if(!isDestroyed()){pick.setEnabled(true);camera.setEnabled(true);synthetic.setEnabled(true);if(lastText.isEmpty())recognized.setText("识别结束，详情见下方日志");}});

        }
    }
}
