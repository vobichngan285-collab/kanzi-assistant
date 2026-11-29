package com.vobich.bluestar.openocrlab
import org.junit.Test
import org.junit.Assert.*

class ShapeSessionPolicyTest {
 @Test fun freshOnlyOnExactChange(){
  val p=ShapeSessionPolicy(true)
  val a=longArrayOf(6,3,48,339)
  val b=longArrayOf(6,3,48,491)
  assertFalse(p.needsFresh(a))
  p.completed(a)
  assertFalse(p.needsFresh(a.copyOf()))
  assertTrue(p.needsFresh(b))
  p.completed(b)
  assertTrue(p.needsFresh(a))
  assertTrue(p.needsFresh(longArrayOf(1,3,48,491)))
  p.reset()
  assertFalse(p.needsFresh(a))
 }
 @Test fun residentControlNeverResets(){
  val p=ShapeSessionPolicy(false)
  p.completed(longArrayOf(6,3,48,429))
  assertFalse(p.needsFresh(longArrayOf(6,3,48,414)))
 }
 @Test fun defensiveCopy(){
  val p=ShapeSessionPolicy(true)
  val a=longArrayOf(6,3,48,339)
  p.completed(a);a[3]=491
  assertTrue(p.needsFresh(a))
 }
}
