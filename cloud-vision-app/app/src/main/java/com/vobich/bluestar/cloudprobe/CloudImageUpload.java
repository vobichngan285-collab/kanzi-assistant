package com.vobich.bluestar.cloudprobe;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import org.opencv.android.OpenCVLoader;
import org.opencv.android.Utils;
import org.opencv.core.Mat;
import org.opencv.imgproc.Imgproc;
import java.io.ByteArrayOutputStream;

/** All actual image transports pass here exactly once. No model, OCR or camera control.
 * OFF returns the identical original byte array. ON 50/70 uses the validated
 * RGBA2GRAY -> opaque ARGB8888 -> Android JPEG encoder; 100 passes color through.
 * Source JPEG is retained by callers for future image rechecks, not overwritten. */
final class CloudImageUpload {
    static final String PREF_ENABLED="global_cloud_image_saving_v1";
    static final String PREF_QUALITY="global_cloud_image_quality_v1";
    private static volatile Context context;
    static void init(Context c){context=c.getApplicationContext();}
    private static SharedPreferences settings(){return context.getSharedPreferences("kanzi_settings",Context.MODE_PRIVATE);}
    static boolean enabled(){return context!=null&&settings().getBoolean(PREF_ENABLED,false);}
    static int quality(){int q=context==null?70:settings().getInt(PREF_QUALITY,70);return q==50||q==100?q:70;}
    static String qualityLabel(){int q=quality();return q==100?"原图":q+"%";}
    static byte[] prepare(byte[] input){
        if(input==null||input.length==0)throw new IllegalArgumentException("没有可用的照片");
        int[] before=dimensions(input);
        if(!enabled())return input;
        int quality=quality();
        if(quality==100)return input;
        byte[] jpeg=grayJpeg(input,quality);
        int[] after=dimensions(jpeg);
        if(before[0]!=after[0]||before[1]!=after[1])
            throw new IllegalStateException("省流处理改变图片分辨率");
        return jpeg;
    }
    private static int[] dimensions(byte[] b){
        BitmapFactory.Options opt=new BitmapFactory.Options();opt.inJustDecodeBounds=true;
        BitmapFactory.decodeByteArray(b,0,b.length,opt);
        if(opt.outWidth<=0||opt.outHeight<=0)throw new IllegalArgumentException("JPEG尺寸无效");
        return new int[]{opt.outWidth,opt.outHeight};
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
}
