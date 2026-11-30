package com.bluestar.pointerprobe;
import android.app.Activity;
import android.os.Bundle;
import android.os.Debug;
import android.content.*;
import android.net.Uri;
import android.widget.*;
import ai.onnxruntime.*;
import org.json.*;
import java.io.*;
import java.nio.LongBuffer;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

public class MainActivity extends Activity {
 private static final int MODEL=11,CASE=12,SAVE=13;
 private static final long SIZE=83081220L;
 private final ExecutorService worker=Executors.newSingleThreadExecutor();
 private final List<Button> buttons=new ArrayList<>();
 private OrtSession session;
 private OrtEnvironment env;
 private TextView status,report;
 private String hash;
 private volatile String log="", header="";
 private volatile boolean ready=false,busy=false;
 @Override public void onCreate(Bundle b){
  super.onCreate(b);
  LinearLayout l=new LinearLayout(this);l.setOrientation(1);
  int p=(int)(16*getResources().getDisplayMetrics().density);l.setPadding(p,p,p,p);
  ScrollView scroll=new ScrollView(this);scroll.addView(l);setContentView(scroll);
  TextView title=new TextView(this);title.setText("蓝星指针网络实验 0.1.0");title.setTextSize(23);l.addView(title);
  status=new TextView(this);status.setTextSize(17);status.setText("请手动导入手机下载目录中的 ONNX 模型");l.addView(status);
  button(l,"手动导入 ONNX 模型",()->pick(MODEL));
  button(l,"运行内置排序与速度测试",()->submit(()->benchmark()));
  button(l,"导入文字框 JSON 并排序",()->pick(CASE));
  button(l,"保存诊断报告 TXT",()->{Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);i.setType("text/plain");i.addCategory(Intent.CATEGORY_OPENABLE);i.putExtra(Intent.EXTRA_TITLE,"BlueStar_Pointer_0.1.0.txt");startActivityForResult(i,SAVE);});
  button(l,"复制报告",()->{((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("报告",log));Toast.makeText(this,"已复制",Toast.LENGTH_SHORT).show();});
  report=new TextView(this);report.setTextSize(15);report.setTextIsSelectable(true);report.setText("独立排序实验，不含拍照或 OCR。原始模型文件不会被修改。");l.addView(report);
  try(InputStream in=getAssets().open("model.sha256")){hash=new String(read(in,256),java.nio.charset.StandardCharsets.UTF_8).trim();}catch(Exception e){status.setText(e.toString());}
  refresh();
 }
 private void button(LinearLayout l,String name,Runnable r){Button b=new Button(this);b.setText(name);b.setAllCaps(false);b.setOnClickListener(v->r.run());l.addView(b);buttons.add(b);}
 private void refresh(){for(int i=0;i<buttons.size();i++)buttons.get(i).setEnabled(!busy&&(i==0||((i<=2)?ready:!log.isEmpty())));}
 private void pick(int code){Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);i.setType("*/*");i.addCategory(Intent.CATEGORY_OPENABLE);startActivityForResult(i,code);}
 @Override protected void onActivityResult(int r,int c,Intent d){super.onActivityResult(r,c,d);if(c!=RESULT_OK||d==null||d.getData()==null)return;Uri u=d.getData();if(r==MODEL)submit(()->load(u));else if(r==CASE)submit(()->loadCase(u));else if(r==SAVE)submit(()->{try(OutputStream o=getContentResolver().openOutputStream(u,"wt")){if(o==null)throw new IOException("无法写入");o.write(log.getBytes(java.nio.charset.StandardCharsets.UTF_8));}state("报告保存成功");});}
 interface Task{void run()throws Exception;}
 private void submit(Task t){if(busy)return;busy=true;refresh();worker.execute(()->{try{t.run();}catch(Throwable e){state("失败："+e);publish(log+"\nERROR "+e);}finally{busy=false;runOnUiThread(this::refresh);}});}
 private void state(String s){runOnUiThread(()->status.setText(s));}
 private void publish(String s){log=s;runOnUiThread(()->report.setText(s));}
 private static byte[] read(InputStream in,int max)throws IOException{if(in==null)throw new IOException("无法打开文件");ByteArrayOutputStream o=new ByteArrayOutputStream();byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1){if(o.size()+n>max)throw new IOException("文件过大");o.write(b,0,n);}return o.toByteArray();}
 private static String hex(byte[] b){StringBuilder s=new StringBuilder();for(byte x:b)s.append(String.format(Locale.US,"%02x",x&255));return s.toString();}
 private void load(Uri u)throws Exception{
  if(hash==null||!hash.matches("[0-9a-f]{64}"))throw new IOException("校验配置缺失");
  state("读取并校验模型……");File tmp=new File(getCacheDir(),"import.tmp"),dst=new File(getFilesDir(),"pointer.onnx");long count=0;
  MessageDigest md=MessageDigest.getInstance("SHA-256");
  try{
   try(InputStream in=getContentResolver().openInputStream(u);OutputStream out=new FileOutputStream(tmp)){if(in==null)throw new IOException("无法读取");byte[] buf=new byte[262144];int n;while((n=in.read(buf))!=-1){count+=n;if(count>SIZE)throw new IOException("请选择解压后的 ONNX 文件");md.update(buf,0,n);out.write(buf,0,n);}}
   String got=hex(md.digest());if(count!=SIZE||!hash.equals(got))throw new IOException("文件大小或 SHA-256 不匹配");
   ready=false;if(session!=null){session.close();session=null;}
   java.nio.file.Files.move(tmp.toPath(),dst.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
   state("校验成功，初始化模型……");env=OrtEnvironment.getEnvironment();long t=System.nanoTime();long before=Debug.getPss();
   try(OrtSession.SessionOptions o=new OrtSession.SessionOptions()){o.setIntraOpNumThreads(4);o.setInterOpNumThreads(1);o.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);session=env.createSession(dst.getAbsolutePath(),o);}
   if(!session.getInputNames().equals(new HashSet<>(Arrays.asList("boxes","labels")))||!session.getOutputNames().contains("logits"))throw new IOException("模型接口不匹配");
   infer(new long[][]{{20,20,200,40}});
   ready=true;header=String.format(Locale.US,"MODEL bytes=%d sha256=%s load_first_ms=%.2f pss_before_kb=%d pss_after_kb=%d\nDEVICE %s SDK=%d threads=4\n",count,got,(System.nanoTime()-t)/1e6,before,Debug.getPss(),android.os.Build.MODEL,android.os.Build.VERSION.SDK_INT);publish(header);state("模型手动导入成功");
  }finally{if(tmp.exists())tmp.delete();}
 }
 private float[][] infer(long[][] b)throws Exception{
  int n=b.length;long[] flat=new long[4*n],labels=new long[n];Arrays.fill(labels,2);for(int i=0;i<n;i++)System.arraycopy(b[i],0,flat,i*4,4);
  try(OnnxTensor a=OnnxTensor.createTensor(env,LongBuffer.wrap(flat),new long[]{1,n,4});OnnxTensor l=OnnxTensor.createTensor(env,LongBuffer.wrap(labels),new long[]{1,n});OrtSession.Result r=session.run(Map.of("boxes",a,"labels",l))){
   float[][][] v=(float[][][])r.get(0).getValue();if(v.length!=1||v[0].length!=n)throw new IOException("输出形状异常");for(float[] row:v[0]){if(row.length!=n)throw new IOException("输出形状异常");for(float x:row)if(!Float.isFinite(x))throw new IOException("非有限输出");}return v[0];
  }
 }
 private static Integer[] order(float[][] z){int n=z.length;double[] vote=new double[n];Integer[] idx=new Integer[n];for(int i=0;i<n;i++){idx[i]=i;for(int j=i+1;j<n;j++){double s=1/(1+Math.exp(-z[i][j]));vote[j]+=s;vote[i]+=1-s;}}Arrays.sort(idx,Comparator.comparingDouble((Integer i)->vote[i]).thenComparingInt(i->i));return idx;}
 private String test(String name,long[][] b,String[] ids,String[] texts,String[] expected)throws Exception{
  int n=b.length;float[][] z=infer(b);long t=System.nanoTime();Integer[] o=order(z);double post=(System.nanoTime()-t)/1e6;String[] got=new String[n];for(int i=0;i<n;i++)got[i]=ids[o[i]];
  StringBuilder s=new StringBuilder("\nCASE "+name+" N="+n+" order="+Arrays.toString(got)+" post_ms="+post+"\n");
  if(expected!=null){Map<String,Integer> e=new HashMap<>();for(int i=0;i<n;i++)e.put(expected[i],i);long good=0,total=(long)n*(n-1)/2;for(int i=0;i<n;i++)for(int j=i+1;j<n;j++)if(e.get(got[i])<e.get(got[j]))good++;s.append(String.format(Locale.US,"pair_accuracy=%.6f exact=%s\n",total==0?1.0:(double)good/total,Arrays.equals(got,expected)));}
  for(int i=0;i<3;i++)infer(b);double[] ms=new double[10];for(int i=0;i<10;i++){t=System.nanoTime();infer(b);ms[i]=(System.nanoTime()-t)/1e6;}Arrays.sort(ms);s.append(String.format(Locale.US,"inference_with_tensor_io_ms median=%.2f max=%.2f pss_kb=%d\n",(ms[4]+ms[5])/2,ms[9],Debug.getPss()));
  if(texts!=null){s.append("排序后的文字：\n");for(int i:o)s.append(texts[i]).append('\n');}
  return s.toString();
 }
 private void benchmark()throws Exception{
  StringBuilder s=new StringBuilder(header);
  for(int n:new int[]{20,40,76,150,300}){int cols=n==20?1:2,rows=(n+cols-1)/cols;List<Integer> perm=new ArrayList<>();String[] expected=new String[n],ids=new String[n];long[][] b=new long[n][4];for(int i=0;i<n;i++){perm.add(i);expected[i]=""+i;}Collections.shuffle(perm,new Random(0));for(int k=0;k<n;k++){int i=perm.get(k);long x=40+(i/rows)*(960/cols),y=30+900L*(i%rows)/rows;b[k]=new long[]{x,y,x+900/cols-30,y+Math.max(1,600/rows)};ids[k]=""+i;}state("测试 "+n+" 框……");s.append(test("synthetic_"+cols+"col",b,ids,null,expected));publish(s.toString());}
  state("测试完成，请保存报告");
 }
 private static long norm(double x,double scale)throws IOException{if(!Double.isFinite(x))throw new IOException("非有限坐标");return Math.max(0,Math.min(1000,Math.round(x*1000/scale)));}
 private void loadCase(Uri u)throws Exception{
  String raw;try(InputStream in=getContentResolver().openInputStream(u)){raw=new String(read(in,4*1024*1024),java.nio.charset.StandardCharsets.UTF_8);}
  JSONObject obj=new JSONObject(raw);JSONArray a=obj.getJSONArray("boxes");int n=a.length();if(n<1||n>300)throw new IOException("支持1～300框");
  double w=obj.optDouble("width",1000),h=obj.optDouble("height",1000);if(!Double.isFinite(w)||!Double.isFinite(h)||w<=0||h<=0)throw new IOException("尺寸错误");
  long[][] b=new long[n][4];String[] ids=new String[n],texts=new String[n];Set<String> seen=new HashSet<>();
  for(int i=0;i<n;i++){JSONObject q=a.getJSONObject(i);JSONArray v=q.getJSONArray("bbox");if(v.length()!=4)throw new IOException("bbox须为xyxy");for(int j=0;j<4;j++)b[i][j]=norm(v.getDouble(j),j%2==0?w:h);if(b[i][2]<=b[i][0]||b[i][3]<=b[i][1])throw new IOException("无效框 "+i);ids[i]=q.optString("id",""+i);texts[i]=q.optString("text",ids[i]);if(!seen.add(ids[i]))throw new IOException("重复ID");}
  JSONArray e=obj.optJSONArray("expected_order");String[] expected=null;if(e!=null){if(e.length()!=n)throw new IOException("expected_order长度错误");expected=new String[n];Set<String> set=new HashSet<>();for(int i=0;i<n;i++){expected[i]=e.getString(i);set.add(expected[i]);}if(!set.equals(seen))throw new IOException("expected_order ID错误");}
  state("正在排序……");publish(log+test(obj.optString("name","imported"),b,ids,texts,expected));state("导入框排序完成");
 }
 @Override protected void onDestroy(){worker.execute(()->{try{if(session!=null)session.close();}catch(Exception ignored){}});worker.shutdown();super.onDestroy();}
}
