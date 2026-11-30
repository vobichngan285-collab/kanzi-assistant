package com.vobich.bluestar.cloudprobe;
import org.junit.Test;
import static org.junit.Assert.*;
import java.io.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
public class GrayPngTest {
 @Test public void binaryPreservesOddWidth()throws Exception{
  byte[] p={0,(byte)255,0,(byte)255,0,(byte)255,0,(byte)255,0,(byte)255,0,(byte)255,0,(byte)255,0,(byte)255,0,(byte)255};
  byte[] png=GrayPng.encode(p,9,2,true);assertEquals(1,png[24]);BufferedImage b=ImageIO.read(new ByteArrayInputStream(png));assertEquals(9,b.getWidth());assertEquals(2,b.getHeight());for(int i=0;i<p.length;i++)assertEquals(p[i]&255,b.getRaster().getSample(i%9,i/9,0)*255);
 }
 @Test public void grayRoundTrip()throws Exception{
  byte[] p={0,1,55,99,127,(byte)200,(byte)255,5,7};byte[] png=GrayPng.encode(p,3,3,false);assertEquals(8,png[24]);BufferedImage b=ImageIO.read(new ByteArrayInputStream(png));for(int i=0;i<p.length;i++)assertEquals(p[i]&255,b.getRaster().getSample(i%3,i/3,0));
 }
}
