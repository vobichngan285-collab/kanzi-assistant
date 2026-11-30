package com.vobich.bluestar.cloudprobe;
import android.app.*;
import android.os.*;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.speech.tts.*;
import android.text.InputType;
import android.widget.*;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import org.opencv.android.OpenCVLoader;
public final class ImageProbeActivity extends Activity {
 private final ExecutorService worker=Executors.newSingleThreadExecutor();
 private final ArrayList<android.view.View> controls=new ArrayList<>();
 private static final int[] FINAL_MODES={0,4,6,3,1};
 private static final String[] FINAL_LABELS={"原始彩色（对照组）","Leptonica Sauvola","OpenCV 自适应高斯二值","Leptonica Adaptive Otsu","OpenCV 灰度"};
 private static final String[] MODELS={"qwen3.8-flash","qwen3.7-flash"};
 private static final String[] FORMATS={"自动（原图原字节／灰度JPEG／二值1位PNG）","JPEG 85","JPEG 70","JPEG 50","PNG 无损（黑白1位／灰度8位）","WebP 有损 80","WebP 无损"};
 private Spinner modes,formats,models;private TextView status,stats,result,logView;private ImageView preview;
 private Button test,local,save,saveImage,copy;
 private Bitmap source;private byte[] original,lastEncoded;private String originalMime,lastMime,sha="";
 private final StringBuilder history=new StringBuilder();private boolean busy,ttsReady,cvReady;private volatile boolean destroyed=false;
 private volatile CloudVisionClient.Cancellation cancel;private TextToSpeech tts;private int generation=0;
 private long clickOrigin,queueAt;private String activeRun="";
 private static long now(){return SystemClock.elapsedRealtime();}
 private static String mime(byte[] b){
  if(b.length>3&&(b[0]&255)==255&&(b[1]&255)==216)return "image/jpeg";
  if(b.length>8&&(b[0]&255)==137&&b[1]==80&&b[2]==78&&b[3]==71)return "image/png";
  if(b.length>12&&b[0]==82&&b[1]==73&&b[2]==70&&b[3]==70&&b[8]==87&&b[9]==69&&b[10]==66&&b[11]==80)return "image/webp";
  return null;
 }
 @Override public void onCreate(Bundle b){
  super.onCreate(b);ScrollView s=new ScrollView(this);LinearLayout l=new LinearLayout(this);l.setOrientation(1);l.setPadding(24,48,24,32);s.addView(l);setContentView(s);
  if(Build.VERSION.SDK_INT>=30)l.setOnApplyWindowInsetsListener((v,i)->{android.graphics.Insets x=i.getInsets(android.view.WindowInsets.Type.systemBars());v.setPadding(24+x.left,16+x.top,24+x.right,16+x.bottom);return i;});
  label(l,"蓝星图像压缩四强 0.2.0").setTextSize(23);
  label(l,"同一张相册原图，无本地OCR、不缩放上传分辨率。每次只发送一种结果。");
  add(l,"配置百炼 API Key（两模型共用）",this::keyDialog,true);
  add(l,"选择相册原图",()->{Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);i.setType("image/*");i.addCategory(Intent.CATEGORY_OPENABLE);startActivityForResult(i,11);},true);
  label(l,"处理算法");modes=spin(l,FINAL_LABELS);
  label(l,"编码方式（可独立切换）");formats=spin(l,FORMATS);
  label(l,"云端模型（流式，关闭思考）");models=spin(l,MODELS);
  local=add(l,"仅本地处理 · 不联网不消耗流量",()->start(false),true);
  test=add(l,"处理并云端识别朗读",()->start(true),true);
  add(l,"停止请求 / 停止朗读",()->{CloudVisionClient.Cancellation c=cancel;if(c!=null)c.cancel();generation++;if(tts!=null)tts.stop();},false);
  status=label(l,"请选择原图");stats=label(l,"");result=label(l,"");result.setTextIsSelectable(true);
  preview=new ImageView(this);preview.setAdjustViewBounds(true);l.addView(preview);
  saveImage=add(l,"导出上次实际编码图片",()->saveDocument(13,lastMime,lastMime.equals("image/png")?"BlueStar_processed.png":lastMime.equals("image/webp")?"BlueStar_processed.webp":"BlueStar_processed.jpg"),true);
  save=add(l,"导出完整累计日志 TXT",()->saveDocument(12,"text/plain","BlueStar_ImageCompression_Finals_0.2.0.txt"),true);
  copy=add(l,"复制累计日志",()->{((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("压缩实验",history.toString()));},true);
  logView=label(l,"");logView.setTextIsSelectable(true);
  try{cvReady=OpenCVLoader.initLocal();}catch(Throwable e){status.setText("OpenCV初始化失败："+e.getClass().getSimpleName());}
  tts=new TextToSpeech(this,state->{if(state==TextToSpeech.SUCCESS){ttsReady=tts.setLanguage(Locale.CHINA)>=TextToSpeech.LANG_AVAILABLE;runOnUiThread(()->{if(!ttsReady)status.setText("系统TTS语言不可用");});}});
  tts.setOnUtteranceProgressListener(new UtteranceProgressListener(){
   public void onStart(String id){if(id.endsWith(":0"))runOnUiThread(()->{if(id.equals(activeRun+":0"))append("TTS run="+activeRun+" first_callback_ms="+(now()-clickOrigin)+" enqueue_to_callback_ms="+(now()-queueAt)+" callback_only=1");});}
   public void onDone(String id){} public void onError(String id){runOnUiThread(()->append("TTS_ERROR "+id));}
  });
  refresh();
 }
 private TextView label(LinearLayout l,String t){TextView v=new TextView(this);v.setText(t);v.setTextSize(16);l.addView(v);return v;}
 private Spinner spin(LinearLayout l,String[] a){Spinner s=new Spinner(this);s.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,a));l.addView(s);controls.add(s);return s;}
 private Button add(LinearLayout l,String t,Runnable r,boolean lock){Button b=new Button(this);b.setText(t);b.setAllCaps(false);b.setOnClickListener(v->r.run());l.addView(b);if(lock)controls.add(b);return b;}
 private void refresh(){for(android.view.View v:controls)v.setEnabled(!busy);test.setEnabled(!busy&&source!=null);local.setEnabled(!busy&&source!=null);saveImage.setEnabled(!busy&&lastEncoded!=null);save.setEnabled(!busy&&history.length()>0);copy.setEnabled(!busy&&history.length()>0);}
 private void append(String x){history.append(x).append('\n');if(logView!=null)logView.setText(history.length()>15000?history.substring(history.length()-15000):history.toString());}
 private void keyDialog(){EditText e=new EditText(this);e.setSingleLine();e.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);e.setHint("粘贴百炼 API Key");AlertDialog d=new AlertDialog.Builder(this).setTitle("本机加密保存").setView(e).setNegativeButton("取消",null).setPositiveButton("保存",null).create();d.setOnShowListener(v->d.getButton(-1).setOnClickListener(w->{try{String k=e.getText().toString().trim();if(k.isEmpty())throw new IllegalArgumentException();CloudKeyStore.save(this,k);e.setText("");d.dismiss();status.setText("密钥已保存");}catch(Exception ex){status.setText("密钥保存失败");}}));d.show();}
 private void saveDocument(int id,String type,String name){Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);i.setType(type);i.addCategory(Intent.CATEGORY_OPENABLE);i.putExtra(Intent.EXTRA_TITLE,name);startActivityForResult(i,id);}
 @Override protected void onActivityResult(int req,int code,Intent data){super.onActivityResult(req,code,data);if(code!=RESULT_OK||data==null||data.getData()==null)return;Uri u=data.getData();if(req==11){
  busy=true;refresh();worker.execute(()->{try{
   long t=now();ByteArrayOutputStream buf=new ByteArrayOutputStream();try(InputStream in=getContentResolver().openInputStream(u)){if(in==null)throw new IOException("无法读取原图");byte[] a=new byte[65536];int n;while((n=in.read(a))!=-1){buf.write(a,0,n);if(buf.size()>25000000)throw new IOException("原文件超过25MB");}}
   byte[] bytes=buf.toByteArray();String mime=mime(bytes);
   Bitmap bm=ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(),u),(d,info,src)->{if((long)info.getSize().getWidth()*info.getSize().getHeight()>40000000L)throw new IllegalArgumentException("超过4000万像素");d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));});
   if(bm.getConfig()!=Bitmap.Config.ARGB_8888){Bitmap v=bm.copy(Bitmap.Config.ARGB_8888,false);bm.recycle();bm=v;}
   Bitmap finalBm=bm;String hash=hex(bytes);
   runOnUiThread(()->{if(destroyed){finalBm.recycle();return;}if(source!=null)source.recycle();source=finalBm;original=bytes;originalMime=mime;sha=hash;lastEncoded=null;result.setText("");showPreview(source);append("IMAGE sha256="+sha+" source="+source.getWidth()+"x"+source.getHeight()+" original_bytes="+original.length+" mime="+originalMime+" decode_import_ms="+(now()-t));status.setText("原图已就绪");busy=false;refresh();});
  }catch(Throwable ex){runOnUiThread(()->{status.setText("导入失败："+ex.getMessage());busy=false;refresh();});}});
 }else if(req==12||req==13){byte[] bytes=req==12?history.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8):lastEncoded;if(bytes==null)return;try(OutputStream o=getContentResolver().openOutputStream(u,"wt")){if(o==null)throw new IOException();o.write(bytes);status.setText("导出成功");}catch(Exception e){status.setText("导出失败");}}
 }
 private static String hex(byte[] b)throws Exception{byte[] d=MessageDigest.getInstance("SHA-256").digest(b);StringBuilder s=new StringBuilder();for(byte v:d)s.append(String.format(Locale.US,"%02x",v&255));return s.toString();}
 private void showPreview(Bitmap b){float f=Math.min(1f,1100f/Math.max(b.getWidth(),b.getHeight()));Bitmap p=Bitmap.createScaledBitmap(b,Math.max(1,Math.round(b.getWidth()*f)),Math.max(1,Math.round(b.getHeight()*f)),true);if(p==b)p=b.copy(Bitmap.Config.ARGB_8888,false);android.graphics.drawable.Drawable old=preview.getDrawable();preview.setImageBitmap(p);if(old instanceof android.graphics.drawable.BitmapDrawable){Bitmap before=((android.graphics.drawable.BitmapDrawable)old).getBitmap();if(before!=source&&before!=p)before.recycle();}}
 static final class Encoded{byte[] b;String mime;long proc,enc;Encoded(byte[] b,String m,long p,long e){this.b=b;mime=m;proc=p;enc=e;}}
 private Encoded prepare(int mode,int format)throws Exception{
  long t=now();int w=source.getWidth(),h=source.getHeight();
  if(mode==0&&format==0){if(originalMime==null)throw new IOException("原文件不是JPEG/PNG/WebP；请明确选择重新编码格式");return new Encoded(original,originalMime,0,0);}
  byte[] gray=null;if(mode!=0){if(!cvReady)throw new IOException("OpenCV不可用");gray=ImageAlgorithms.process(source,mode);}
  long p=now()-t;long e=now();boolean binary=ImageAlgorithms.binary(mode);int fmt=format==0?(binary?4:1):format;
  if(fmt==4&&gray!=null)return new Encoded(GrayPng.encode(gray,w,h,binary),"image/png",p,now()-e);
  Bitmap b=gray==null?source:ImageAlgorithms.bitmap(gray,w,h);try{
   Bitmap.CompressFormat cf;int q;String m;
   if(fmt==4){cf=Bitmap.CompressFormat.PNG;q=100;m="image/png";}
   else if(fmt==5||fmt==6){if(Build.VERSION.SDK_INT<30)throw new IOException("WebP模式需要Android11");cf=fmt==5?Bitmap.CompressFormat.WEBP_LOSSY:Bitmap.CompressFormat.WEBP_LOSSLESS;q=fmt==5?80:60;m="image/webp";}
   else{cf=Bitmap.CompressFormat.JPEG;q=fmt==1?85:fmt==2?70:50;m="image/jpeg";}
   ByteArrayOutputStream o=new ByteArrayOutputStream();if(!b.compress(cf,q,o))throw new IOException("编码失败");return new Encoded(o.toByteArray(),m,p,now()-e);
  }finally{if(b!=source)b.recycle();}
 }
 private void start(boolean cloud){
  if(busy||source==null)return;if(tts!=null)tts.stop();int mode=FINAL_MODES[modes.getSelectedItemPosition()],fmt=formats.getSelectedItemPosition();String model=MODELS[models.getSelectedItemPosition()];String run=UUID.randomUUID().toString();int gen=++generation;long origin=now();activeRun=run;clickOrigin=origin;busy=true;refresh();result.setText("");status.setText("处理中");
  CloudVisionClient.Cancellation req=new CloudVisionClient.Cancellation();cancel=req;
  final int[] spoken={0};final StringBuilder streaming=new StringBuilder();
  req.configureArk("off",event->runOnUiThread(()->append("HTTP run="+run+" "+event)));
  append("BEGIN run="+run+" image_sha256="+sha+" algorithm="+mode+" format="+fmt+" model="+model+" cloud="+cloud+" size="+source.getWidth()+"x"+source.getHeight()+" device="+Build.MODEL);
  worker.execute(()->{try{
   Encoded x=prepare(mode,fmt);long ready=now()-origin;int w=source.getWidth(),h=source.getHeight();
   long b64=4L*((x.b.length+2L)/3);long original64=4L*((original.length+2L)/3);
   String info=String.format(Locale.US,"ENCODE run=%s mime=%s original_bytes=%d encoded_bytes=%d base64_bytes=%d original_base64_bytes=%d saving_pct=%.2f process_ms=%d encode_ms=%d ready_ms=%d pss_kb=%d",run,x.mime,original.length,x.b.length,b64,original64,100.0*(1-x.b.length/(double)original.length),x.proc,x.enc,ready,Debug.getPss());
   BitmapFactory.Options opts=new BitmapFactory.Options();opts.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(x.b,0,x.b.length,opts);if(opts.outWidth<=0||opts.outHeight<=0)throw new IOException("编码图无法解码");
   if(mode!=0||fmt!=0){if(opts.outWidth!=w||opts.outHeight!=h)throw new IOException("编码尺寸变化");}
   BitmapFactory.Options small=new BitmapFactory.Options();small.inSampleSize=1;while(Math.max(opts.outWidth,opts.outHeight)/small.inSampleSize>1400)small.inSampleSize*=2;
   Bitmap view=BitmapFactory.decodeByteArray(x.b,0,x.b.length,small);
   runOnUiThread(()->{if(destroyed){if(view!=null)view.recycle();return;}lastEncoded=x.b;lastMime=x.mime;stats.setText(info);append(info+" encoded_dimensions="+opts.outWidth+"x"+opts.outHeight);if(view!=null){showPreview(view);view.recycle();}});
   if(cloud){
    if(x.mime.equals("image/webp")&&((long)w*h>=3840L*2160||Math.max(w,h)>3840))throw new IOException("百炼4K及以上仅接受JPEG/PNG；WebP仅本地测试，请选择JPEG/PNG（不自动缩放）");
    if(b64>15L*1024*1024)throw new IOException("Base64超过安全请求体上限，请切换压缩方式");
    req.check();String key=CloudKeyStore.load(this);if(key==null||key.isEmpty())throw new IOException("请先填写百炼API Key");
    CloudProviderStore.Config cfg=new CloudProviderStore.Config("百炼",CloudProviderStore.BAILIAN_URL,model,key,CloudProviderStore.CHAT,false,true,new CloudModelOptions.Settings(false,""));
    TaskCatalog.Task task=new TaskCatalog.Task(ReadingRules.TASK_ID,"原图朗读",OcrModelCatalog.PROMPT,TaskCatalog.OCR,true,"▤");
    CloudVisionClient.Result r=CloudVisionClient.recognize(x.b,cfg,task,part->runOnUiThread(()->{
     if(destroyed||gen!=generation||req.isCancelled())return;streaming.append(part).append('\n');result.setText(streaming.toString());if(ttsReady&&tts!=null&&!part.isBlank()){if(spoken[0]==0){queueAt=now();append("TTS run="+run+" first_enqueue_ms="+(queueAt-origin));}int rc=tts.speak(part,spoken[0]==0?TextToSpeech.QUEUE_FLUSH:TextToSpeech.QUEUE_ADD,null,run+":"+spoken[0]);if(rc==TextToSpeech.SUCCESS)spoken[0]++;else append("TTS_QUEUE_ERROR run="+run);}
    }),OcrSpeedExperiment.C,null,req);
    runOnUiThread(()->{if(destroyed)return;append("CLOUD run="+run+" model="+r.model+" request_bytes="+r.requestBytes+" upload_ms="+r.uploadMs+" headers_ms="+r.responseHeadersMs+" first_text_ms="+r.firstTextMs+" first_speakable_ms="+r.firstSpeakableMs+" network_ms="+r.networkMs+" complete_ms="+(now()-origin)+" prompt_tokens="+r.promptTokens+" completion_tokens="+r.completionTokens+" success=1\nOUTPUT_BEGIN\n"+r.text+"\nOUTPUT_END");if(gen==generation){result.setText(r.text);if(spoken[0]==0&&ttsReady){queueAt=now();append("TTS run="+run+" first_enqueue_ms="+(queueAt-origin));tts.speak(r.text,TextToSpeech.QUEUE_FLUSH,null,run+":0");}status.setText("识别完成");}});
   }else runOnUiThread(()->status.setText("本地处理完成 · 未上传"));
  }catch(Throwable ex){runOnUiThread(()->{if(!destroyed){String msg=ex.getMessage()==null?ex.getClass().getSimpleName():ex.getMessage().replaceAll("sk-[A-Za-z0-9_-]+","[REDACTED]");append("ERROR run="+run+" "+msg);status.setText("失败/取消："+msg);}});}
  finally{runOnUiThread(()->{if(!destroyed){append("END run="+run);cancel=null;busy=false;refresh();}});}
  });
 }
 @Override public void onDestroy(){destroyed=true;CloudVisionClient.Cancellation c=cancel;if(c!=null)c.cancel();if(tts!=null){tts.stop();tts.shutdown();}worker.execute(()->{if(source!=null)source.recycle();});worker.shutdown();super.onDestroy();}
}
