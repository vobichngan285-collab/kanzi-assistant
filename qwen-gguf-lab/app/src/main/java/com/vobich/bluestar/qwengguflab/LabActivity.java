package com.vobich.bluestar.qwengguflab;
import android.app.Activity;
import android.app.ActivityManager;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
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
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class LabActivity extends Activity {
 static final int MAX_HISTORY_MESSAGES=6;
 static final String TEST_COPY="清晨，社区图书馆开放了。管理员先整理书架，再核对借阅记录。上午九点，三位读者来到阅览室。第一位查找历史书，第二位借走一本植物图鉴，第三位归还两本小说。午后，志愿者检查窗户和照明设备，记录了编号5931。闭馆前，工作人员核对登记表，确认物品数量无误。";
 static final String OCR="请用中文理解并描述图片中的主要场景、可见物体、位置关系和用途；如果有清晰文字，请按原样转录。看不清的内容明确说明，不要猜测或编造。";
 final ExecutorService worker=Executors.newSingleThreadExecutor();
 final ArrayList<View> controls=new ArrayList<>();
 final ArrayList<JSONObject> conversation=new ArrayList<>();
 final StringBuilder logs=new StringBuilder(), speechBuffer=new StringBuilder();
 final AtomicBoolean canceled=new AtomicBoolean();
 final AtomicInteger generation=new AtomicInteger();
 final AtomicLong startClock=new AtomicLong(), firstAudio=new AtomicLong(-1);
 final ScheduledExecutorService sampler=Executors.newSingleThreadScheduledExecutor();
 final AtomicInteger launchCounter=new AtomicInteger();
 volatile int activeRun=0, nativePid=0, launchId=0;
 volatile String phase="idle";
 volatile long phaseSince=0;
 volatile boolean measuring=false;
 File diagFile;
 final Object diagLock=new Object();
 volatile java.lang.Process server; volatile HttpURLConnection active; volatile boolean dead,busy;
 int port,loadedThreads,utterance,loadedEngine=-1,loadedBudget=-1; String key;
 JSONObject manifest; JSONArray weights,modelSets; int modelIndex=0,loadedModel=-1; Spinner modelChoice; CheckBox recordText; File models,selected,pending;
 LinearLayout root; TextView status,info,output,diagnostic; EditText prompt; Spinner engine,threads,resolution,limit,budget,sampling; CheckBox speech,auto; Button stop;
 TextToSpeech tts; boolean voiceReady; long firstQueue;
 static long now(){return SystemClock.elapsedRealtime();}
 void ui(Runnable r){runOnUiThread(()->{if(!dead)r.run();});}
 TextView label(String s,int size){TextView v=new TextView(this);v.setText(s);v.setTextSize(size);v.setPadding(8,12,8,12);v.setTextIsSelectable(true);root.addView(v);return v;}
 Button button(String s,Runnable r,boolean locked){Button b=new Button(this);b.setText(s);b.setAllCaps(false);b.setOnClickListener(v->r.run());root.addView(b);if(locked)controls.add(b);return b;}
 Spinner spinner(String... s){Spinner v=new Spinner(this);v.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_spinner_dropdown_item,s));root.addView(v);controls.add(v);return v;}
 void log(String s){
 String line="t="+now()+" run="+activeRun+" launch="+launchId+" phase="+phase+" "+s;
 synchronized(diagLock){
 logs.append(line).append('\n');if(logs.length()>120000)logs.delete(0,logs.length()-100000);
 if(diagFile!=null){try(FileOutputStream out=new FileOutputStream(diagFile,true)){out.write((line+"\n").getBytes(StandardCharsets.UTF_8));}catch(IOException ignored){}}
 }
 ui(()->{if(diagnostic!=null){synchronized(diagLock){diagnostic.setText(logs.toString());}}});
 }
 String logSnapshot(){synchronized(diagLock){return logs.toString();}}
 void phase(String p){phase=p;phaseSince=now();log("stage "+p);}
 String procState(java.lang.Process p){if(p==null)return "none";try{return p.isAlive()?"alive":"exit="+p.exitValue();}catch(Exception e){return "unavailable";}}
 String mem(){
 StringBuilder b=new StringBuilder();
 try{ActivityManager.MemoryInfo m=new ActivityManager.MemoryInfo();((ActivityManager)getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(m);b.append(" sys_avail_kib=").append(m.availMem/1024).append(" low=").append(m.lowMemory).append(" app_pss_kib=").append(Debug.getPss());}catch(Exception e){b.append(" sys_mem_unavailable");}
 int pid=nativePid;b.append(" native_pid=").append(pid);
 if(pid>0){try(BufferedReader r=new BufferedReader(new FileReader("/proc/"+pid+"/status"))){String line;while((line=r.readLine())!=null)if(line.startsWith("VmRSS:")||line.startsWith("VmHWM:")||line.startsWith("VmSwap:")||line.startsWith("Threads:"))b.append(" ").append(line.replaceAll("\\s+"," ").replace(": ","="));}catch(Exception e){b.append(" native_proc_status=unavailable");}}
 if(pid>0){try(BufferedReader r=new BufferedReader(new FileReader("/proc/"+pid+"/stat"))){String s=r.readLine();int end=s.lastIndexOf(')');String[] f=s.substring(end+2).split("\\s+");b.append(" proc_state=").append(f[0]).append(" minflt=").append(f[7]).append(" majflt=").append(f[9]).append(" user_ticks=").append(f[11]).append(" sys_ticks=").append(f[12]);}catch(Exception e){b.append(" native_proc_stat=unavailable");}}
 return b.toString();
 }
 void sample(){if(!measuring||dead)return;try{log("heartbeat phase_elapsed_ms="+(now()-phaseSince)+" process="+procState(server)+" canceled="+canceled.get()+mem());}catch(Throwable ignored){}}
 void exception(Throwable t){StringBuilder b=new StringBuilder("exception type=").append(t.getClass().getName()).append(" message=").append(String.valueOf(t.getMessage()).replaceAll("[\\r\\n]+"," ")).append(" canceled=").append(canceled.get()).append(" process=").append(procState(server));Throwable c=t.getCause();if(c!=null)b.append(" cause=").append(c.getClass().getName());for(StackTraceElement f:t.getStackTrace()){b.append(" at=").append(f.getClassName()).append(".").append(f.getMethodName()).append(":").append(f.getLineNumber());if(b.length()>1800)break;}log(b.toString());}
 void nativeLog(String line,int launch,String secret){
 String safe=line.replace(secret,"[key]");
 if(safe.contains("QDIAG process_start pid=")){try{int pid=Integer.parseInt(safe.substring(safe.indexOf("QDIAG process_start pid=")+24).trim());if(launch==launchId)nativePid=pid;}catch(Exception ignored){}}
 if(safe.contains("QDIAG ")||safe.toLowerCase(Locale.ROOT).matches(".*(vulkan|offload|model buffer|compute buffer|kv buffer|using .* backend).*")||safe.matches(".*(prompt eval time|eval time|encoding image|image slice encoded|decoding image batch|image decoded \\(batch|image encoded in|image encode time|failed to encode|failed to decode|out of memory|allocation failed|failed to allocate|GGML_ASSERT|GGML_ABORT|fatal error|signal [0-9]+|terminate called).*")){
 if(safe.length()>1000)safe=safe.substring(0,1000);log("native launch="+launch+" "+safe);
 }
 }
 void lock(boolean v){busy=v;for(View x:controls)x.setEnabled(!v);stop.setEnabled(v||server!=null);}
 void state(String s){ui(()->status.setText(s));}
 void fail(Throwable t){exception(t);measuring=false;String msg=t.getClass().getSimpleName()+": "+String.valueOf(t.getMessage());ui(()->{log("error "+msg);status.setText(canceled.get()?"已停止":"失败："+msg);lock(false);});}
 File model(int i)throws Exception{return new File(models,weights.getJSONObject(i).getString("name"));}
 File stamp(int i)throws Exception{return new File(models,model(i).getName()+".verified");}
 static String readText(File f)throws Exception{try(InputStream in=new FileInputStream(f)){return new String(readAll(in,1024*1024),StandardCharsets.UTF_8);}}
 boolean ready(int i)throws Exception{JSONObject m=weights.getJSONObject(i);return model(i).isFile()&&model(i).length()==m.getLong("bytes")&&stamp(i).isFile()&&readText(stamp(i)).equals(m.getString("sha256"));}
 void refresh(){try{status.setText(ready(0)&&ready(1)?"本地模型权重已校验，可离线问答":"请先导入两份模型 GGUF 文件");}catch(Exception e){status.setText(e.toString());}}
 static byte[] readAll(InputStream in,long max)throws IOException{if(in==null)throw new IOException("无法读取文件");ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] b=new byte[65536];int n;long total=0;while((n=in.read(b))!=-1){total+=n;if(total>max)throw new IOException("文件过大");out.write(b,0,n);}return out.toByteArray();}
 @Override public void onCreate(Bundle b){
 super.onCreate(b);getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
 ScrollView scroll=new ScrollView(this);root=new LinearLayout(this);root.setOrientation(1);root.setPadding(24,24,24,48);scroll.addView(root);setContentView(scroll);
 label("蓝星离线视觉实验室 0.1.0",24);label("Qwen3-VL-2B 本地视觉问答 · 支持最近 3 轮追问 · CPU / Vulkan",15);status=label("读取模型清单…",18);
 models=new File(getFilesDir(),"models");models.mkdirs();
 try(InputStream in=getAssets().open("weights.json")){modelSets=new JSONObject(new String(readAll(in,1024*1024),StandardCharsets.UTF_8)).getJSONArray("models");if(modelSets.length()!=1)throw new IOException("模型清单异常");manifest=modelSets.getJSONObject(0);weights=manifest.getJSONArray("files");if(weights.length()!=2)throw new IOException("模型清单异常");}catch(Exception e){status.setText(e.toString());return;}
 label("固定本地模型",16);modelChoice=spinner("Arm Qwen3-VL-2B · Q4_K_M + Q8_0 mmproj");
 button("导入语言模型 GGUF（约 1.11GB）",()->pick(20,"*/*"),true);button("导入视觉编码器 GGUF（约 445MB）",()->pick(21,"*/*"),true);
 label("推理引擎",16);engine=spinner("A 原始ARM64（历史对照）","B ARM优化 CPU视觉+CPU语言（基线）","C Vulkan视觉+CPU语言","D Vulkan视觉+Vulkan语言");engine.setSelection(1);
 label("CPU线程",16);threads=spinner("4","6","8");
 label("视觉Token上限（内部缩放，影响文字细节）",16);budget=spinner("原厂默认（原始对照）","1024","512","256");budget.setSelection(2);
 label("生成参数",16);sampling=spinner("官方任务推荐（文字/图片自动区分）","原始贪心（对照）","官方generation_config（通用）","实验重复惩罚1.1");sampling.setSelection(0);
 label("图片输入",16);resolution=spinner("原图（不主动缩放）","长边1536","长边1024","长边768");
 label("输出Token上限",16);limit=spinner("512","1024","2048");limit.setSelection(1);
 speech=new CheckBox(this);speech.setText("离线流式朗读");speech.setChecked(true);root.addView(speech);controls.add(speech);
 auto=new CheckBox(this);auto.setText("拍照或选图后自动进行本地视觉理解");auto.setChecked(true);root.addView(auto);controls.add(auto);
 prompt=new EditText(this);prompt.setText(OCR);prompt.setMinLines(2);root.addView(prompt);controls.add(prompt);
 button("恢复当前模型推荐识别指令",()->prompt.setText(defaultPrompt()),true);
 recordText=new CheckBox(this);recordText.setText("将模型回答写入本地诊断日志（默认关闭）");recordText.setChecked(false);root.addView(recordText);controls.add(recordText);
 button("标准长文测试（出师表开头）",()->{prompt.setText("请背诵《出师表》第一段原文，不要解释。");run(false);},true);
 button("标准原文复述测试",()->{prompt.setText("逐字复述下列文字，不增加任何内容："+TEST_COPY);run(false);},true);
 button("手机原相机拍照",this::photo,true);button("选择相册原图",()->pick(12,"image/*"),true);info=label("未选图",15);
 button("开始识别 / 图片问答",()->run(true),true);button("发送文字（继续当前对话）",()->run(false),true);button("清空多轮对话",this::clearConversation,true);
 stop=button("停止 / 释放模型",this::stopNow,false);output=label("",18);
 button("复制结果",()->copy(output.getText().toString()),false);button("复制诊断日志",()->copy(logSnapshot()),false);diagnostic=label("",13);
 diagFile=new File(getFilesDir(),"diagnostics.txt");
 try{if(diagFile.length()>2*1024*1024){File prev=new File(getFilesDir(),"diagnostics.previous.txt");prev.delete();diagFile.renameTo(prev);}if(diagFile.isFile()){try(RandomAccessFile r=new RandomAccessFile(diagFile,"r")){long start=Math.max(0,r.length()-100000);r.seek(start);byte[] b0=new byte[(int)(r.length()-start)];r.readFully(b0);logs.append(new String(b0,StandardCharsets.UTF_8));}}}catch(Exception ignored){}
 sampler.scheduleWithFixedDelay(this::sample,2,2,TimeUnit.SECONDS);
 tts=new TextToSpeech(this,r->ui(()->{if(r==TextToSpeech.SUCCESS&&tts!=null){try{Voice best=null;for(Voice v:tts.getVoices())if(!v.isNetworkConnectionRequired()&&"zh".equals(v.getLocale().getLanguage())&&(best==null||v.getQuality()>best.getQuality()))best=v;voiceReady=best!=null&&tts.setVoice(best)==TextToSpeech.SUCCESS;}catch(Exception ignored){}
 tts.setOnUtteranceProgressListener(new UtteranceProgressListener(){public void onStart(String id){if(!id.startsWith(generation.get()+":"))return;long ms=now()-startClock.get();if(firstAudio.compareAndSet(-1,ms))ui(()->log("tts_on_start_ms="+ms+" callback_only=true"));}public void onDone(String id){}public void onError(String id){ui(()->log("tts_error"));}});}log("offline_tts_ready="+voiceReady);}));
 log("SESSION v=0.1.0 soc="+Build.SOC_MODEL+" sdk="+Build.VERSION.SDK_INT+" runtime=171527522610996f5f0acf12334e185156ca8f44 offline_import_only=1");
 log("model="+manifest.optString("id")+" revision="+manifest.optString("revision")+" Arm Qwen3-VL-2B offline-only experiment; external downloads disabled; local loopback inference only");
 modelChoice.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){public void onNothingSelected(AdapterView<?> p){} public void onItemSelected(AdapterView<?> p,View v,int pos,long id){if(busy||pos==modelIndex)return;try{manifest=modelSets.getJSONObject(pos);weights=manifest.getJSONArray("files");modelIndex=pos;prompt.setText(defaultPrompt());log("MODEL_SELECTED id="+manifest.getString("id")+" revision="+manifest.getString("revision"));refresh();}catch(Exception ex){status.setText(ex.toString());}}});
 refresh();lock(false);
 }
 String defaultPrompt(){return modelIndex==2?"Text Recognition:":modelIndex==3?"请提取图片中的文字内容。":OCR;}
 void copy(String s){((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("蓝星",s));Toast.makeText(this,"已复制",Toast.LENGTH_SHORT).show();}
 void clearConversation(){if(busy)return;conversation.clear();if(tts!=null)tts.stop();output.setText("");status.setText("多轮对话已清空");log("CONVERSATION_CLEAR");}
 void trimConversation(){while(conversation.size()>MAX_HISTORY_MESSAGES){conversation.remove(0);if(!conversation.isEmpty()&&"assistant".equals(conversation.get(0).optString("role")))conversation.remove(0);}}
 boolean hasImageContext(){for(JSONObject m:conversation){JSONArray c=m.optJSONArray("content");if(c!=null)for(int i=0;i<c.length();i++){JSONObject part=c.optJSONObject(i);if(part!=null&&"image_url".equals(part.optString("type")))return true;}}return false;}
 void pick(int code,String mime){try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime),code);}catch(Exception e){status.setText(e.toString());}}
 void photo(){try{File dir=new File(getCacheDir(),"captures");dir.mkdirs();pending=File.createTempFile("capture-",".jpg",dir);Uri u=FileProvider.getUriForFile(this,getPackageName()+".files",pending);Intent i=new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT,u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);i.setClipData(ClipData.newRawUri("photo",u));startActivityForResult(i,13);}catch(Exception e){status.setText("相机失败："+e);}}
 @Override protected void onActivityResult(int req,int result,Intent data){super.onActivityResult(req,result,data);
 if(req==13){File f=pending;pending=null;if(result==RESULT_OK&&f!=null&&f.length()>0)accept(f);else if(f!=null)f.delete();return;}
 if(result!=RESULT_OK||data==null||data.getData()==null)return;Uri u=data.getData();canceled.set(false);lock(true);
 worker.execute(()->{File f=null;try{
 if(req==20||req==21){release();try(InputStream in=getContentResolver().openInputStream(u)){writeModel(req-20,in);}ui(()->{refresh();lock(false);});}
 else if(req==12){f=File.createTempFile("album-",".img",getCacheDir());try(InputStream in=getContentResolver().openInputStream(u);OutputStream out=new FileOutputStream(f)){byte[] buf=new byte[65536];int n;long total=0;if(in==null)throw new IOException("图片读取失败");while((n=in.read(buf))!=-1){check();total+=n;if(total>50L*1024*1024)throw new IOException("图片过大");out.write(buf,0,n);}}File file=f;ui(()->{lock(false);accept(file);});}
 else ui(()->lock(false));
 }catch(Throwable t){if(f!=null)f.delete();fail(t);}});
 }
 void accept(File f){BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;BitmapFactory.decodeFile(f.getPath(),o);if(o.outWidth<=0||o.outHeight<=0){f.delete();status.setText("图片无法解码");return;}if(selected!=null&&!selected.equals(f))selected.delete();selected=f;info.setText(o.outWidth+" × "+o.outHeight+" · "+f.length()+" bytes");status.setText("已选图");if(auto.isChecked())run(true);}
 void check()throws IOException{if(canceled.get()||dead)throw new InterruptedIOException("用户停止");}
 void writeModel(int i,InputStream in)throws Exception{JSONObject m=weights.getJSONObject(i);long size=m.getLong("bytes");if(in==null)throw new IOException("无法读取模型");if(models.getUsableSpace()<size+64L*1024*1024)throw new IOException("存储不足");
 File f=model(i),tmp=new File(models,f.getName()+".part");MessageDigest digest=MessageDigest.getInstance("SHA-256");long count=0,last=0;byte[] buf=new byte[262144];
 try{try(OutputStream out=new BufferedOutputStream(new FileOutputStream(tmp))){int n;while((n=in.read(buf))!=-1){check();count+=n;if(count>size)throw new IOException("模型大小不匹配");out.write(buf,0,n);digest.update(buf,0,n);if(now()-last>500){last=now();state("模型 "+(i+1)+"/2："+(count*100/size)+"%");}}}
 StringBuilder h=new StringBuilder();for(byte x:digest.digest())h.append(String.format(Locale.ROOT,"%02x",x&255));if(count!=size||!h.toString().equals(m.getString("sha256")))throw new IOException("SHA256或长度校验失败");stamp(i).delete();if(f.exists()&&!f.delete())throw new IOException("无法替换模型");if(!tmp.renameTo(f))throw new IOException("保存失败");try(OutputStream out=new FileOutputStream(stamp(i))){out.write(h.toString().getBytes(StandardCharsets.UTF_8));}ui(()->log("verified "+m.optString("name")+" bytes="+size+" sha256="+h));
 }finally{tmp.delete();}}
 void release(){java.lang.Process p=server;log("release_requested process="+procState(p)+" canceled="+canceled.get());server=null;loadedThreads=0;loadedEngine=-1;loadedBudget=-1;loadedModel=-1;if(p!=null){p.destroy();try{if(!p.waitFor(800,TimeUnit.MILLISECONDS))p.destroyForcibly();}catch(Exception e){p.destroyForcibly();}log("release_after process="+procState(p));}nativePid=0;}
 void stopNow(){log("USER_STOP process="+procState(server));canceled.set(true);HttpURLConnection c=active;if(c!=null)c.disconnect();java.lang.Process p=server;if(p!=null)p.destroy();generation.incrementAndGet();if(tts!=null)tts.stop();speechBuffer.setLength(0);if(!busy){worker.execute(()->{release();ui(()->{status.setText("模型已释放");lock(false);});});}else status.setText("正在停止…");}
 HttpURLConnection local(String path)throws Exception{HttpURLConnection c=(HttpURLConnection)new URL("http://127.0.0.1:"+port+path).openConnection(Proxy.NO_PROXY);c.setConnectTimeout(3000);c.setReadTimeout(180000);c.setRequestProperty("Authorization","Bearer "+key);return c;}
 void ensure(int n,int e,int vbudget)throws Exception{if(server!=null&&server.isAlive()&&loadedThreads==n&&loadedEngine==e&&loadedBudget==vbudget&&loadedModel==modelIndex){log("server_reused engine="+e+" "+mem());return;}release();check();phase("server_spawn");try(ServerSocket s=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){port=s.getLocalPort();}key=UUID.randomUUID().toString();final String secret=key;
 String baseline=new File(getApplicationInfo().nativeLibraryDir,"libqwenserver.so").getAbsolutePath();
 java.lang.Process probe=new ProcessBuilder(baseline,"--qdiag-cpu-probe").redirectErrorStream(true).start();
 String probeText;try{if(!probe.waitFor(10,TimeUnit.SECONDS)){probe.destroyForcibly();throw new IOException("CPU指令探测超时");}try(InputStream in=probe.getInputStream()){probeText=new String(readAll(in,8192),StandardCharsets.UTF_8).trim();}log("cpu_probe exit="+probe.exitValue()+" "+probeText);if(probe.exitValue()!=0)throw new IOException("CPU指令探测失败");}finally{if(probe.isAlive())probe.destroyForcibly();}
 if(e>=1&&!probeText.contains("optimized_ok=1"))throw new IOException("CPU未确认支持优化指令，禁止启动B组");
 String exe=e==0?baseline:new File(getApplicationInfo().nativeLibraryDir,e==1?"libqwenserver_opt.so":"libqwenserver_vk.so").getAbsolutePath();
 String gpuDevice="Vulkan0";
 if(e>=2){
 java.lang.Process vkprobe=new ProcessBuilder(exe,"--list-devices").redirectErrorStream(true).start();
 ByteArrayOutputStream vkout=new ByteArrayOutputStream();
 Thread vkdrain=new Thread(()->{try(InputStream in=vkprobe.getInputStream()){byte[] buf=new byte[4096];int nread;while((nread=in.read(buf))!=-1){if(vkout.size()<65536)vkout.write(buf,0,nread);}}catch(IOException ignored){}});
 vkdrain.setDaemon(true);vkdrain.start();
 try{if(!vkprobe.waitFor(30,TimeUnit.SECONDS)){vkprobe.destroyForcibly();throw new IOException("Vulkan设备探测超时");}vkdrain.join(2000);String report=vkout.toString("UTF-8");log("VULKAN_PROBE exit="+vkprobe.exitValue()+" "+report.replaceAll("[\\r\\n]+"," | "));if(vkprobe.exitValue()!=0||!report.contains("Vulkan0")||!report.toLowerCase(Locale.ROOT).matches("(?s).*(mali|immortalis).*"))throw new IOException("未确认Mali Vulkan设备，拒绝自动退回CPU");}finally{if(vkprobe.isAlive())vkprobe.destroyForcibly();}
 }
 ArrayList<String> args=new ArrayList<>(Arrays.asList(exe,"-m",model(0).getAbsolutePath(),"--mmproj",model(1).getAbsolutePath(),"--host","127.0.0.1","--port",String.valueOf(port),"--api-key",key,"--no-webui","--jinja","-t",String.valueOf(n),"-c","4096","-np","1"));
 if(e<2){args.addAll(Arrays.asList("-ngl","0","--no-mmproj-offload"));}else{args.addAll(Arrays.asList("--device",e==2?"none":gpuDevice,"-ngl",e==2?"0":"99","--mmproj-device",gpuDevice,"--mmproj-offload","--fit","off"));}
 if(vbudget>0){args.add("--image-max-tokens");args.add(String.valueOf(vbudget));}
 ProcessBuilder pb=new ProcessBuilder(args);if(e>=2)pb.environment().put("QDIAG_EXPECT_VISION_GPU","1");pb.redirectErrorStream(true);pb.directory(getCacheDir());java.lang.Process p=pb.start();server=p;final int launch=launchCounter.incrementAndGet();launchId=launch;nativePid=0;log("server_spawned engine="+e+" requested_vision="+(e>=2?"Vulkan0":"CPU")+" requested_llm="+(e==3?"Vulkan0":"CPU")+" threads="+n+" process="+procState(p));
 StringBuilder startup=new StringBuilder();AtomicBoolean starting=new AtomicBoolean(true);
 Thread drain=new Thread(()->{try(BufferedReader rd=new BufferedReader(new InputStreamReader(p.getInputStream(),StandardCharsets.UTF_8))){String line;while((line=rd.readLine())!=null){if(starting.get()){synchronized(startup){if(startup.length()<6000)startup.append(line.replace(secret,"[key]")).append('\n');}}nativeLog(line,launch,secret);}}catch(IOException pipeError){log("native_pipe_exception launch="+launch+" type="+pipeError.getClass().getSimpleName()+" process="+procState(p));}finally{log("native_pipe_end launch="+launch+" process="+procState(p));}},"native-log");drain.setDaemon(true);drain.start();
 Thread watcher=new Thread(()->{try{int code=p.waitFor();log("NATIVE_EXIT launch="+launch+" code="+code+" canceled="+canceled.get());}catch(InterruptedException interrupted){Thread.currentThread().interrupt();}},"native-exit");watcher.setDaemon(true);watcher.start();
 phase("server_health");
 long deadline=now()+120000;while(now()<deadline){check();if(!p.isAlive()){synchronized(startup){throw new IOException("本机服务退出 "+p.exitValue()+" "+startup.substring(Math.max(0,startup.length()-900)));}}HttpURLConnection c=null;try{c=local("/health");c.setReadTimeout(1000);if(c.getResponseCode()==200){loadedThreads=n;loadedEngine=e;loadedBudget=vbudget;loadedModel=modelIndex;starting.set(false);log("server_health_ok budget="+vbudget+mem());if(modelIndex<2)auditTemplate();else log("template_audit Qwen-specific check skipped for "+manifest.getString("id"));return;}}catch(IOException ignored){}finally{if(c!=null)c.disconnect();}Thread.sleep(250);}throw new IOException("模型加载超时");
 }
 byte[] imageBytes(File f,int cap)throws Exception{BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;BitmapFactory.decodeFile(f.getPath(),o);if(o.outWidth<=0||o.outHeight<=0||(long)o.outWidth*o.outHeight>30_000_000L)throw new IOException("图片尺寸不支持");
 if(cap==0&&("image/jpeg".equals(o.outMimeType)||"image/png".equals(o.outMimeType)))try(InputStream in=new FileInputStream(f)){return readAll(in,50L*1024*1024);}
 Bitmap bitmap=ImageDecoder.decodeBitmap(ImageDecoder.createSource(f),(decoder,info,src)->{decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);int w=info.getSize().getWidth(),h=info.getSize().getHeight();if(cap>0&&Math.max(w,h)>cap){double r=(double)cap/Math.max(w,h);decoder.setTargetSize(Math.max(1,(int)Math.round(w*r)),Math.max(1,(int)Math.round(h*r)));}});
 try(ByteArrayOutputStream b=new ByteArrayOutputStream()){if(!bitmap.compress(Bitmap.CompressFormat.PNG,100,b))throw new IOException("PNG编码失败");return b.toByteArray();}finally{bitmap.recycle();}}
 void speak(String s,boolean last,int g,boolean enabled){if(!enabled||!voiceReady||generation.get()!=g||tts==null)return;speechBuffer.append(s);while(speechBuffer.length()>0){int idx=-1;for(int i=0;i<speechBuffer.length();i++)if("。！？；，\n".indexOf(speechBuffer.charAt(i))>=0){idx=i;break;}if(idx<0&&speechBuffer.length()>=20)idx=19;if(idx<0&&last)idx=speechBuffer.length()-1;if(idx<0)break;String text=speechBuffer.substring(0,idx+1);speechBuffer.delete(0,idx+1);if(!text.trim().isEmpty()&&tts.speak(text,TextToSpeech.QUEUE_ADD,null,g+":"+(++utterance))==TextToSpeech.SUCCESS&&firstQueue<0){firstQueue=now()-startClock.get();log("tts_first_queue_ms="+firstQueue);}}}
 JSONObject diagnosticPost(String path,JSONObject body)throws Exception{
 HttpURLConnection c=local(path);c.setReadTimeout(15000);c.setRequestMethod("POST");c.setDoOutput(true);c.setRequestProperty("Content-Type","application/json");byte[] payload=body.toString().getBytes(StandardCharsets.UTF_8);c.setFixedLengthStreamingMode(payload.length);
 try{try(OutputStream out=c.getOutputStream()){out.write(payload);}int rc=c.getResponseCode();if(rc!=200)throw new IOException("diagnostic HTTP "+rc);try(InputStream in=c.getInputStream()){return new JSONObject(new String(readAll(in,1024*1024),StandardCharsets.UTF_8));}}finally{c.disconnect();}
 }
 void auditTemplate(){
 try{
 phase("template_audit");
 JSONArray m=new JSONArray().put(new JSONObject().put("role","user").put("content","你好"));
 String expected="<|im_start|>user\n你好<|im_end|>\n<|im_start|>assistant\n";
 String rendered=diagnosticPost("/apply-template",new JSONObject().put("messages",m)).getString("prompt");
 JSONArray eos=diagnosticPost("/tokenize",new JSONObject().put("content","<|im_end|><|endoftext|>").put("add_special",false).put("parse_special",true)).getJSONArray("tokens");
 boolean exact=expected.equals(rendered),eosMatch=eos.length()==2&&eos.getInt(0)==151645&&eos.getInt(1)==151643;
 log("template_audit exact="+exact+" eos_ids_match="+eosMatch+" rendered="+JSONObject.quote(rendered)+" eos_ids="+eos);
 }catch(Exception e){log("template_audit_unavailable "+e.getClass().getSimpleName()+" "+String.valueOf(e.getMessage()));}
 }
 JSONObject samplingParams(int profile,boolean image)throws JSONException{
 JSONObject s=new JSONObject();
 if(profile==1||(profile==0&&modelIndex>=2))return s.put("temperature",0).put("seed",42);
 if(profile==2)return s.put("temperature",0.7).put("top_k",20).put("top_p",0.8).put("repeat_penalty",1.0).put("presence_penalty",0.0).put("frequency_penalty",0.0).put("min_p",0.0).put("seed",42);
 return s.put("temperature",image?0.7:1.0).put("top_k",image?20:40).put("top_p",image?0.8:1.0).put("repeat_penalty",profile==3?1.1:1.0).put("presence_penalty",image?1.5:2.0).put("frequency_penalty",0.0).put("min_p",0.0).put("seed",42);
 }
 static int repeatedSpan(String text){int best=0,n=text.length();for(int len=3;len<=Math.min(100,n/3);len++){int chain=0;for(int i=len;i<n;i++){if(text.charAt(i)==text.charAt(i-len)){chain++;if(chain>=2*len)best=Math.max(best,chain+len);}else chain=0;}}return best;}
 void run(boolean image){if(busy)return;try{if(!ready(0)||!ready(1)){status.setText("请先导入两份模型 GGUF 文件");return;}}catch(Exception e){status.setText(e.toString());return;}if(image&&selected==null){status.setText("请先选择图片");return;}
 final File f=selected;final int eidx=engine.getSelectedItemPosition(),vbudget=new int[]{0,1024,512,256}[budget.getSelectedItemPosition()],profile=sampling.getSelectedItemPosition();final int n=Integer.parseInt(threads.getSelectedItem().toString()),cap=new int[]{0,1536,1024,768}[resolution.getSelectedItemPosition()],max=Integer.parseInt(limit.getSelectedItem().toString());final String q=prompt.getText().toString().trim();if(q.isEmpty()){status.setText("请输入指令");return;}
 final boolean enabled=speech.isChecked(),saveText=recordText.isChecked();final String modelId=manifest.optString("id");final int g=generation.incrementAndGet();final long start=now();activeRun=g;startClock.set(start);firstAudio.set(-1);firstQueue=-1;speechBuffer.setLength(0);if(tts!=null)tts.stop();output.setText("");canceled.set(false);lock(true);status.setText("准备中…");phase("begin");measuring=true;log("BEGIN model="+modelId+" revision="+manifest.optString("revision")+" engine="+eidx+" budget="+vbudget+" profile="+profile+" image="+image+" cap="+cap+" threads="+n+" max_tokens="+max+" prompt_chars="+q.length()+mem());
 worker.execute(()->{JSONObject pendingUser=null;boolean historyAdded=false;long prep=0,load=0,first=-1,dispatch=0;int bytes=0;String finish="unknown";JSONObject timing=null,usage=null;boolean reused=server!=null&&server.isAlive()&&loadedThreads==n&&loadedEngine==eidx&&loadedBudget==vbudget&&loadedModel==modelIndex;HttpURLConnection c=null;
 try{phase("image_prepare");long t=now();JSONArray parts=new JSONArray();if(image){BitmapFactory.Options src=new BitmapFactory.Options();src.inJustDecodeBounds=true;BitmapFactory.decodeFile(f.getPath(),src);log("source width="+src.outWidth+" height="+src.outHeight+" bytes="+f.length()+" mime="+src.outMimeType);byte[] b=imageBytes(f,cap);bytes=b.length;byte[] digest=MessageDigest.getInstance("SHA-256").digest(b);StringBuilder imageHash=new StringBuilder();for(byte x:digest)imageHash.append(String.format(Locale.ROOT,"%02x",x&255));log("submitted_sha256="+imageHash);BitmapFactory.Options sent=new BitmapFactory.Options();sent.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(b,0,b.length,sent);log("submitted width="+sent.outWidth+" height="+sent.outHeight+" bytes="+bytes);String mime=b.length>=3&&(b[0]&255)==255&&(b[1]&255)==216?"image/jpeg":"image/png";parts.put(new JSONObject().put("type","image_url").put("image_url",new JSONObject().put("url","data:"+mime+";base64,"+android.util.Base64.encodeToString(b,android.util.Base64.NO_WRAP))));}parts.put(new JSONObject().put("type","text").put("text",q));prep=now()-t;log("image_prepare_done ms="+prep);check();phase("ensure_server");state(reused?"模型常驻，识别中…":"首次加载模型…");t=now();ensure(n,eidx,vbudget);load=now()-t;log("ensure_done ms="+load+" reused="+reused);phase("json_build");
 pendingUser=new JSONObject().put("role","user").put("content",image?parts:q);conversation.add(pendingUser);historyAdded=true;trimConversation();JSONArray messages=new JSONArray();for(JSONObject turn:conversation)messages.put(turn);log("conversation_context_messages="+conversation.size()+" image_context="+(image||hasImageContext()));JSONObject body=new JSONObject().put("messages",messages).put("max_tokens",max).put("stream",true).put("cache_prompt",false).put("stream_options",new JSONObject().put("include_usage",true));JSONObject sp=samplingParams(profile,image||hasImageContext());for(Iterator<String> it=sp.keys();it.hasNext();){String k=it.next();body.put(k,sp.get(k));}log("sampling_config="+sp);byte[] payload=body.toString().getBytes(StandardCharsets.UTF_8);log("request_payload bytes="+payload.length);phase("http_connect");c=local("/v1/chat/completions");active=c;c.setRequestMethod("POST");c.setDoOutput(true);c.setRequestProperty("Content-Type","application/json");c.setFixedLengthStreamingMode(payload.length);dispatch=now();phase("http_write");try(OutputStream out=c.getOutputStream()){out.write(payload);}log("http_write_done ms="+(now()-dispatch));phase("http_headers");int response=c.getResponseCode();log("http_status="+response+" since_dispatch_ms="+(now()-dispatch));if(response!=200)throw new IOException("本机推理HTTP "+response);phase("sse_wait");
 StringBuilder all=new StringBuilder();boolean done=false;try(BufferedReader rd=new BufferedReader(new InputStreamReader(c.getInputStream(),StandardCharsets.UTF_8))){String line;while((line=rd.readLine())!=null){check();if(!line.startsWith("data:"))continue;String json=line.substring(5).trim();if("[DONE]".equals(json)){done=true;log("sse_done");break;}if(json.isEmpty())continue;JSONObject obj=new JSONObject(json);if(obj.has("error")){JSONObject err=obj.optJSONObject("error");log("sse_error type="+(err==null?"unknown":err.optString("type","unknown"))+" code="+(err==null?"unknown":err.optString("code","unknown")));throw new IOException("推理返回错误");}if(obj.optJSONObject("timings")!=null)timing=obj.optJSONObject("timings");if(obj.optJSONObject("usage")!=null)usage=obj.optJSONObject("usage");JSONArray choices=obj.optJSONArray("choices");if(choices==null||choices.length()==0)continue;JSONObject choice=choices.getJSONObject(0);if(!choice.isNull("finish_reason"))finish=choice.optString("finish_reason",finish);JSONObject delta=choice.optJSONObject("delta");if(delta==null||delta.isNull("content"))continue;String chunk=delta.optString("content","");if(chunk.isEmpty())continue;all.append(chunk);if(first<0&&!chunk.trim().isEmpty()){first=now()-start;phase("generate");log("first_text_ms="+first+mem());}final long firstSeen=first;ui(()->{if(generation.get()==g){output.append(chunk);speak(chunk,false,g,enabled);status.setText("生成中 · 首字 "+firstSeen+" ms");}});}}
 log("sse_end done="+done+" finish="+finish+" chars="+all.length());if(!done&&"unknown".equals(finish))throw new IOException("输出流中断");if(first<0)throw new IOException("未输出有效文字");conversation.add(new JSONObject().put("role","assistant").put("content",all.toString()));trimConversation();long elapsed=now()-start;log("quality repeated_span_chars="+repeatedSpan(all.toString())+" standard_copy_exact="+(q.equals("逐字复述下列文字，不增加任何内容："+TEST_COPY)?String.valueOf(all.toString().trim().equals(TEST_COPY)):"not_tested"));if(saveText)log("OCR_OUTPUT model="+modelId+" text="+JSONObject.quote(all.toString()));String rec="turn model="+modelId+" engine="+eidx+" budget="+vbudget+" profile="+profile+" image="+image+" cap="+cap+" bytes="+bytes+" threads="+n+" reused="+reused+" prepare_ms="+prep+" load_ms="+load+" first_text_ms="+first+" request_to_first_ms="+(first-(dispatch-start))+" total_ms="+elapsed+" chars="+all.length()+" finish="+finish+" app_pss_kib="+Debug.getPss();
 String metrics="server_timings="+(timing==null?"unavailable":timing.toString())+" usage="+(usage==null?"unavailable":usage.toString());final long firstFinal=first;final String ff=finish;ui(()->{if(generation.get()==g){speak("",true,g,enabled);log(rec);log(metrics);status.setText("完成 · 首字 "+firstFinal+" ms"+("length".equals(ff)?" · 达到输出上限":""));}lock(false);});
 }catch(Throwable e){if(historyAdded&&pendingUser!=null&&!conversation.isEmpty()&&conversation.get(conversation.size()-1)==pendingUser)conversation.remove(conversation.size()-1);log("TURN_ERROR before_release process="+procState(server)+mem());fail(e);release();}finally{measuring=false;log("TURN_END process="+procState(server)+" canceled="+canceled.get());phase="idle";active=null;if(c!=null)c.disconnect();}});
 }
 @Override protected void onDestroy(){log("LIFECYCLE_DESTROY process="+procState(server));sampler.shutdownNow();dead=true;canceled.set(true);HttpURLConnection c=active;if(c!=null)c.disconnect();java.lang.Process p=server;if(p!=null)p.destroy();if(tts!=null){tts.stop();tts.shutdown();}worker.shutdownNow();super.onDestroy();}
}
