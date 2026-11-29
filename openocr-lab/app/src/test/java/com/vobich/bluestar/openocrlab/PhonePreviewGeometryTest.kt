package com.vobich.bluestar.openocrlab

import com.vobich.bluestar.cloudprobe.PhonePreviewGeometry
import org.junit.Assert.*
import org.junit.Test

class PhonePreviewGeometryTest {
 @Test fun portraitDoesNotRotateSensorTwice(){
  val fit=PhonePreviewGeometry.camera2Preview(360,720,1920,1080,90,0,false,false)
  assertEquals(360f,fit.fittedWidth,.01f)
  assertEquals(640f,fit.fittedHeight,.01f)
  assertEquals(0f,fit.textureMatrix[1],.0001f)
  assertEquals(0f,fit.textureMatrix[3],.0001f)
  assertEquals(40f,fit.textureMatrix[5],.01f)
  assertEquals(1f,fit.textureMatrix[0],.0001f)
  assertEquals(640f/720f,fit.textureMatrix[4],.0001f)
 }
 @Test fun nativeGeometryKeepsAspectRatio(){
  val fit=PhonePreviewGeometry.camera2Preview(360,720,4096,3072,90,0,false,false)
  assertEquals(360f,fit.fittedWidth,.01f)
  assertEquals(480f,fit.fittedHeight,.01f)
  assertEquals(120f,fit.textureMatrix[5],.01f)
 }
}
