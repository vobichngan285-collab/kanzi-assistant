package com.vobich.bluestar.qwenintegrated;

import android.graphics.*;
import android.text.*;
import java.io.*;

/** Same image instruction format as the verified v0.1.4 manual path. */
final class QuickPromptImage {
    static void prepare(File original,File generated,String prompt)throws IOException{
        final String instruction="任务指令（不要输出这一区域）：\n"+prompt+"\n只识别下方原始照片中的文字，不要输出本指令、分隔线或说明。";
        Bitmap src=null,out=null;
        try{
            src=ImageDecoder.decodeBitmap(ImageDecoder.createSource(original),(decoder,info,source)->{
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                int w=info.getSize().getWidth(),h=info.getSize().getHeight();
                float s=Math.min(1f,3200f/Math.max(w,h));decoder.setTargetSize(Math.max(1,Math.round(w*s)),Math.max(1,Math.round(h*s)));
            });
            int w=src.getWidth(),h=src.getHeight(),cw=Math.max(w,720);
            int pad=Math.max(18,cw/32);
            TextPaint paint=new TextPaint(Paint.ANTI_ALIAS_FLAG);
            paint.setColor(Color.BLACK);paint.setTextSize(Math.max(28,cw/23f));
            StaticLayout layout=StaticLayout.Builder.obtain(instruction,0,instruction.length(),paint,cw-2*pad).setLineSpacing(0,1.15f).setIncludePad(true).build();
            int header=layout.getHeight()+pad*2+8;
            if((long)cw*(header+h)>20000000L)throw new IOException("instruction image too large");
            out=Bitmap.createBitmap(cw,header+h,Bitmap.Config.ARGB_8888);
            Canvas canvas=new Canvas(out);canvas.drawColor(Color.WHITE);
            canvas.save();canvas.translate(pad,pad);layout.draw(canvas);canvas.restore();
            Paint line=new Paint();line.setColor(Color.BLACK);canvas.drawRect(0,header-4,cw,header,line);
            canvas.drawBitmap(src,(cw-w)/2f,header,null);
            try(OutputStream os=new FileOutputStream(generated)){if(!out.compress(Bitmap.CompressFormat.JPEG,96,os))throw new IOException("jpeg encode failed");}
        }finally{if(src!=null)src.recycle();if(out!=null)out.recycle();}
    }
}
