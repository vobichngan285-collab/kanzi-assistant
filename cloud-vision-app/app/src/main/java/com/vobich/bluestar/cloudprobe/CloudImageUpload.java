package com.vobich.bluestar.cloudprobe;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.SystemClock;
import org.opencv.android.OpenCVLoader;
import org.opencv.android.Utils;
import org.opencv.core.Mat;
import org.opencv.imgproc.Imgproc;
import java.io.ByteArrayOutputStream;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.UUID;
import java.util.WeakHashMap;
import org.json.JSONArray;
import org.json.JSONObject;

/** All actual image transports pass here exactly once. No model, OCR or camera control.
 * OFF returns the identical original byte array. ON 50/70 uses the validated
 * RGBA2GRAY -> opaque ARGB8888 -> Android JPEG encoder; 100 passes color through.
 * Source JPEG is retained by callers for future image rechecks, not overwritten.
 * Diagnostics contain only numeric fields, fixed source/task IDs and image digests. */
final class CloudImageUpload {
    static final String PREF_ENABLED="global_cloud_image_saving_v1";
    static final String PREF_QUALITY="global_cloud_image_quality_v1";
    private static final String LOG="global_image_upload_diagnostics_v1";
    private static volatile Context context;
    private static final WeakHashMap<byte[],Source> sources=new WeakHashMap<>();
    private static final int MAX=50;
    static void init(Context c){context=c.getApplicationContext();}
    private static SharedPreferences settings(){return context.getSharedPreferences("kanzi_settings",Context.MODE_PRIVATE);}
    static boolean enabled(){return context!=null&&settings().getBoolean(PREF_ENABLED,false);}
    static int quality(){int q=context==null?70:settings().getInt(PREF_QUALITY,70);return q==50||q==100?q:70;}
    static String qualityLabel(){int q=quality();return q==100?"原图":q+"%";}
    private static final class Source {
        final String name;final int w,h,bytes;
        Source(String s,int w,int h,int bytes){name=s;this.w=w;this.h=h;this.bytes=bytes;}
    }
    static synchronized void mark(byte[] jpeg,String source,int w,int h,int bytes){
        if(jpeg!=null)sources.put(jpeg,new Source(source,w,h,bytes));
    }
    private static synchronized Source source(byte[] jpeg){return sources.get(jpeg);}
    private static String fixed(String s){return s!=null&&s.matches("[A-Za-z0-9_-]{1,48}")?s:"custom";}
    private static SharedPreferences log(){return context.getSharedPreferences(LOG,Context.MODE_PRIVATE);}
    private static JSONArray load(){try{return new JSONArray(log().getString("records","[]"));}catch(Exception e){return new JSONArray();}}
    private static synchronized void write(JSONObject v){
        if(context==null)return;
        try{
            JSONArray old=load(),next=new JSONArray();
            long cutoff=System.currentTimeMillis()-7L*24*60*60*1000;
            for(int i=0;i<old.length();i++){
                JSONObject row=old.optJSONObject(i);
                if(row!=null&&row.optLong("at")>=cutoff&&!row.optString("id").equals(v.optString("id")))next.put(row);
            }
            next.put(v);
            JSONArray bounded=new JSONArray();
            for(int i=Math.max(0,next.length()-MAX);i<next.length();i++)bounded.put(next.get(i));
            log().edit().putString("records",bounded.toString()).apply();
        }catch(Exception ignored){}
    }
    static synchronized void clear(){if(context!=null)log().edit().clear().apply();}
    static synchronized String summary(){
        if(context==null)return "";
        StringBuilder b=new StringBuilder("\n【实际图片上传诊断】\n最近50条/7天；HTTP正文不等于运营商总流量；清晰度为抽样梯度均方参考值，不代表OCR准确率。\n");
        JSONArray a=load();
        long cutoff=System.currentTimeMillis()-7L*24*60*60*1000;
        for(int i=a.length()-1;i>=0;i--){
            JSONObject v=a.optJSONObject(i);
            if(v!=null&&v.optLong("at")>=cutoff)b.append(v.toString()).append('\n');
        }
        return b.toString();
    }
    static final class Audit {
        final JSONObject v=new JSONObject();byte[] jpeg;boolean complete;
        Audit(String task,String route){
            put("id",UUID.randomUUID().toString());put("at",System.currentTimeMillis());
            put("task",fixed(task));put("route",fixed(route));put("state","preparing");
        }
        private void put(String k,Object value){try{v.put(k,value);}catch(Exception ignored){}}
        private void state(String s){put("state",s);write(v);}
        void body(int bytes){put("request_bytes",bytes);state("body_ready");}
        void sent(){put("body_write_complete",1);state("body_written");}
        void http(int code){put("http_status",code);state("http_response");}
        void success(int in,int out,long first){
            put("prompt_tokens",in);put("completion_tokens",out);put("first_speakable_ms",first);
            complete=true;state("response_parsed");
        }
        void finish(boolean cancelled){if(!complete)state(cancelled?"cancelled":"failed");}
    }
    static Audit prepare(byte[] input,String task,String route)throws Exception{
        if(input==null||input.length==0)throw new IllegalArgumentException("没有可用的照片");
        Audit a=new Audit(task,route);
        boolean on=enabled();int q=quality();long start=SystemClock.elapsedRealtime();
        a.put("enabled",on?1:0);a.put("quality",q);a.put("algorithm",!on?"legacy":q==100?"color":"opencv_rgba2gray");
        Source src=source(input);
        a.put("source",src==null?("model-probe".equals(task)?"model_probe":"unmarked"):src.name);
        if(src!=null){a.put("capture_width",src.w);a.put("capture_height",src.h);a.put("capture_bytes",src.bytes);}
        a.put("input_bytes",input.length);
        try{
            int[] before=dimensions(input);
            a.put("input_width",before[0]);a.put("input_height",before[1]);
            a.jpeg=on&&q!=100?grayJpeg(input,q):input;
            int[] after=dimensions(a.jpeg);
            if(on&&(before[0]!=after[0]||before[1]!=after[1]))throw new IllegalStateException("省流处理改变图片分辨率");
            a.put("upload_width",after[0]);a.put("upload_height",after[1]);a.put("upload_bytes",a.jpeg.length);
            a.put("saving_pct",Math.round(10000.0*(1-a.jpeg.length/(double)input.length))/100.0);
            a.put("process_ms",SystemClock.elapsedRealtime()-start);
            long diagnosticAt=SystemClock.elapsedRealtime();
            a.put("upload_sha256",sha(a.jpeg));
            double sharpBefore=sharp(input,before),sharpAfter=a.jpeg==input?sharpBefore:sharp(a.jpeg,after);
            a.put("sharp_input",sharpBefore);a.put("sharp_upload",sharpAfter);
            a.put("diagnostic_ms",SystemClock.elapsedRealtime()-diagnosticAt);
            a.state("prepared");return a;
        }catch(Exception|OutOfMemoryError ex){
            a.put("failure_type",ex.getClass().getSimpleName());a.state("prepare_failed");throw ex;
        }
    }
    private static int[] dimensions(byte[] b){
        BitmapFactory.Options opt=new BitmapFactory.Options();opt.inJustDecodeBounds=true;
        BitmapFactory.decodeByteArray(b,0,b.length,opt);
        if(opt.outWidth<=0||opt.outHeight<=0)throw new IllegalArgumentException("JPEG尺寸无效");
        return new int[]{opt.outWidth,opt.outHeight};
    }
    private static String sha(byte[] b)throws Exception{
        byte[] digest=MessageDigest.getInstance("SHA-256").digest(b);
        StringBuilder s=new StringBuilder(64);for(byte v:digest)s.append(String.format(Locale.ROOT,"%02x",v&255));return s.toString();
    }
    private static byte[] grayJpeg(byte[] input,int q){
        if(!OpenCVLoader.initLocal())throw new IllegalStateException("OpenCV初始化失败");
        BitmapFactory.Options opt=new BitmapFactory.Options();opt.inScaled=false;
        opt.inPreferredConfig=Bitmap.Config.ARGB_8888;
        opt.inPreferredColorSpace=android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB);
        Bitmap bm=BitmapFactory.decodeByteArray(input,0,input.length,opt);
        if(bm==null)throw new IllegalArgumentException("JPEG解码失败");
        Bitmap out=null;
        Mat rgba=new Mat(),g=new Mat();
        try{
            int w=bm.getWidth(),h=bm.getHeight();
            Utils.bitmapToMat(bm,rgba);Imgproc.cvtColor(rgba,g,Imgproc.COLOR_RGBA2GRAY);rgba.release();
            byte[] gray=new byte[w*h];g.get(0,0,gray);
            out=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);int[] row=new int[w];
            for(int y=0;y<h;y++){for(int x=0;x<w;x++){int v=gray[y*w+x]&255;row[x]=0xff000000|v<<16|v<<8|v;}out.setPixels(row,0,w,0,y,w,1);}
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            if(!out.compress(Bitmap.CompressFormat.JPEG,q,bytes))throw new IllegalStateException("JPEG编码失败");
            return bytes.toByteArray();
        }finally{rgba.release();g.release();if(out!=null)out.recycle();bm.recycle();}
    }
    private static int gray(int p){return (77*((p>>16)&255)+150*((p>>8)&255)+29*(p&255)+128)>>8;}
    // Equal-power-of-two sampled JPEG decode, then mean squared nearest-neighbor
    // luma gradient. No pass/fail threshold; not a full-resolution blur metric.
    private static double sharp(byte[] b,int[] size){
        Bitmap bm=null;
        try{
            BitmapFactory.Options o=new BitmapFactory.Options();o.inSampleSize=1;
            while(Math.max(size[0],size[1])/o.inSampleSize>1024)o.inSampleSize*=2;
            bm=BitmapFactory.decodeByteArray(b,0,b.length,o);
            if(bm==null||bm.getWidth()<2||bm.getHeight()<2)return -1;
            int w=bm.getWidth(),h=bm.getHeight();long sum=0,n=0;
            int step=Math.max(1,Math.min(w,h)/200);
            for(int y=0;y<h-1;y+=step)for(int x=0;x<w-1;x+=step){
                int z=gray(bm.getPixel(x,y));int dx=z-gray(bm.getPixel(x+1,y)),dy=z-gray(bm.getPixel(x,y+1));
                sum+=(long)dx*dx+(long)dy*dy;n+=2;
            }
            return n==0?-1:Math.round(100.0*sum/n)/100.0;
        }catch(Exception|OutOfMemoryError e){return -1;}
        finally{if(bm!=null)bm.recycle();}
    }
}
