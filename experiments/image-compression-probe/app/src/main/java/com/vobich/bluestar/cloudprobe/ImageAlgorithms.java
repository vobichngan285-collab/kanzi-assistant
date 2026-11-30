package com.vobich.bluestar.cloudprobe;
import android.graphics.*;
import org.opencv.android.Utils;
import org.opencv.core.*;
import org.opencv.imgproc.Imgproc;
final class ImageAlgorithms {
 static {System.loadLibrary("lept_probe");}
 static native byte[] lept(byte[] gray,int w,int h,int mode);
 static final String[] NAMES={"原图彩色（对照）","OpenCV 灰度","Leptonica 背景归一化","Leptonica Adaptive Otsu","Leptonica Sauvola","Leptonica 背景归一化+Otsu","OpenCV 自适应高斯二值","OpenCV CLAHE 对比度增强","OpenCV Canny 素描边缘"};
 static boolean binary(int mode){return mode==3||mode==4||mode==5||mode==6||mode==8;}
 static byte[] process(Bitmap bm,int mode){
  if(mode<=0||mode>=NAMES.length)throw new IllegalArgumentException("mode");
  int w=bm.getWidth(),h=bm.getHeight();Mat rgba=new Mat(),g=new Mat(),o=new Mat();
  try{
   Utils.bitmapToMat(bm,rgba);Imgproc.cvtColor(rgba,g,Imgproc.COLOR_RGBA2GRAY);rgba.release();
   if(mode==1||mode>=2&&mode<=5){
    byte[] gray=new byte[w*h];g.get(0,0,gray);
    return mode==1?gray:lept(gray,w,h,mode-2);
   }
   if(mode==6)Imgproc.adaptiveThreshold(g,o,255,Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C,Imgproc.THRESH_BINARY,31,10);
   if(mode==7){org.opencv.imgproc.CLAHE c=Imgproc.createCLAHE(2.0,new Size(8,8));try{c.apply(g,o);}finally{c.collectGarbage();c.clear();}}
   if(mode==8){Imgproc.Canny(g,o,60,120);Core.bitwise_not(o,o);}
   byte[] gray=new byte[w*h];o.get(0,0,gray);return gray;
  }finally{rgba.release();g.release();o.release();}
 }
 static Bitmap bitmap(byte[] gray,int w,int h){
  Bitmap b=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);int[] row=new int[w];
  for(int y=0;y<h;y++){for(int x=0;x<w;x++){int v=gray[y*w+x]&255;row[x]=0xff000000|v<<16|v<<8|v;}b.setPixels(row,0,w,0,y,w,1);}return b;
 }
}
