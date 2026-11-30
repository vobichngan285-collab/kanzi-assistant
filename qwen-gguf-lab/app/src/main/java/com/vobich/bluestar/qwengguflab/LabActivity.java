package com.vobich.bluestar.qwengguflab;
import android.app.Activity;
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
 static final String OCR="按从上到下的正常阅读顺序逐字转录图片中的文字和数字，不要分析，不要补充，不要编造。若没有文字，只输出无文字。";
 final ExecutorService worker=Executors.newSingleThreadExecutor();
 final ArrayList<View> controls=new ArrayList<>();
 final StringBuilder logs=new StringBuilder(), speechBuffer=new StringBuilder();
 final AtomicBoolean canceled=new AtomicBoolean();
 final AtomicInteger generation=new AtomicInteger();
 final AtomicLong startClock=new AtomicLong(), firstAudio=new AtomicLong(-1);
 volatile java.lang.Process server; volatile HttpURLConnection active; volatile boolean dead,busy;
 int port,loadedThreads,utterance; String key;
 JSONObject manifest; JSONArray weights; File models,selected,pending;
 LinearLayout root; TextView status,info,output,diagnostic; EditText prompt; Spinner threads,resolution,limit; CheckBox speech,auto; Button stop;
 TextToSpeech tts; boolean voiceReady; long firstQueue;
 static long now(){return SystemClock.elapsedRealtime();}
 void ui(Runnable r){runOnUiThread(()->{if(!dead)r.run();});}
 TextView label(String s,int size){TextView v=new TextView(this);v.setText(s);v.setTextSize(size);v.setPadding(8,12,8,12);v.setTextIsSelectable(true);root.addView(v);return v;}
 Button button(String s,Runnable r,boolean locked){Button b=new Button(this);b.setText(s);b.setAllCaps(false);b.setOnClickListener(v->r.run());root.addView(b);if(locked)controls.add(b);return b;}
 Spinner spinner(String... s){Spinner v=new Spinner(this);v.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_spinner_dropdown_item,s));root.addView(v);controls.add(v);return v;}
 void log(String s){logs.append(s).append('\n');diagnostic.setText(logs.toString());}
 void lock(boolean v){busy=v;for(View x:controls)x.setEnabled(!v);stop.setEnabled(v||server!=null);}
 void state(String s){ui(()->status.setText(s));}
 void fail(Throwable t){String msg=t.getClass().getSimpleName()+": "+String.valueOf(t.getMessage());ui(()->{log("error "+msg);status.setText(canceled.get()?"已停止":"失败："+msg);lock(false);});}
 File model(int i)throws Exception{return new File(models,weights.getJSONObject(i).getString("name"));}
 File stamp(int i)throws Exception{return new File(models,model(i).getName()+".verified");}
 static String readText(File f)throws Exception{try(InputStream in=new FileInputStream(f)){return new String(readAll(in,1024*1024),StandardCharsets.UTF_8);}}
 boolean ready(int i)throws Exception{JSONObject m=weights.getJSONObject(i);return model(i).isFile()&&model(i).length()==m.getLong("bytes")&&stamp(i).isFile()&&readText(stamp(i)).equals(m.getString("sha256"));}
 void refresh(){try{status.setText(ready(0)&&ready(1)?"官方模型已校验，可识别":"请先下载或导入两个模型文件");}catch(Exception e){status.setText(e.toString());}}
 static byte[] readAll(InputStream in,long max)throws IOException{if(in==null)throw new IOException("无法读取文件");ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] b=new byte[65536];int n;long total=0;while((n=in.read(b))!=-1){total+=n;if(total>max)throw new IOException("文件过大");out.write(b,0,n);}return out.toByteArray();}
 @Override public void onCreate(Bundle b){
 super.onCreate(b);getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
 ScrollView scroll=new ScrollView(this);root=new LinearLayout(this);root.setOrientation(1);root.setPadding(24,24,24,48);scroll.addView(root);setContentView(scroll);
 label("蓝星千问视觉实验室 0.1.0",24);label("Qwen3-VL-2B-Instruct · Q4_K_M / FP16视觉 · llama.cpp CPU",15);status=label("读取模型清单…",18);
 models=new File(getFilesDir(),"models");models.mkdirs();
 try(InputStream in=getAssets().open("weights.json")){manifest=new JSONObject(new String(readAll(in,1024*1024),StandardCharsets.UTF_8));weights=manifest.getJSONArray("files");if(weights.length()!=2)throw new IOException("模型清单异常");}catch(Exception e){status.setText(e.toString());return;}
 button("下载两个官方模型（约2GB）",this::download,true);
 button("导入语言模型 GGUF",()->pick(20,"*/*"),true);button("导入视觉模型 GGUF",()->pick(21,"*/*"),true);
 label("CPU线程",16);threads=spinner("4","6","8");
 label("图片输入",16);resolution=spinner("原图（不主动缩放）","长边1536","长边1024","长边768");
 label("输出Token上限",16);limit=spinner("512","1024","2048");limit.setSelection(1);
 speech=new CheckBox(this);speech.setText("离线流式朗读");speech.setChecked(true);root.addView(speech);controls.add(speech);
 auto=new CheckBox(this);auto.setText("拍照或选图后自动识别");auto.setChecked(true);root.addView(auto);controls.add(auto);
 prompt=new EditText(this);prompt.setText(OCR);prompt.setMinLines(2);root.addView(prompt);controls.add(prompt);
 button("恢复原文识别指令",()->prompt.setText(OCR),true);
 button("手机原相机拍照",this::photo,true);button("选择相册原图",()->pick(12,"image/*"),true);info=label("未选图",15);
 button("开始识别 / 图片问答",()->run(true),true);button("纯文字测试（不发送图片）",()->run(false),true);
 stop=button("停止 / 释放模型",this::stopNow,false);output=label("",18);
 button("复制结果",()->copy(output.getText().toString()),false);button("复制诊断日志",()->copy(logs.toString()),false);diagnostic=label("",13);
 tts=new TextToSpeech(this,r->ui(()->{if(r==TextToSpeech.SUCCESS&&tts!=null){try{Voice best=null;for(Voice v:tts.getVoices())if(!v.isNetworkConnectionRequired()&&"zh".equals(v.getLocale().getLanguage())&&(best==null||v.getQuality()>best.getQuality()))best=v;voiceReady=best!=null&&tts.setVoice(best)==TextToSpeech.SUCCESS;}catch(Exception ignored){}
 tts.setOnUtteranceProgressListener(new UtteranceProgressListener(){public void onStart(String id){if(!id.startsWith(generation.get()+":"))return;long ms=now()-startClock.get();if(firstAudio.compareAndSet(-1,ms))ui(()->log("tts_on_start_ms="+ms+" callback_only=true"));}public void onDone(String id){}public void onError(String id){ui(()->log("tts_error"));}});}log("offline_tts_ready="+voiceReady);}));
 log("v=0.1.0 soc="+Build.SOC_MODEL+" sdk="+Build.VERSION.SDK_INT+" runtime=171527522610996f5f0acf12334e185156ca8f44");
 log("revision="+manifest.optString("revision")+" CPU only; timing starts at recognition request, not shutter");
 refresh();lock(false);
 }
 void copy(String s){((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("蓝星",s));Toast.makeText(this,"已复制",Toast.LENGTH_SHORT).show();}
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
 void download(){if(busy)return;canceled.set(false);lock(true);worker.execute(()->{try{release();for(int i=0;i<2;i++){if(ready(i))continue;JSONObject m=weights.getJSONObject(i);String url="https://huggingface.co/"+manifest.getString("repo")+"/resolve/"+manifest.getString("revision")+"/"+m.getString("name");HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();c.setConnectTimeout(30000);c.setReadTimeout(30000);c.setInstanceFollowRedirects(true);active=c;try{if(c.getResponseCode()!=200||!"https".equals(c.getURL().getProtocol()))throw new IOException("下载 HTTP "+c.getResponseCode());try(InputStream in=c.getInputStream()){writeModel(i,in);}}finally{active=null;c.disconnect();}}ui(()->{refresh();lock(false);});}catch(Throwable t){fail(t);}});}
 void writeModel(int i,InputStream in)throws Exception{JSONObject m=weights.getJSONObject(i);long size=m.getLong("bytes");if(in==null)throw new IOException("无法读取模型");if(models.getUsableSpace()<size+64L*1024*1024)throw new IOException("存储不足");
 File f=model(i),tmp=new File(models,f.getName()+".part");MessageDigest digest=MessageDigest.getInstance("SHA-256");long count=0,last=0;byte[] buf=new byte[262144];
 try{try(OutputStream out=new BufferedOutputStream(new FileOutputStream(tmp))){int n;while((n=in.read(buf))!=-1){check();count+=n;if(count>size)throw new IOException("模型大小不匹配");out.write(buf,0,n);digest.update(buf,0,n);if(now()-last>500){last=now();state("模型 "+(i+1)+"/2："+(count*100/size)+"%");}}}
 StringBuilder h=new StringBuilder();for(byte x:digest.digest())h.append(String.format(Locale.ROOT,"%02x",x&255));if(count!=size||!h.toString().equals(m.getString("sha256")))throw new IOException("SHA256或长度校验失败");stamp(i).delete();if(f.exists()&&!f.delete())throw new IOException("无法替换模型");if(!tmp.renameTo(f))throw new IOException("保存失败");try(OutputStream out=new FileOutputStream(stamp(i))){out.write(h.toString().getBytes(StandardCharsets.UTF_8));}ui(()->log("verified "+m.optString("name")+" bytes="+size+" sha256="+h));
 }finally{tmp.delete();}}
 void release(){java.lang.Process p=server;server=null;loadedThreads=0;if(p!=null){p.destroy();try{if(!p.waitFor(800,TimeUnit.MILLISECONDS))p.destroyForcibly();}catch(Exception e){p.destroyForcibly();}}}
 void stopNow(){canceled.set(true);HttpURLConnection c=active;if(c!=null)c.disconnect();java.lang.Process p=server;if(p!=null)p.destroy();generation.incrementAndGet();if(tts!=null)tts.stop();speechBuffer.setLength(0);if(!busy){worker.execute(()->{release();ui(()->{status.setText("模型已释放");lock(false);});});}else status.setText("正在停止…");}
 HttpURLConnection local(String path)throws Exception{HttpURLConnection c=(HttpURLConnection)new URL("http://127.0.0.1:"+port+path).openConnection(Proxy.NO_PROXY);c.setConnectTimeout(3000);c.setReadTimeout(180000);c.setRequestProperty("Authorization","Bearer "+key);return c;}
 void ensure(int n)throws Exception{if(server!=null&&server.isAlive()&&loadedThreads==n)return;release();check();try(ServerSocket s=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){port=s.getLocalPort();}key=UUID.randomUUID().toString();final String secret=key;
 String exe=new File(getApplicationInfo().nativeLibraryDir,"libqwenserver.so").getAbsolutePath();
 ProcessBuilder pb=new ProcessBuilder(exe,"-m",model(0).getAbsolutePath(),"--mmproj",model(1).getAbsolutePath(),"--host","127.0.0.1","--port",String.valueOf(port),"--api-key",key,"--no-webui","-ngl","0","--no-mmproj-offload","-t",String.valueOf(n),"-c","4096","-np","1");pb.redirectErrorStream(true);pb.directory(getCacheDir());java.lang.Process p=pb.start();server=p;
 StringBuilder startup=new StringBuilder();AtomicBoolean starting=new AtomicBoolean(true);
 Thread drain=new Thread(()->{try(BufferedReader rd=new BufferedReader(new InputStreamReader(p.getInputStream(),StandardCharsets.UTF_8))){String line;while((line=rd.readLine())!=null){if(starting.get()){synchronized(startup){if(startup.length()<6000)startup.append(line.replace(secret,"[key]")).append('\n');}}else if(line.matches(".*(prompt eval time|eval time|image encoded in|image encode time).*")&&line.length()<240){String safe=line;ui(()->log("native "+safe));}}}catch(IOException ignored){}},"native-log");drain.setDaemon(true);drain.start();
 long deadline=now()+120000;while(now()<deadline){check();if(!p.isAlive()){synchronized(startup){throw new IOException("本机服务退出 "+p.exitValue()+" "+startup.substring(Math.max(0,startup.length()-900)));}}HttpURLConnection c=null;try{c=local("/health");c.setReadTimeout(1000);if(c.getResponseCode()==200){loadedThreads=n;starting.set(false);return;}}catch(IOException ignored){}finally{if(c!=null)c.disconnect();}Thread.sleep(250);}throw new IOException("模型加载超时");
 }
 byte[] imageBytes(File f,int cap)throws Exception{BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;BitmapFactory.decodeFile(f.getPath(),o);if(o.outWidth<=0||o.outHeight<=0||(long)o.outWidth*o.outHeight>30_000_000L)throw new IOException("图片尺寸不支持");
 if(cap==0&&("image/jpeg".equals(o.outMimeType)||"image/png".equals(o.outMimeType)))try(InputStream in=new FileInputStream(f)){return readAll(in,50L*1024*1024);}
 Bitmap bitmap=ImageDecoder.decodeBitmap(ImageDecoder.createSource(f),(decoder,info,src)->{decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);int w=info.getSize().getWidth(),h=info.getSize().getHeight();if(cap>0&&Math.max(w,h)>cap){double r=(double)cap/Math.max(w,h);decoder.setTargetSize(Math.max(1,(int)Math.round(w*r)),Math.max(1,(int)Math.round(h*r)));}});
 try(ByteArrayOutputStream b=new ByteArrayOutputStream()){if(!bitmap.compress(Bitmap.CompressFormat.PNG,100,b))throw new IOException("PNG编码失败");return b.toByteArray();}finally{bitmap.recycle();}}
 void speak(String s,boolean last,int g,boolean enabled){if(!enabled||!voiceReady||generation.get()!=g||tts==null)return;speechBuffer.append(s);while(speechBuffer.length()>0){int idx=-1;for(int i=0;i<speechBuffer.length();i++)if("。！？；，\n".indexOf(speechBuffer.charAt(i))>=0){idx=i;break;}if(idx<0&&speechBuffer.length()>=20)idx=19;if(idx<0&&last)idx=speechBuffer.length()-1;if(idx<0)break;String text=speechBuffer.substring(0,idx+1);speechBuffer.delete(0,idx+1);if(!text.trim().isEmpty()&&tts.speak(text,TextToSpeech.QUEUE_ADD,null,g+":"+(++utterance))==TextToSpeech.SUCCESS&&firstQueue<0){firstQueue=now()-startClock.get();log("tts_first_queue_ms="+firstQueue);}}}
 void run(boolean image){if(busy)return;try{if(!ready(0)||!ready(1)){status.setText("请先下载或导入模型");return;}}catch(Exception e){status.setText(e.toString());return;}if(image&&selected==null){status.setText("请先选择图片");return;}
 final File f=selected;final int n=Integer.parseInt(threads.getSelectedItem().toString()),cap=new int[]{0,1536,1024,768}[resolution.getSelectedItemPosition()],max=Integer.parseInt(limit.getSelectedItem().toString());final String q=prompt.getText().toString().trim();if(q.isEmpty()){status.setText("请输入指令");return;}
 final boolean enabled=speech.isChecked();final int g=generation.incrementAndGet();final long start=now();startClock.set(start);firstAudio.set(-1);firstQueue=-1;speechBuffer.setLength(0);if(tts!=null)tts.stop();output.setText("");canceled.set(false);lock(true);status.setText("准备中…");
 worker.execute(()->{long prep=0,load=0,first=-1,dispatch=0;int bytes=0;String finish="unknown";JSONObject timing=null,usage=null;boolean reused=server!=null&&server.isAlive()&&loadedThreads==n;HttpURLConnection c=null;
 try{long t=now();JSONArray parts=new JSONArray();if(image){byte[] b=imageBytes(f,cap);bytes=b.length;String mime=b.length>=3&&(b[0]&255)==255&&(b[1]&255)==216?"image/jpeg":"image/png";parts.put(new JSONObject().put("type","image_url").put("image_url",new JSONObject().put("url","data:"+mime+";base64,"+android.util.Base64.encodeToString(b,android.util.Base64.NO_WRAP))));}parts.put(new JSONObject().put("type","text").put("text",q));prep=now()-t;check();state(reused?"模型常驻，识别中…":"首次加载模型…");t=now();ensure(n);load=now()-t;
 JSONArray messages=new JSONArray().put(new JSONObject().put("role","user").put("content",image?parts:q));JSONObject body=new JSONObject().put("messages",messages).put("temperature",0).put("max_tokens",max).put("stream",true).put("cache_prompt",false).put("stream_options",new JSONObject().put("include_usage",true));byte[] payload=body.toString().getBytes(StandardCharsets.UTF_8);c=local("/v1/chat/completions");active=c;c.setRequestMethod("POST");c.setDoOutput(true);c.setRequestProperty("Content-Type","application/json");c.setFixedLengthStreamingMode(payload.length);dispatch=now();try(OutputStream out=c.getOutputStream()){out.write(payload);}if(c.getResponseCode()!=200)throw new IOException("本机推理HTTP "+c.getResponseCode());
 StringBuilder all=new StringBuilder();boolean done=false;try(BufferedReader rd=new BufferedReader(new InputStreamReader(c.getInputStream(),StandardCharsets.UTF_8))){String line;while((line=rd.readLine())!=null){check();if(!line.startsWith("data:"))continue;String json=line.substring(5).trim();if("[DONE]".equals(json)){done=true;break;}if(json.isEmpty())continue;JSONObject obj=new JSONObject(json);if(obj.has("error"))throw new IOException("推理返回错误");if(obj.optJSONObject("timings")!=null)timing=obj.optJSONObject("timings");if(obj.optJSONObject("usage")!=null)usage=obj.optJSONObject("usage");JSONArray choices=obj.optJSONArray("choices");if(choices==null||choices.length()==0)continue;JSONObject choice=choices.getJSONObject(0);if(!choice.isNull("finish_reason"))finish=choice.optString("finish_reason",finish);JSONObject delta=choice.optJSONObject("delta");if(delta==null||delta.isNull("content"))continue;String chunk=delta.optString("content","");if(chunk.isEmpty())continue;all.append(chunk);if(first<0&&!chunk.trim().isEmpty())first=now()-start;final long firstSeen=first;ui(()->{if(generation.get()==g){output.append(chunk);speak(chunk,false,g,enabled);status.setText("生成中 · 首字 "+firstSeen+" ms");}});}}
 if(!done&&"unknown".equals(finish))throw new IOException("输出流中断");if(first<0)throw new IOException("未输出有效文字");long elapsed=now()-start;String rec="turn image="+image+" cap="+cap+" bytes="+bytes+" threads="+n+" reused="+reused+" prepare_ms="+prep+" load_ms="+load+" first_text_ms="+first+" request_to_first_ms="+(first-(dispatch-start))+" total_ms="+elapsed+" chars="+all.length()+" finish="+finish+" app_pss_kib="+Debug.getPss();
 String metrics="server_timings="+(timing==null?"unavailable":timing.toString())+" usage="+(usage==null?"unavailable":usage.toString());final long firstFinal=first;final String ff=finish;ui(()->{if(generation.get()==g){speak("",true,g,enabled);log(rec);log(metrics);status.setText("完成 · 首字 "+firstFinal+" ms"+("length".equals(ff)?" · 达到输出上限":""));}lock(false);});
 }catch(Throwable e){release();fail(e);}finally{active=null;if(c!=null)c.disconnect();}});
 }
 @Override protected void onDestroy(){dead=true;canceled.set(true);HttpURLConnection c=active;if(c!=null)c.disconnect();java.lang.Process p=server;if(p!=null)p.destroy();if(tts!=null){tts.stop();tts.shutdown();}worker.shutdownNow();super.onDestroy();}
}
