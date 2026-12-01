package com.vobich.bluestar.mnnvlmlab;
import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.*;
import android.speech.tts.*;
import android.view.*;
import android.widget.*;
import androidx.core.content.FileProvider;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.zip.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class LabActivity extends Activity {
 final ExecutorService worker=Executors.newSingleThreadExecutor();
 final ScheduledExecutorService heartbeat=Executors.newSingleThreadScheduledExecutor();
 final ArrayList<View> controls=new ArrayList<>();
 final AtomicBoolean canceled=new AtomicBoolean();
 final AtomicInteger seq=new AtomicInteger();
 final AtomicLong firstTts=new AtomicLong(-1);
 volatile boolean busy,dead; volatile java.lang.Process proc; volatile HttpURLConnection transfer;
 volatile int pid=0,run=0,loadedMode=-1,loadedThreads=-1,loadedTune=-1,loadedScheme=-1; volatile long started,phaseAt;
 volatile String phase="idle"; BufferedReader reader; BufferedWriter writer;
 File dir,selected,pending,logFile; JSONObject manifest; JSONArray files;
 LinearLayout root; TextView status,output,info,diag; Spinner mode,side,threads,budget,limit,tune,scheme; CheckBox speak,record;
 Button stop; TextToSpeech tts; boolean voiceReady;
 StringBuilder logs=new StringBuilder(), speechBuffer=new StringBuilder(); long firstQueue=-1; int utt;
 static long now(){return SystemClock.elapsedRealtime();}
 void ui(Runnable r){runOnUiThread(()->{if(!dead)r.run();});}
 void log(String s){String line="t="+now()+" run="+run+" phase="+phase+" "+s; synchronized(logs){logs.append(line).append('\n');if(logs.length()>150000)logs.delete(0,logs.length()-130000);if(logFile!=null)try(FileOutputStream f=new FileOutputStream(logFile,true)){f.write((line+"\n").getBytes(StandardCharsets.UTF_8));}catch(IOException ignored){}}}
 void phase(String s){phase=s;phaseAt=now();log("STAGE "+s);}
 void state(String s){ui(()->status.setText(s));}
 TextView label(String s,int z){TextView t=new TextView(this);t.setText(s);t.setTextSize(z);t.setPadding(6,9,6,9);t.setTextIsSelectable(true);root.addView(t);return t;}
 Button button(String s,Runnable r,boolean locked){Button b=new Button(this);b.setText(s);b.setAllCaps(false);b.setOnClickListener(v->r.run());root.addView(b);if(locked)controls.add(b);return b;}
 Spinner spinner(String... items){Spinner s=new Spinner(this);s.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_spinner_dropdown_item,items));root.addView(s);controls.add(s);return s;}
 void lock(boolean v){busy=v;for(View x:controls)x.setEnabled(!v);stop.setEnabled(v||proc!=null);}
 void check()throws IOException{if(canceled.get()||dead)throw new InterruptedIOException("用户停止");}
 static String read(InputStream in)throws IOException{ByteArrayOutputStream b=new ByteArrayOutputStream();byte[] buf=new byte[8192];int n;while((n=in.read(buf))!=-1)b.write(buf,0,n);return b.toString("UTF-8");}
 static String read(File f)throws IOException{try(InputStream in=new FileInputStream(f)){return read(in);}}
 static String hex(byte[] b){StringBuilder h=new StringBuilder(b.length*2);for(byte x:b)h.append(String.format(Locale.ROOT,"%02x",x&255));return h.toString();}
 String mem(){StringBuilder s=new StringBuilder(" app_pss_kib="+Debug.getPss());try{ActivityManager.MemoryInfo m=new ActivityManager.MemoryInfo();((ActivityManager)getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(m);s.append(" avail_kib=").append(m.availMem/1024).append(" low=").append(m.lowMemory);}catch(Exception ignored){}if(pid>0)try(BufferedReader b=new BufferedReader(new FileReader("/proc/"+pid+"/status"))){String l;while((l=b.readLine())!=null)if(l.startsWith("VmRSS:")||l.startsWith("VmHWM:")||l.startsWith("VmSwap:")||l.startsWith("Threads:"))s.append(" ").append(l.replaceAll("\\s+"," "));}catch(Exception e){s.append(" native_mem_unavailable");}if(pid>0)try(BufferedReader b=new BufferedReader(new FileReader("/proc/"+pid+"/stat"))){String l=b.readLine();String[] f=l.substring(l.lastIndexOf(')')+2).split("\\s+");s.append(" proc_state=").append(f[0]).append(" user_ticks=").append(f[11]).append(" sys_ticks=").append(f[12]);}catch(Exception ignored){}return s.toString();}
 String process(){java.lang.Process p=proc;return p==null?"none":p.isAlive()?"alive":"exit="+p.exitValue();}
 @Override public void onCreate(Bundle saved){super.onCreate(saved);getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);ScrollView scroll=new ScrollView(this);root=new LinearLayout(this);root.setOrientation(1);root.setPadding(24,36,24,44);scroll.addView(root);setContentView(scroll);
 label("蓝星 MNN 视觉实验室 0.1.9",24);label("实际后端取证 · CPU/KleidiAI/OpenCL · 独立安装",16);status=label("读取模型清单",17);
 dir=new File(getFilesDir(),"model");dir.mkdirs();logFile=new File(getFilesDir(),"diagnostic-v019.txt");
 if(logFile.length()>4*1024*1024){File old=new File(getFilesDir(),"diagnostic-v019.previous.txt");old.delete();logFile.renameTo(old);}
 try(InputStream in=getAssets().open("weights.json")){manifest=new JSONObject(read(in));files=manifest.getJSONArray("files");}catch(Exception e){status.setText(e.toString());return;}
 button("下载官方MNN模型（约1.48GB，自动跳过已验证文件）",this::download,true);
 button("导入完整模型 ZIP（选一个文件）",()->pick(21,"*/*",false),true);
  button("导出模型 ZIP 到手机公共存储",this::chooseExport,true);
  button("导入散装模型文件（兼容旧版）",()->pick(20,"*/*",true),true);
 label("推理模式（切换时自动重启计算进程；GPU失败不降级）",16);mode=spinner("A MNN CPU 原生（KleidiAI关闭）","B MNN CPU + KleidiAI","C OpenCL视觉 + CPU/KleidiAI语言","D OpenCL视觉 + OpenCL语言");mode.setSelection(1);
  label("正确性对照（方案5强制A，其余默认建议B）",16);scheme=spinner("1 原逻辑 · greedy","2 仅恢复官方mixed采样","3 仅结构化图片及逐Token生成","4 仅运行时高精度","5 仅原生CPU（关闭KleidiAI）","6 官方采样＋结构化图片及逐Token生成");scheme.setSelection(1);
 label("图片长边",16);side=spinner("480","720","1080","1536","原图（安全上限2048）");side.setSelection(0);
 label("视觉Token上限（预缩放，非模型原生参数）",16);budget=spinner("不额外限制","256","512","1024");budget.setSelection(0);
 label("CPU线程（独立于GPU调优）",16);threads=spinner("4","6","8");threads.setSelection(1);
  label("GPU内核调优（仅C/D档）",16);tune=spinner("NONE 禁止调优（默认）","FAST 快速调优");tune.setSelection(0);
 label("最大生成Token",16);limit=spinner("512","1024","2048");limit.setSelection(1);
 speak=new CheckBox(this);speak.setText("离线流式朗读");speak.setChecked(true);root.addView(speak);controls.add(speak);
 record=new CheckBox(this);record.setText("将识别正文记录到本地诊断日志");record.setChecked(false);root.addView(record);controls.add(record);
 button("手机原相机拍照",this::photo,true);button("选择相册原图",()->pick(12,"image/*",false),true);info=label("未选图",15);
 button("预加载模型（用于热启动测速）",this::preload,true);button("预热当前图片（不朗读，完成真实推理）",()->recognize(true),true);button("开始识别（重复点击可测常驻）",()->recognize(false),true);stop=button("停止 / 释放模型",this::stopNow,false);
 output=label("",18);button("复制识别结果",()->copy(output.getText().toString()),false);
 button("复制本轮会话日志",()->{synchronized(logs){copy(logs.toString());}},false);
 button("分享完整诊断文件",this::shareLog,false);
 diag=label("",13);button("刷新诊断摘要",()->{synchronized(logs){diag.setText(logs.substring(Math.max(0,logs.length()-14000)));}},false);
 tts=new TextToSpeech(this,r->ui(()->{if(r==TextToSpeech.SUCCESS&&tts!=null){try{Voice best=null;for(Voice v:tts.getVoices())if(!v.isNetworkConnectionRequired()&&"zh".equals(v.getLocale().getLanguage())&&(best==null||v.getQuality()>best.getQuality()))best=v;voiceReady=best!=null&&tts.setVoice(best)==TextToSpeech.SUCCESS;}catch(Exception ignored){}tts.setOnUtteranceProgressListener(new UtteranceProgressListener(){public void onStart(String id){if(id.startsWith(seq.get()+":")&&firstTts.compareAndSet(-1,now()-started))log("TTS_ON_START ms="+firstTts.get()+" callback_only=true");}public void onDone(String id){}public void onError(String id){log("TTS_ERROR");}});}log("offline_tts_ready="+voiceReady);}));
 heartbeat.scheduleWithFixedDelay(()->{if(busy&&!dead)log("HEARTBEAT elapsed_ms="+(now()-phaseAt)+" process="+process()+mem());},2,2,TimeUnit.SECONDS);
 log("SESSION v=0.1.9 soc="+Build.SOC_MODEL+" sdk="+Build.VERSION.SDK_INT+" mnn=c35f14f3ab5cb65094863b9a0e888370b027a670 model_revision="+manifest.optString("revision")+" timing=request_not_shutter");refresh();lock(false);
 }
 void copy(String s){((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("蓝星",s));Toast.makeText(this,"已复制",Toast.LENGTH_SHORT).show();}
 void shareLog(){try{File c=new File(getCacheDir(),"captures");c.mkdirs();File f=new File(c,"BlueStar_MNN_Diagnostics.txt");synchronized(logs){try(InputStream in=new FileInputStream(logFile);OutputStream out=new FileOutputStream(f)){byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1)out.write(b,0,n);}}Uri u=FileProvider.getUriForFile(this,getPackageName()+".files",f);Intent i=new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM,u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);startActivity(Intent.createChooser(i,"分享诊断日志"));}catch(Exception e){state(e.toString());}}
 File file(JSONObject m)throws JSONException{return new File(dir,m.getString("name"));}
 boolean ready(JSONObject m)throws Exception{File f=file(m),stamp=new File(dir,f.getName()+".verified");return f.isFile()&&f.length()==m.getLong("bytes")&&stamp.isFile()&&read(stamp).equals(m.getString("sha256"));}
 boolean allReady()throws Exception{for(int i=0;i<files.length();i++)if(!ready(files.getJSONObject(i)))return false;return true;}
 void refresh(){try{int n=0;for(int i=0;i<files.length();i++)if(ready(files.getJSONObject(i)))n++;status.setText("模型已验证 "+n+"/"+files.length());}catch(Exception e){status.setText(e.toString());}}
 void writeModel(JSONObject m,InputStream in)throws Exception{File f=file(m),tmp=new File(dir,f.getName()+".part"),stamp=new File(dir,f.getName()+".verified");long expected=m.getLong("bytes"),count=0,last=0;if(in==null)throw new IOException("文件不可读取");if(dir.getUsableSpace()<expected+32L*1024*1024)throw new IOException("剩余存储不足");MessageDigest md=MessageDigest.getInstance("SHA-256");byte[] buf=new byte[262144];log("MODEL_IMPORT_BEGIN name="+f.getName()+" expected_bytes="+expected);try{try(OutputStream out=new BufferedOutputStream(new FileOutputStream(tmp))){int n;while((n=in.read(buf))!=-1){check();count+=n;if(count>expected)throw new IOException("大小不符 "+f.getName()+" expected="+expected+" received_at_least="+count);md.update(buf,0,n);out.write(buf,0,n);if(now()-last>400){last=now();state(f.getName()+" "+(count*100/expected)+"%");}}}String sha=hex(md.digest());if(count!=expected||!sha.equals(m.getString("sha256")))throw new IOException("校验失败 "+f.getName()+" expected="+expected+" actual="+count+" actual_sha="+sha);stamp.delete();if(f.exists()&&!f.delete())throw new IOException("无法替换文件");if(!tmp.renameTo(f))throw new IOException("无法保存文件");try(OutputStream out=new FileOutputStream(stamp)){out.write(sha.getBytes(StandardCharsets.UTF_8));}log("MODEL_VERIFIED name="+f.getName()+" bytes="+count+" sha256="+sha);}finally{tmp.delete();}}
 void download(){if(busy)return;canceled.set(false);lock(true);worker.execute(()->{try{release();phase("download");for(int i=0;i<files.length();i++){JSONObject m=files.getJSONObject(i);if(ready(m)){log("MODEL_REUSE "+m.getString("name"));continue;}String url="https://huggingface.co/"+manifest.getString("repo")+"/resolve/"+manifest.getString("revision")+"/"+m.getString("name");HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();c.setConnectTimeout(30000);c.setReadTimeout(30000);c.setInstanceFollowRedirects(true);c.setRequestProperty("Accept-Encoding","identity");transfer=c;try{int code=c.getResponseCode();log("DOWNLOAD name="+m.getString("name")+" http="+code+" content_length="+c.getContentLengthLong());if(code!=200||!"https".equals(c.getURL().getProtocol()))throw new IOException("HTTP "+code);try(InputStream in=c.getInputStream()){writeModel(m,in);}}finally{transfer=null;c.disconnect();}}phase("idle");ui(()->{refresh();lock(false);});}catch(Throwable e){fail(e);}});}
 void chooseExport(){try{if(!allReady()){state("请先完成模型下载或导入");return;}Intent doc=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/zip").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"BlueStar_MNN_Qwen3VL_2B_9e49ec71.zip");startActivityForResult(doc,22);}catch(Exception e){state(e.toString());}}
  JSONObject knownModel(String name)throws Exception{for(int n=0;n<files.length();n++){JSONObject m=files.getJSONObject(n);if(m.getString("name").equals(name))return m;}throw new IOException("ZIP含未知文件: "+name);}
  void importZip(Uri uri)throws Exception{
    Set<String> seen=new HashSet<>();
    try(InputStream raw=getContentResolver().openInputStream(uri)){
      if(raw==null)throw new IOException("ZIP无法打开");
      try(ZipInputStream z=new ZipInputStream(new BufferedInputStream(raw))){
        ZipEntry e;while((e=z.getNextEntry())!=null){check();String name=e.getName();
          if(e.isDirectory()||name.contains("/")||name.contains("\\")||!seen.add(name))throw new IOException("ZIP结构不合法: "+name);
          JSONObject m=knownModel(name);long size=m.getLong("bytes");
          if(e.getSize()>=0&&e.getSize()!=size)throw new IOException("ZIP文件大小不符: "+name);
          if(ready(m)){MessageDigest md=MessageDigest.getInstance("SHA-256");byte[] b=new byte[262144];long count=0;int n;while((n=z.read(b))!=-1){check();count+=n;if(count>size)throw new IOException("ZIP条目超出预期");md.update(b,0,n);}if(count!=size||!hex(md.digest()).equals(m.getString("sha256")))throw new IOException("ZIP校验失败: "+name);log("ZIP_REUSE_VERIFIED "+name);}
          else writeModel(m,z);
          z.closeEntry();
        }
      }
    }
    if(seen.size()!=files.length()||!allReady())throw new IOException("ZIP不完整，需要全部7个文件");
    log("ZIP_IMPORT_COMPLETE entries="+seen.size()+" revision="+manifest.getString("revision"));
  }
  void exportZip(Uri uri)throws Exception{
    if(!allReady())throw new IOException("模型不完整");
    boolean ok=false;
    try(OutputStream raw=getContentResolver().openOutputStream(uri,"w")){
      if(raw==null)throw new IOException("目标文件不可写");
      try(ZipOutputStream z=new ZipOutputStream(new BufferedOutputStream(raw))){
        z.setLevel(0);byte[] b=new byte[262144];
        for(int k=0;k<files.length();k++){check();JSONObject m=files.getJSONObject(k);File model=file(m);z.putNextEntry(new ZipEntry(model.getName()));MessageDigest md=MessageDigest.getInstance("SHA-256");long count=0;int n;
          try(InputStream in=new FileInputStream(model)){while((n=in.read(b))!=-1){check();count+=n;if(count>m.getLong("bytes"))throw new IOException("模型文件变更");md.update(b,0,n);z.write(b,0,n);}}
          if(count!=m.getLong("bytes")||!hex(md.digest()).equals(m.getString("sha256")))throw new IOException("模型校验失败: "+model.getName());
          z.closeEntry();state("导出模型 "+(k+1)+"/"+files.length());log("ZIP_EXPORT_VERIFIED "+model.getName());
        }z.finish();
      }ok=true;
    }finally{if(!ok)try{DocumentsContract.deleteDocument(getContentResolver(),uri);}catch(Exception ignored){}}
    log("ZIP_EXPORT_COMPLETE");
  }
  void pick(int req,String mime,boolean multiple){try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType(mime).addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE,multiple),req);}catch(Exception e){state(e.toString());}}
 void photo(){try{File c=new File(getCacheDir(),"captures");c.mkdirs();pending=File.createTempFile("capture-",".jpg",c);Uri u=FileProvider.getUriForFile(this,getPackageName()+".files",pending);Intent i=new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT,u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);i.setClipData(ClipData.newRawUri("photo",u));startActivityForResult(i,13);}catch(Exception e){state(e.toString());}}
 String display(Uri u){try(Cursor c=getContentResolver().query(u,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){if(c!=null&&c.moveToFirst())return c.getString(0);}return "";}
 void accept(File f){if(selected!=null&&!selected.equals(f))selected.delete();selected=f;BitmapFactory.Options b=new BitmapFactory.Options();b.inJustDecodeBounds=true;BitmapFactory.decodeFile(f.getPath(),b);info.setText("原图 "+b.outWidth+"×"+b.outHeight+" · "+f.length()+" bytes");log("IMAGE_SELECTED w="+b.outWidth+" h="+b.outHeight+" bytes="+f.length());}
 @Override protected void onActivityResult(int req,int result,Intent data){super.onActivityResult(req,result,data);if(req==13){File f=pending;pending=null;if(result==RESULT_OK&&f!=null&&f.length()>0)accept(f);else if(f!=null)f.delete();return;}if(result!=RESULT_OK||data==null)return;ArrayList<Uri> us=new ArrayList<>();if(data.getClipData()!=null){for(int i=0;i<data.getClipData().getItemCount();i++)us.add(data.getClipData().getItemAt(i).getUri());}else if(data.getData()!=null)us.add(data.getData());if(us.isEmpty())return;canceled.set(false);lock(true);worker.execute(()->{try{if(req==21){release();phase("zip_import");importZip(us.get(0));phase("idle");ui(()->{refresh();lock(false);});}else if(req==22){release();phase("zip_export");exportZip(us.get(0));phase("idle");ui(()->{status.setText("完整模型ZIP已导出，请保留到公共存储");lock(false);});}else if(req==20){release();phase("import");for(Uri u:us){String name=display(u);JSONObject found=null;for(int i=0;i<files.length();i++){JSONObject m=files.getJSONObject(i);if(m.getString("name").equals(name)){found=m;break;}}if(found==null)throw new IOException("未知文件名 "+name+"，请保留原始文件名");if(ready(found))continue;try(InputStream in=getContentResolver().openInputStream(u)){writeModel(found,in);}}phase("idle");ui(()->{refresh();lock(false);});}else if(req==12){File f=File.createTempFile("album-",".img",getCacheDir());try(InputStream in=getContentResolver().openInputStream(us.get(0));OutputStream out=new FileOutputStream(f)){byte[] buf=new byte[65536];int n;long total=0;if(in==null)throw new IOException("图片不可读");while((n=in.read(buf))!=-1){check();total+=n;if(total>64L*1024*1024)throw new IOException("图片过大");out.write(buf,0,n);}}ui(()->{accept(f);lock(false);});}}catch(Throwable e){fail(e);}});}
 void release(){java.lang.Process p=proc;log("RELEASE before="+process()+" pid="+pid);if(p!=null){p.destroy();try{if(!p.waitFor(1200,TimeUnit.MILLISECONDS)){p.destroyForcibly();if(!p.waitFor(5000,TimeUnit.MILLISECONDS))throw new IllegalStateException("旧进程未退出，拒绝加载新模型");}}catch(InterruptedException e){p.destroyForcibly();Thread.currentThread().interrupt();throw new IllegalStateException(e);}log("RELEASE exit="+p.exitValue()+(p instanceof RemoteRunner?" transport_status_only=true":""));if(p instanceof RemoteRunner)((RemoteRunner)p).closeStreams();}proc=null;pid=0;loadedMode=-1;loadedThreads=-1;loadedTune=-1;loadedScheme=-1;reader=null;writer=null;}
 void stopNow(){log("USER_STOP "+process());canceled.set(true);seq.incrementAndGet();if(tts!=null)tts.stop();HttpURLConnection c=transfer;if(c!=null)c.disconnect();java.lang.Process p=proc;if(p!=null)p.destroy();if(!busy){lock(true);worker.execute(()->{try{release();phase("idle");ui(()->{status.setText("模型已释放");lock(false);});}catch(Throwable e){fail(e);}});}else status.setText("正在停止");}
 void fail(Throwable e){log("ERROR type="+e.getClass().getName()+" message="+e.getMessage()+" canceled="+canceled.get()+" process="+process()+mem());try{release();}catch(Throwable x){log("RELEASE_ERROR "+x);}phase("idle");ui(()->{status.setText(canceled.get()?"已停止":"失败："+e.getMessage());lock(false);});}
 void ensure(int m,int n,int tuning,int s)throws Exception{if(proc!=null&&proc.isAlive()&&loadedMode==m&&loadedThreads==n&&loadedTune==tuning&&loadedScheme==s){log("SERVER_REUSED pid="+pid+" mode="+m);return;}release();check();phase("load");String exe=m==0?"libmnnvlm_plain.so":m==1?"libmnnvlm_kai.so":"libmnnvlm_worker.so";String vision=m>=2?"opencl":"cpu",llm=m==3?"opencl":"cpu";File tmp=new File(getCacheDir(),"runtime-v019-"+m+"-"+n+"-t"+tuning+"-s"+s);tmp.mkdirs();
 JSONObject cfg=new JSONObject(read(new File(dir,"config.json")));cfg.put("base_dir",dir.getAbsolutePath()+"/").put("backend_type",llm).put("thread_num",n).put("async",false).put("reuse_kv",false).put("tmp_path",tmp.getAbsolutePath());if(s!=2&&s!=6)cfg.put("sampler_type","greedy");if(s==4)cfg.put("precision","high");cfg.put("bd_correctness_scheme",s);JSONObject mm=cfg.optJSONObject("mllm");if(mm==null)mm=new JSONObject();mm.put("backend_type",vision).put("thread_num",n);if(s==4)mm.put("precision","high");cfg.put("mllm",mm);cfg.put("bd_gpu_mode",tuning);log("GPU_POLICY cpu_threads="+n+" requested_mode="+tuning+" (NONE_BUFFER=65 FAST_BUFFER=80)");
 File config=new File(tmp,"config.json");try(OutputStream out=new FileOutputStream(config)){out.write(cfg.toString().getBytes(StandardCharsets.UTF_8));}
 log("CONFIG_REQUEST scheme="+s+" mode="+m+" exe="+exe+" vision="+vision+" llm="+llm+" threads="+n+" config="+cfg.toString());
 if(m>=2){log("TRANSPORT android_bound_service_jni mode="+m);proc=RemoteRunner.start(this,config.getAbsolutePath(),m,()->canceled.get()||dead);}else{log("TRANSPORT executable_cpu_control mode="+m);ProcessBuilder b=new ProcessBuilder(new File(getApplicationInfo().nativeLibraryDir,exe).getAbsolutePath(),config.getAbsolutePath());b.directory(tmp);b.redirectErrorStream(true);proc=b.start();}java.lang.Process p=proc;reader=new BufferedReader(new InputStreamReader(p.getInputStream(),StandardCharsets.UTF_8));writer=new BufferedWriter(new OutputStreamWriter(p.getOutputStream(),StandardCharsets.UTF_8));Thread watcher=new Thread(()->{try{int code=p.waitFor();log("NATIVE_EXIT code="+code+" canceled="+canceled.get()+(p instanceof RemoteRunner?" transport_status_only=true":""));}catch(InterruptedException ignored){}});watcher.setDaemon(true);watcher.start();
 boolean clDevice=false;String line;while((line=reader.readLine())!=null){check();log("NATIVE "+line);if(m>=2){if(line.startsWith("BD_CL_DEVICE "))clDevice=true;if(line.contains("OpenCL init error")||line.contains("Can't Find type=3 backend")||line.contains("set multi tuning mode is not permitted")||line.startsWith("BD_ERROR"))throw new IOException("GPU 初始化失败，禁止回退: "+line);}if(line.startsWith("BD_START pid=")){try{pid=Integer.parseInt(line.substring(13).split(" ")[0]);}catch(Exception ignored){}}if(line.startsWith("BD_READY ")){if(m>=2&&!clDevice)throw new IOException("缺少 MNN OpenCL 设备取证，禁止推理");loadedMode=m;loadedThreads=n;loadedTune=tuning;loadedScheme=s;return;}if(line.startsWith("BD_LOAD_FAIL"))throw new IOException("模型加载失败");}throw new IOException("原生进程启动失败 "+process());}
 void queue(String s,boolean end,int g,boolean enabled){if(!enabled||!voiceReady||tts==null||seq.get()!=g)return;speechBuffer.append(s);while(speechBuffer.length()>0){int idx=-1;for(int i=0;i<speechBuffer.length();i++)if("。！？；，\n".indexOf(speechBuffer.charAt(i))>=0){idx=i;break;}if(idx<0&&speechBuffer.length()>=20)idx=19;if(idx<0&&end)idx=speechBuffer.length()-1;if(idx<0)break;String a=speechBuffer.substring(0,idx+1);speechBuffer.delete(0,idx+1);if(!a.trim().isEmpty()&&tts.speak(a,TextToSpeech.QUEUE_ADD,null,g+":"+(++utt))==TextToSpeech.SUCCESS&&firstQueue<0){firstQueue=now()-started;log("TTS_ENQUEUE ms="+firstQueue);}}}
 int value(String s,String key){try{for(String p:s.split(" "))if(p.startsWith(key+"="))return Integer.parseInt(p.substring(key.length()+1));}catch(Exception ignored){}return -1;}
 void preload(){if(busy)return;try{if(!allReady()){state("请先完成模型下载或导入");return;}}catch(Exception e){state(e.toString());return;}final int s=scheme.getSelectedItemPosition()+1,m=s==5?0:mode.getSelectedItemPosition(),n=Integer.parseInt(threads.getSelectedItem().toString()),tuning=m>=2?(tune.getSelectedItemPosition()==0?65:80):0;canceled.set(false);lock(true);worker.execute(()->{try{long t=now();ensure(m,n,tuning,s);check();long elapsed=now()-t;log("PRELOAD_DONE scheme="+s+" mode="+m+" pid="+pid+" elapsed_ms="+elapsed);phase("idle");ui(()->{status.setText("模型已常驻，可以开始热启动测速");lock(false);});}catch(Throwable e){fail(e);}});}
  void recognize(boolean warmup){if(busy)return;try{if(!allReady()){status.setText("请先完成模型下载或导入");return;}}catch(Exception e){state(e.toString());return;}if(selected==null){status.setText("请先选择图片");return;}
 final int plan=scheme.getSelectedItemPosition()+1,m=plan==5?0:mode.getSelectedItemPosition(),cap=new int[]{480,720,1080,1536,0}[side.getSelectedItemPosition()],maxVisual=new int[]{0,256,512,1024}[budget.getSelectedItemPosition()],n=Integer.parseInt(threads.getSelectedItem().toString()),max=Integer.parseInt(limit.getSelectedItem().toString()),g=seq.incrementAndGet(),tuning=m>=2?(tune.getSelectedItemPosition()==0?65:80):0;final boolean voice=!warmup&&speak.isChecked(),save=record.isChecked();final File src=selected;run=g;started=now();firstTts.set(-1);firstQueue=-1;speechBuffer.setLength(0);if(tts!=null)tts.stop();output.setText("");canceled.set(false);lock(true);phase("prepare");log("BEGIN scheme="+plan+" warmup="+warmup+" tuning="+tuning+" mode="+m+" cap="+cap+" visual_cap="+maxVisual+" threads="+n+" max_new_tokens="+max+" process="+process()+mem());
 worker.execute(()->{File img=null;try{long pstart=now();BitmapFactory.Options meta=new BitmapFactory.Options();meta.inJustDecodeBounds=true;BitmapFactory.decodeFile(src.getPath(),meta);if(meta.outWidth<=0||meta.outHeight<=0)throw new IOException("无效图片");int longEdge=Math.max(meta.outWidth,meta.outHeight);if(cap==0&&longEdge>2048&&maxVisual==0)throw new IOException("原图超过2048安全上限，请选择Token上限或1536档");double ratio=cap==0?1:Math.min(1.0,(double)cap/longEdge);int w=Math.max(32,(int)Math.round(meta.outWidth*ratio)),h=Math.max(32,(int)Math.round(meta.outHeight*ratio));
 if(maxVisual>0){while((long)Math.max(1,Math.round(w/32f))*Math.max(1,Math.round(h/32f))>maxVisual){w=Math.max(32,(int)(w*0.97));h=Math.max(32,(int)(h*0.97));}}
 if(Math.max(w,h)>2048)throw new IOException("实际输入超过2048安全上限");final int tw=w,th=h;
 Bitmap bitmap=ImageDecoder.decodeBitmap(ImageDecoder.createSource(src),(d,i,s)->{d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);d.setTargetSize(tw,th);});
 img=File.createTempFile("mnn-input-",".png",getCacheDir());w=bitmap.getWidth();h=bitmap.getHeight();try(OutputStream out=new FileOutputStream(img)){if(!bitmap.compress(Bitmap.CompressFormat.PNG,100,out))throw new IOException("图片编码失败");}finally{bitmap.recycle();}
 MessageDigest md=MessageDigest.getInstance("SHA-256");try(InputStream in=new FileInputStream(img)){byte[] buf=new byte[65536];int k;while((k=in.read(buf))!=-1)md.update(buf,0,k);}
 log("IMAGE_PREP source="+meta.outWidth+"x"+meta.outHeight+" requested_cap="+cap+" submitted="+w+"x"+h+" predicted_aligned_tokens="+(Math.round(w/32f)*Math.round(h/32f))+" sha256="+hex(md.digest())+" bytes="+img.length()+" prepare_ms="+(now()-pstart));
 boolean reused=proc!=null&&proc.isAlive()&&loadedMode==m&&loadedThreads==n&&loadedTune==tuning&&loadedScheme==plan;long l=now();ensure(m,n,tuning,plan);long load=now()-l;check();phase("native_request");long dispatch=now();writer.write("RUN "+w+" "+h+" "+max+" "+plan+" "+img.getAbsolutePath()+"\n");writer.flush();state("识别中…");
 ByteArrayOutputStream raw=new ByteArrayOutputStream();String shown="";long first=-1;boolean end=false;int actualW=-1,actualH=-1,actualTok=-1,visionCl=-1,visionCpu=-1,llmCl=-1,llmCpu=-1,decodeCl=-1,decodeCpu=-1,kaiV=0,kaiPre=0,kaiDec=0,nativeStatus=-1;String line;
 while((line=reader.readLine())!=null){check();if(line.startsWith("BOUT ")){String hx=line.substring(5);if(hx.length()%2!=0)throw new IOException("流协议损坏");for(int i=0;i<hx.length();i+=2)raw.write(Integer.parseInt(hx.substring(i,i+2),16));String s=raw.toString("UTF-8");while(s.endsWith("\uFFFD"))s=s.substring(0,s.length()-1);if(!s.startsWith(shown))throw new IOException("流式UTF8不一致");String delta=s.substring(shown.length());shown=s;if(!delta.isEmpty()){if(first<0&&!delta.trim().isEmpty()){first=now()-started;phase("generation");log("FIRST_TEXT ms="+first+" request_to_first_ms="+(now()-dispatch)+mem());}if(shown.length()<=256||shown.length()-delta.length()<256)log("OUTPUT_PREFIX "+JSONObject.quote(shown.substring(0,Math.min(256,shown.length()))));String chunk=delta;ui(()->{if(seq.get()==g){output.append(chunk);queue(chunk,false,g,voice);}});}continue;}
 log("NATIVE "+line);if(m>=2&&(line.contains("OpenCL init error")||line.contains("Can't Find type=3 backend")))throw new IOException("推理期间GPU回退，结果无效: "+line);if(line.startsWith("BD_VISION_BEGIN"))phase("vision");if(line.startsWith("BD_VISION_END")){actualW=value(line,"internal_w");actualH=value(line,"internal_h");actualTok=value(line,"image_tokens");phase("prefill");}
 if(line.startsWith("BD_ACTUAL ")){int ph=value(line,"phase"),cl=value(line,"cl_heavy"),cpu=value(line,"cpu_heavy");int kai=Math.max(0,value(line,"kai_dot"))+Math.max(0,value(line,"kai_i8mm"))+Math.max(0,value(line,"kai_sme"))+Math.max(0,value(line,"kai_other"));if(ph==1){visionCl=cl;visionCpu=cpu;kaiV=kai;}if(ph==2){llmCl=cl;llmCpu=cpu;kaiPre=kai;}if(ph==3){decodeCl=cl;decodeCpu=cpu;kaiDec=kai;}}
 if(line.startsWith("BD_METRICS "))nativeStatus=value(line,"status");if(line.equals("BD_END")){end=true;break;}if(line.startsWith("BD_ERROR"))throw new IOException(line);}
 if(!end||first<0||actualTok<=0||(nativeStatus!=1&&nativeStatus!=2))throw new IOException("无有效视觉/文字输出或原生状态异常 status="+nativeStatus+" tokens="+actualTok);
 String verdict=(m>=2&&visionCl<=0)||(m==3&&(llmCl<=0||decodeCl<=0))?"GPU_NOT_PROVEN":(m>=2&&(visionCpu>0||(m==3&&(llmCpu>0||decodeCpu>0))))?"GPU_MIXED_WITH_CPU_HEAVY":(m==0||m==1)&&(visionCl>0||llmCl>0||decodeCl>0)?"UNEXPECTED_GPU":m==2&&(llmCl>0||decodeCl>0)?"UNEXPECTED_LANGUAGE_GPU":(visionCl<0||visionCpu<0||llmCl<0||llmCpu<0||decodeCl<0||decodeCpu<0)?"BACKEND_EVIDENCE_INCOMPLETE":"BACKEND_MATCH_OBSERVED";
 if(m==1&&kaiV+kaiPre+kaiDec==0)verdict+=" KLEIDIAI_NOT_OBSERVED";if(m==0&&kaiV+kaiPre+kaiDec>0)verdict+=" UNEXPECTED_KLEIDIAI";
 if(m>=2&&verdict.equals("GPU_NOT_PROVEN"))throw new IOException("GPU实际重型算子为零，拒绝将CPU回退当成GPU测试");
  if(maxVisual>0&&actualTok>maxVisual)verdict+=" TOKEN_CAP_MISMATCH";
 if(actualW!=Math.round(w/32f)*32||actualH!=Math.round(h/32f)*32)verdict+=" INTERNAL_SIZE_MISMATCH";
 long total=now()-started;log("RESULT scheme="+plan+" warmup="+warmup+" tuning="+tuning+" mode="+m+" reused="+reused+" load_or_reuse_ms="+load+" first_text_ms="+first+" total_ms="+total+" chars="+shown.length()+" internal="+actualW+"x"+actualH+" image_tokens="+actualTok+" vision_cl_heavy="+visionCl+" vision_cpu_heavy="+visionCpu+" prefill_cl_heavy="+llmCl+" prefill_cpu_heavy="+llmCpu+" decode_cl_heavy="+decodeCl+" decode_cpu_heavy="+decodeCpu+" kai_vision="+kaiV+" kai_prefill="+kaiPre+" kai_decode="+kaiDec+" verdict="+verdict+mem());if(save)log("OCR_OUTPUT "+JSONObject.quote(shown));String v=verdict;long f=first;phase("idle");ui(()->{if(seq.get()==g){queue("",true,g,voice);status.setText((warmup?"预热完成（未朗读） · ":"首字 ")+f+" ms · "+v);}lock(false);});
 }catch(Throwable e){fail(e);}finally{if(img!=null)img.delete();}});}
 @Override protected void onDestroy(){dead=true;canceled.set(true);heartbeat.shutdownNow();HttpURLConnection c=transfer;if(c!=null)c.disconnect();java.lang.Process p=proc;if(p!=null)p.destroyForcibly();if(tts!=null){tts.stop();tts.shutdown();}worker.shutdownNow();super.onDestroy();}
}
