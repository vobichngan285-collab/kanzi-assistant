package com.vobich.bluestar.cloudprobe;
import org.junit.Test;
import static org.junit.Assert.*;
import java.io.*;
import java.util.zip.*;
public class GrayPngTest {
 private static void verify(byte[] pixels,int w,int h,boolean binary)throws Exception{
  byte[] png=GrayPng.encode(pixels,w,h,binary);
  DataInputStream in=new DataInputStream(new ByteArrayInputStream(png));
  assertEquals(0x89504e470d0a1a0aL,in.readLong());
  ByteArrayOutputStream compressed=new ByteArrayOutputStream();
  boolean header=false,end=false;
  while(in.available()>0){
   int length=in.readInt();assertTrue(length>=0&&length<=in.available()-8);
   byte[] name=new byte[4];in.readFully(name);byte[] data=new byte[length];in.readFully(data);
   CRC32 crc=new CRC32();crc.update(name);crc.update(data);assertEquals((int)crc.getValue(),in.readInt());
   String kind=new String(name,java.nio.charset.StandardCharsets.US_ASCII);
   if(kind.equals("IHDR")){
    assertFalse(header);header=true;assertEquals(13,length);
    DataInputStream hdr=new DataInputStream(new ByteArrayInputStream(data));
    assertEquals(w,hdr.readInt());assertEquals(h,hdr.readInt());assertEquals(binary?1:8,hdr.readUnsignedByte());
    for(int i=0;i<4;i++)assertEquals(0,hdr.readUnsignedByte());
   }else if(kind.equals("IDAT"))compressed.write(data);
   else if(kind.equals("IEND")){assertEquals(0,length);end=true;assertEquals(0,in.available());}
  }
  assertTrue(header&&end);
  DataInputStream rows=new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(compressed.toByteArray())));
  byte[] prev=new byte[w];
  for(int y=0;y<h;y++){
   int filter=rows.readUnsignedByte();
   assertEquals(binary?0:2,filter);
   if(binary){
    byte[] packed=new byte[(w+7)/8];rows.readFully(packed);
    for(int x=0;x<w;x++)assertEquals(pixels[y*w+x]&255,((packed[x>>3]>>(7-(x&7)))&1)*255);
    if(w%8!=0)assertEquals(0,packed[packed.length-1]&((1<<(8-w%8))-1));
   }else{
    for(int x=0;x<w;x++){prev[x]=(byte)(rows.readUnsignedByte()+prev[x]);assertEquals(pixels[y*w+x]&255,prev[x]&255);}
   }
  }
  assertEquals(-1,rows.read());rows.close();
 }
 @Test public void binaryPreservesOddWidth()throws Exception{
  verify(new byte[]{0,(byte)255,0,(byte)255,0,(byte)255,0,(byte)255,0,(byte)255,0,(byte)255,0,(byte)255,0,(byte)255,0,(byte)255},9,2,true);
 }
 @Test public void grayRoundTrip()throws Exception{
  verify(new byte[]{0,1,55,99,127,(byte)200,(byte)255,5,7},3,3,false);
 }
 @Test(expected=IllegalArgumentException.class)public void nonBinaryRejected()throws Exception{GrayPng.encode(new byte[]{42},1,1,true);}
}
