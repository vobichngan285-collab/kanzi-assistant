package com.vobich.bluestar.cloudprobe;
import java.io.*;
import java.util.zip.*;
/** Minimal lossless PNG, grayscale 8bpp or true 1bpp; no resizing. */
final class GrayPng {
 static byte[] encode(byte[] gray,int w,int h,boolean binary)throws IOException{
  if(w<1||h<1||(long)w*h!=gray.length)throw new IllegalArgumentException("invalid gray");
  ByteArrayOutputStream out=new ByteArrayOutputStream();DataOutputStream d=new DataOutputStream(out);
  d.write(new byte[]{(byte)137,80,78,71,13,10,26,10});
  ByteArrayOutputStream hb=new ByteArrayOutputStream();DataOutputStream hd=new DataOutputStream(hb);
  hd.writeInt(w);hd.writeInt(h);hd.writeByte(binary?1:8);hd.writeByte(0);hd.writeByte(0);hd.writeByte(0);hd.writeByte(0);chunk(d,"IHDR",hb.toByteArray());
  ByteArrayOutputStream z=new ByteArrayOutputStream();Deflater def=new Deflater(1);
  try(DeflaterOutputStream zz=new DeflaterOutputStream(z,def,65536)){
   byte[] row=new byte[(binary?(w+7)/8:w)+1];byte[] prev=new byte[w];
   for(int y=0;y<h;y++){
    if(binary){java.util.Arrays.fill(row,(byte)0);for(int x=0;x<w;x++){int v=gray[y*w+x]&255;if(v!=0&&v!=255)throw new IllegalArgumentException("not binary");if(v==255)row[1+(x>>3)]|=(byte)(128>>(x&7));}}
    else {row[0]=2;for(int x=0;x<w;x++){byte v=gray[y*w+x];row[x+1]=(byte)(v-prev[x]);prev[x]=v;}}
    zz.write(row);
   }
  }finally{def.end();}
  chunk(d,"IDAT",z.toByteArray());chunk(d,"IEND",new byte[0]);return out.toByteArray();
 }
 private static void chunk(DataOutputStream d,String name,byte[] b)throws IOException{
  byte[] type=name.getBytes(java.nio.charset.StandardCharsets.US_ASCII);CRC32 crc=new CRC32();crc.update(type);crc.update(b);d.writeInt(b.length);d.write(type);d.write(b);d.writeInt((int)crc.getValue());
 }
}
