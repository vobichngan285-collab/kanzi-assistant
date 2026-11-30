package com.bluestar.layoutprobe;
import android.app.Activity;
import android.os.*;
import android.content.*;
import android.net.Uri;
import android.graphics.*;
import android.widget.*;
import android.view.WindowInsets;
import ai.onnxruntime.*;
import org.opencv.android.Utils;
import org.opencv.android.OpenCVLoader;
import org.opencv.core.Mat;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;
import java.io.*;
import java.nio.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

public class MainActivity extends Activity {
 private static final String SHA="33688dbee1c23e34b81777e97cb428eb40f24b242c02b5f623484959e830aec8";
 private static final long BYTES=4917852;
 private static final int MODEL=11,IMAGE=12,SAVE=13;
 private static final String[] LABEL={"paragraph_title","image","text","number","abstract","content","figure_title","formula","table","table_title","reference","doc_title","footnote","header","algorithm","footer","seal","chart_title","chart","formula_number","header_image","footer_image","aside_text"};
 private static final String[] CN={"段落标题","图片","正文","数字","摘要","目录","图注","公式","表格","表格标题","参考文献","文档标题","脚注","页眉","算法","页脚","印章","图表标题","图表","公式编号","页眉图","页脚图","侧边文字"};
 private final ExecutorService worker=Executors.newSingleThreadExecutor();
 private final List<Button> buttons=new ArrayList<>();
 private OrtEnvironment env;private OrtSession session;private Bitmap original;
 private ImageView preview;private TextView status,report;private Spinner threshold,threads;
 private volatile boolean ready=false,hasImage=false,busy=false;
 private volatile String log="";
 private List<Box> lastBoxes=Collections.emptyList();
 private int sessionThreads=0;private String imageHash="";
 private boolean cvReady=false;
 static class Box {int id;float score,x1,y1,x2,y2;Box(float[] f){id=(int)f[0];score=f[1];x1=f[2];y1=f[3];x2=f[4];y2=f[5];}}
 static class Result {List<Box> boxes;double ms;Result(List<Box> b,double t){boxes=b;ms=t;}}
 @Override public void onCreate(Bundle saved){
  super.onCreate(saved);
  ScrollView scroll=new ScrollView(this);LinearLayout l=new LinearLayout(this);l.setOrientation(1);
  int p=(int)(16*getResources().getDisplayMetrics().density);l.setPadding(p,p,p,p);scroll.addView(l);setContentView(scroll);
  if(Build.VERSION.SDK_INT>=30)l.setOnApplyWindowInsetsListener((v,i)->{android.graphics.Insets b=i.getInsets(WindowInsets.Type.systemBars());v.setPadding(p+b.left,p+b.top,p+b.right,p+b.bottom);return i;});
  TextView title=new TextView(this);title.setText("蓝星 PP-DocLayout-S 独立实验 0.1.0");title.setTextSize(22);l.addView(title);
  status=new TextView(this);status.setTextSize(16);status.setText("先手动导入 pp_doclayout_s.onnx");l.addView(status);
  button(l,"手动导入版面模型",()->pick(MODEL,"*/*"));
  button(l,"选择相册原图",()->pick(IMAGE,"image/*"));
  TextView th=new TextView(this);th.setText("显示置信度阈值（仅过滤，不改模型）");l.addView(th);
  threshold=new Spinner(this);threshold.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"0.30 全部模型有效框","0.50 官方绘制阈值","0.70 高置信度"}));threshold.setSelection(1);l.addView(threshold);
  TextView nt=new TextView(this);nt.setText("CPU推理线程（默认4）");l.addView(nt);
  threads=new Spinner(this);threads.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"4线程","2线程","6线程"}));l.addView(threads);
  button(l,"开始检测 / 同图复测",()->{int n=new int[]{4,2,6}[threads.getSelectedItemPosition()];submit(()->detect(n));});
  button(l,"保存完整累计日志 TXT",()->{Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);i.setType("text/plain");i.addCategory(Intent.CATEGORY_OPENABLE);i.putExtra(Intent.EXTRA_TITLE,"BlueStar_DocLayoutS_0.1.0.txt");startActivityForResult(i,SAVE);});
  button(l,"复制累计日志",()->{((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("版面日志",log));Toast.makeText(this,"已复制",Toast.LENGTH_SHORT).show();});
  button(l,"保存标注图片 PNG",()->{Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);i.setType("image/png");i.addCategory(Intent.CATEGORY_OPENABLE);i.putExtra(Intent.EXTRA_TITLE,"BlueStar_Layout_overlay.png");startActivityForResult(i,14);});
  preview=new ImageView(this);preview.setAdjustViewBounds(true);l.addView(preview);
  report=new TextView(this);report.setTextSize(16);report.setTextIsSelectable(true);report.setText("仅检测标题、正文、表格等版面区域，不识字、不排序、不朗读。");l.addView(report);
  threshold.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){public void onNothingSelected(android.widget.AdapterView<?> p){}public void onItemSelected(android.widget.AdapterView<?> p,android.view.View v,int pos,long id){if(!busy&&hasImage)showOverlay();}});
  try{cvReady=OpenCVLoader.initLocal();}catch(Throwable e){status.setText("OpenCV初始化失败："+e);}
  if(!cvReady)status.setText("OpenCV 初始化失败");refresh();
 }
 private void button(LinearLayout l,String text,Runnable r){Button b=new Button(this);b.setText(text);b.setAllCaps(false);b.setOnClickListener(v->r.run());l.addView(b);buttons.add(b);}
 private void refresh(){for(int i=0;i<buttons.size();i++)buttons.get(i).setEnabled(!busy&&(i<=1||(i==2?ready&&hasImage&&cvReady:(i==5?hasImage&&!lastBoxes.isEmpty():!log.isEmpty()))));threads.setEnabled(!busy);threshold.setEnabled(!busy);}
 private void pick(int code,String type){Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);i.setType(type);i.addCategory(Intent.CATEGORY_OPENABLE);startActivityForResult(i,code);}
 @Override protected void onActivityResult(int r,int c,Intent d){super.onActivityResult(r,c,d);if(c!=RESULT_OK||d==null||d.getData()==null)return;Uri u=d.getData();
  if(r==MODEL){int n=new int[]{4,2,6}[threads.getSelectedItemPosition()];submit(()->load(u,n));}
  else if(r==IMAGE)submit(()->loadImage(u));
  else if(r==SAVE)submit(()->{try(OutputStream o=getContentResolver().openOutputStream(u,"wt")){if(o==null)throw new IOException("无法写入");o.write(log.getBytes(java.nio.charset.StandardCharsets.UTF_8));}state("日志保存成功");});
  else if(r==14){float cut=cutoff();submit(()->{Bitmap b=overlay(cut);try(OutputStream o=getContentResolver().openOutputStream(u,"wt")){if(o==null||!b.compress(Bitmap.CompressFormat.PNG,100,o))throw new IOException("无法写入");}finally{b.recycle();}state("标注图片已保存");});}
 }
 interface Task{void run()throws Exception;}
 private void submit(Task t){if(busy)return;busy=true;refresh();worker.execute(()->{try{t.run();}catch(Throwable e){append("\nERROR "+e+"\n");state("失败："+e.getMessage());}finally{busy=false;runOnUiThread(this::refresh);}});}
 private void state(String s){runOnUiThread(()->status.setText(s));}
 private void append(String s){log+=s;runOnUiThread(()->report.setText(log));}
 private static String hex(byte[] b){StringBuilder s=new StringBuilder();for(byte x:b)s.append(String.format(Locale.US,"%02x",x&255));return s.toString();}
 private void load(Uri u,int n)throws Exception{
  state("正在校验模型");File tmp=File.createTempFile("layout-import-",".onnx",getCacheDir());File dst=new File(getFilesDir(),"layout-manual.onnx");
  try{MessageDigest md=MessageDigest.getInstance("SHA-256");long count=0;
   try(InputStream in=getContentResolver().openInputStream(u);OutputStream out=new FileOutputStream(tmp)){if(in==null)throw new IOException("无法读取");byte[] b=new byte[65536];int k;while((k=in.read(b))!=-1){count+=k;if(count>BYTES)throw new IOException("不是本次版面模型");md.update(b,0,k);out.write(b,0,k);}}
   String hash=hex(md.digest());if(count!=BYTES||!SHA.equals(hash))throw new IOException("SHA256或大小不匹配，请选择 pp_doclayout_s.onnx");
   long t=System.nanoTime();OrtSession candidate=create(tmp,n);
   try{run(candidate,new float[3*480*480],480,480);java.nio.file.Files.move(tmp.toPath(),dst.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);}catch(Throwable e){candidate.close();throw e;}
   if(session!=null)session.close();session=candidate;sessionThreads=n;ready=true;
   append(String.format(Locale.US,"MODEL bytes=%d sha256=%s init_and_smoke_ms=%.2f threads=%d pss_kb=%d device=%s sdk=%d\n",count,hash,(System.nanoTime()-t)/1e6,n,Debug.getPss(),Build.MODEL,Build.VERSION.SDK_INT));
   state("模型导入成功");
  }finally{tmp.delete();}
 }
 private OrtSession create(File f,int n)throws Exception{
  env=OrtEnvironment.getEnvironment();
  try(OrtSession.SessionOptions o=new OrtSession.SessionOptions()){o.setIntraOpNumThreads(n);o.setInterOpNumThreads(1);o.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);OrtSession s=env.createSession(f.getAbsolutePath(),o);
   if(!s.getInputNames().equals(new HashSet<>(Arrays.asList("image","scale_factor")))||s.getOutputNames().size()!=2){s.close();throw new IOException("模型接口不符合预期");}return s;}
 }
 private void loadImage(Uri u)throws Exception{
  MessageDigest md=MessageDigest.getInstance("SHA-256");try(InputStream in=getContentResolver().openInputStream(u)){if(in==null)throw new IOException("无法读取");byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1)md.update(b,0,n);}
  Bitmap bm=ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(),u),(d,info,src)->{if((long)info.getSize().getWidth()*info.getSize().getHeight()>40000000L)throw new IllegalArgumentException("图像超过4000万像素");d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);});
  Bitmap old=original;original=bm;if(old!=null)old.recycle();imageHash=hex(md.digest());lastBoxes=Collections.emptyList();hasImage=true;
  runOnUiThread(()->{showOverlay();status.setText("已选择原图 "+bm.getWidth()+" × "+bm.getHeight());});
 }
 private float[] preprocess(Bitmap bm){
  Mat rgba=new Mat(),rgb=new Mat(),res=new Mat();try{
   Utils.bitmapToMat(bm,rgba);Imgproc.cvtColor(rgba,rgb,Imgproc.COLOR_RGBA2RGB);Imgproc.resize(rgb,res,new Size(480,480),0,0,Imgproc.INTER_CUBIC);
   byte[] data=new byte[480*480*3];res.get(0,0,data);float[] a=new float[data.length];float[] mean={.485f,.456f,.406f},std={.229f,.224f,.225f};
   for(int i=0;i<480*480;i++)for(int c=0;c<3;c++)a[c*480*480+i]=((data[i*3+c]&255)/255f-mean[c])/std[c];return a;
  }finally{rgba.release();rgb.release();res.release();}
 }
 private static int count(Object v)throws IOException{if(v instanceof int[])return ((int[])v)[0];if(v instanceof long[])return (int)((long[])v)[0];if(v instanceof Number)return ((Number)v).intValue();throw new IOException("未知计数输出 "+v.getClass());}
 private Result run(OrtSession s,float[] a,int w,int h)throws Exception{
  long t=System.nanoTime();
  try(OnnxTensor im=OnnxTensor.createTensor(env,FloatBuffer.wrap(a),new long[]{1,3,480,480});OnnxTensor sf=OnnxTensor.createTensor(env,FloatBuffer.wrap(new float[]{480f/h,480f/w}),new long[]{1,2});OrtSession.Result r=s.run(Map.of("image",im,"scale_factor",sf))){
   Object a0=r.get(0).getValue(),a1=r.get(1).getValue();float[][] rows;int n;
   if(a0 instanceof float[][]){rows=(float[][])a0;n=count(a1);}else if(a1 instanceof float[][]){rows=(float[][])a1;n=count(a0);}else throw new IOException("检测输出形状错误");
   if(n<0||n>rows.length)throw new IOException("计数异常 "+n);
   ArrayList<Box> boxes=new ArrayList<>();for(int i=0;i<n;i++){float[] f=rows[i];if(f.length!=6)throw new IOException("检测行长度异常");for(float x:f)if(!Float.isFinite(x))throw new IOException("非有限输出");if(f[0]<0||f[1]<.3f)continue;Box b=new Box(f);if(b.id>=CN.length||b.x2<b.x1||b.y2<b.y1)throw new IOException("检测框异常");boxes.add(b);}
   return new Result(boxes,(System.nanoTime()-t)/1e6);
  }
 }
 private void detect(int n)throws Exception{
  if(!ready||!hasImage)throw new IOException("请先导入模型和图片");
  state("正在检测版面……");if(n!=sessionThreads){OrtSession candidate=create(new File(getFilesDir(),"layout-manual.onnx"),n);session.close();session=candidate;sessionThreads=n;}
  long t=System.nanoTime();Bitmap bm=original;float[] a=preprocess(bm);double pre=(System.nanoTime()-t)/1e6;
  Result first=run(session,a,bm.getWidth(),bm.getHeight());double total=(System.nanoTime()-t)/1e6;
  lastBoxes=first.boxes;runOnUiThread(this::showOverlay);
  double[] ms=new double[10];boolean stable=true;for(int i=0;i<10;i++){Result q=run(session,a,bm.getWidth(),bm.getHeight());ms[i]=q.ms;if(q.boxes.size()!=first.boxes.size())stable=false;else for(int j=0;j<q.boxes.size();j++){Box x=q.boxes.get(j),y=first.boxes.get(j);if(x.id!=y.id||Math.abs(x.score-y.score)>1e-5||Math.abs(x.x1-y.x1)>0.1||Math.abs(x.y1-y.y1)>0.1||Math.abs(x.x2-y.x2)>0.1||Math.abs(x.y2-y.y2)>0.1)stable=false;}}
  Arrays.sort(ms);StringBuilder b=new StringBuilder(String.format(Locale.US,"\nBEGIN image_sha256=%s source=%dx%d input=480x480 RGB interp=INTER_CUBIC threads=%d\npre_ms=%.2f first_infer_io_ms=%.2f first_total_ms=%.2f repeat_median_ms=%.2f repeat_max_ms=%.2f stable=%s pss_kb=%d\n",imageHash,bm.getWidth(),bm.getHeight(),n,pre,first.ms,total,(ms[4]+ms[5])/2,ms[9],stable,Debug.getPss()));
  int[] counts=new int[3];for(Box x:first.boxes){counts[0]++;if(x.score>=.5f)counts[1]++;if(x.score>=.7f)counts[2]++;b.append(String.format(Locale.US,"BOX class=%d label=%s score=%.5f xyxy=[%.2f,%.2f,%.2f,%.2f]\n",x.id,LABEL[x.id],x.score,x.x1,x.y1,x.x2,x.y2));}
  b.append("counts_0.3_0.5_0.7="+Arrays.toString(counts)+"\nEND\n");append(b.toString());state("检测完成：0.3以上 "+counts[0]+" 框；0.5以上 "+counts[1]+" 框");
 }
 private float cutoff(){return new float[]{.3f,.5f,.7f}[threshold.getSelectedItemPosition()];}
 private Bitmap overlay(float cut){
  Bitmap bm=original;float scale=Math.min(1f,1600f/Math.max(bm.getWidth(),bm.getHeight()));Bitmap scaled=Bitmap.createScaledBitmap(bm,Math.max(1,Math.round(bm.getWidth()*scale)),Math.max(1,Math.round(bm.getHeight()*scale)),true);
  Bitmap out=scaled.copy(Bitmap.Config.ARGB_8888,true);if(scaled!=bm)scaled.recycle();Canvas c=new Canvas(out);Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);p.setTextSize(Math.max(19,out.getWidth()/45f));p.setTypeface(Typeface.DEFAULT_BOLD);
  int i=0;for(Box b:lastBoxes){if(b.score<cut)continue;i++;int color=Color.HSVToColor(new float[]{(b.id*137.5f)%360,.85f,.9f});float x1=Math.max(0,Math.min(out.getWidth(),b.x1*scale)),y1=Math.max(0,Math.min(out.getHeight(),b.y1*scale)),x2=Math.max(0,Math.min(out.getWidth(),b.x2*scale)),y2=Math.max(0,Math.min(out.getHeight(),b.y2*scale));p.setStyle(Paint.Style.FILL);p.setColor((color&0x00ffffff)|0x22000000);c.drawRect(x1,y1,x2,y2,p);p.setColor(color);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(3);c.drawRect(x1,y1,x2,y2,p);p.setStyle(Paint.Style.FILL);String s=i+" "+CN[b.id]+" "+String.format(Locale.US,"%.2f",b.score);float y=Math.max(p.getTextSize(),y1);c.drawRect(x1,y-p.getTextSize(),Math.min(out.getWidth(),x1+p.measureText(s)+8),y+4,p);p.setColor(Color.WHITE);c.drawText(s,x1+3,y,p);}
  return out;
 }
 private void showOverlay(){if(original==null||isDestroyed())return;Bitmap b=overlay(cutoff());android.graphics.drawable.Drawable old=preview.getDrawable();preview.setImageBitmap(b);if(old instanceof android.graphics.drawable.BitmapDrawable){Bitmap prior=((android.graphics.drawable.BitmapDrawable)old).getBitmap();if(prior!=original&&prior!=b)prior.recycle();}}
 @Override protected void onDestroy(){worker.execute(()->{try{if(session!=null)session.close();}catch(Exception ignored){}if(original!=null)original.recycle();});worker.shutdown();super.onDestroy();}
}
