package com.vobich.bluestar.openocrlab

/** Main-thread confined task identity. Preview changes never advance this gate. */
class LatestTask {
 var generation=0L
  private set
 var automatic=false
  private set
 var active=false
  private set
 fun resume(){active=true}
 fun pause(){active=false;generation++}
 fun mode(auto:Boolean):Long {automatic=auto;return next()}
 fun next():Long {generation++;return generation}
 fun accepts(id:Long)=active&&id==generation
}

/** Conservative near-duplicate filter: retain numeric and price changes. */
object AutoTextRepeat {
 private fun normalized(s:String)=s.filterNot{it.isWhitespace()}
 private fun numbers(s:String)=Regex("[\\p{Sc}]?\\d+(?:[.,．，]\\d+)*%?").findAll(s).map{it.value}.toList()
 fun same(a:String,b:String):Boolean {
  val x=normalized(a);val y=normalized(b)
  if(x.isEmpty()||y.isEmpty())return false
  if(x==y)return true
  if(numbers(x)!=numbers(y))return false
  if(x.filter{it in "零〇一二三四五六七八九十百千万亿两"}!=y.filter{it in "零〇一二三四五六七八九十百千万亿两"})return false
  val limit=maxOf(x.length,y.length)/10
  if(kotlin.math.abs(x.length-y.length)>limit||limit==0)return false
  // Bounded edit distance. Large dissimilar input exits without quadratic allocation.
  if(maxOf(x.length,y.length)>4000)return false
  val inf=limit+1
  var prev=IntArray(y.length+1){if(it<=limit)it else inf}
  var cur=IntArray(y.length+1){inf}
  for(i in 1..x.length){
   val lo=maxOf(1,i-limit);val hi=minOf(y.length,i+limit)
   cur[0]=if(i<=limit)i else inf
   if(lo>1)cur[lo-1]=inf
   if(hi<y.length)cur[hi+1]=inf
   var best=cur[0]
   for(j in lo..hi){
    cur[j]=minOf(prev[j]+1,cur[j-1]+1,prev[j-1]+if(x[i-1]==y[j-1])0 else 1)
    best=minOf(best,cur[j])
   }
   if(best>limit)return false
   val tmp=prev;prev=cur;cur=tmp
  }
  return prev[y.length]<=limit
 }
}
