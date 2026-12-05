package com.alaa.universe
import android.content.Context
import android.graphics.*
import android.view.View
class PrayerBackdrop(c:Context):View(c) {
 private val photoPaint=Paint(Paint.FILTER_BITMAP_FLAG)
 override fun onDraw(canvas:Canvas){
  val b=cached
  if(b!=null && !b.isRecycled) canvas.drawBitmap(b,null,Rect(0,0,width,height),photoPaint)
  else bakeOffMainThread()
 }
 private fun bakeOffMainThread(){
  if(!baking.compareAndSet(false,true)) return
  val res=resources
  Thread{
   try{ baked(res) } finally { baking.set(false); post{ invalidate() } }
  }.start()
 }
 companion object {
  @Volatile private var cached:Bitmap?=null
  private val baking=java.util.concurrent.atomic.AtomicBoolean(false)
  private fun baked(resources:android.content.res.Resources):Bitmap? {
   cached?.let{ if(!it.isRecycled) return it }
   synchronized(this){
    cached?.let{ if(!it.isRecycled) return it }
    val opts=BitmapFactory.Options().apply{inJustDecodeBounds=true}
    BitmapFactory.decodeResource(resources,R.drawable.prayer_scenery,opts)
    if(opts.outWidth<=0||opts.outHeight<=0) return null
    var sample=1
    while(opts.outWidth/(sample*2)>=960||opts.outHeight/(sample*2)>=540) sample*=2
    val dOpts=BitmapFactory.Options().apply{inPreferredConfig=Bitmap.Config.RGB_565;inSampleSize=sample}
    var bitmap=BitmapFactory.decodeResource(resources,R.drawable.prayer_scenery,dOpts)?:return null
    val scaled=if(bitmap.width!=960||bitmap.height!=540) Bitmap.createScaledBitmap(bitmap,960,540,true) else bitmap
    if(scaled!==bitmap) bitmap.recycle()
    val out:Bitmap
    try { out=Bitmap.createBitmap(960,540,Bitmap.Config.RGB_565) } catch(e:OutOfMemoryError){ scaled.recycle(); return null }
    val cv=Canvas(out)
    val saturation=ColorMatrix().apply{setSaturation(1.3f)}
    val contrast=ColorMatrix(floatArrayOf(1.12f,0f,0f,0f,-13f,0f,1.12f,0f,0f,-13f,0f,0f,1.12f,0f,-13f,0f,0f,0f,1f,0f))
    saturation.postConcat(contrast)
    val fp=Paint(Paint.FILTER_BITMAP_FLAG); fp.colorFilter=ColorMatrixColorFilter(saturation)
    cv.drawBitmap(scaled,0f,0f,fp)
    val p=Paint(Paint.ANTI_ALIAS_FLAG)
    p.shader=LinearGradient(0f,0f,0f,540f,intArrayOf(0x5500081a,0x00000000,0x88000616.toInt()),null,Shader.TileMode.CLAMP)
    cv.drawRect(0f,0f,960f,540f,p)
    p.shader=LinearGradient(0f,540f*.72f,0f,540f*.795f,intArrayOf(0x00000000,Color.BLACK),null,Shader.TileMode.CLAMP)
    cv.drawRect(0f,540f*.72f,960f,540f,p)
    scaled.recycle()
    cached=out
    return out
   }
  }
 }
}
class MosqueArt(c:Context):View(c){
 override fun onDraw(c:Canvas){
  c.save();c.scale(width/220f,height/140f)
  val p=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=0xffe8c88a.toInt()}
  // glow baked via gradient, no setShadowLayer
  p.shader=LinearGradient(0f,20f,0f,140f,intArrayOf(0xffffe8a9.toInt(),0xffb98c44.toInt(),0xffffd997.toInt()),null,Shader.TileMode.CLAMP)
  c.drawRect(51f,78f,171f,130f,p);c.drawArc(61f,35f,161f,115f,180f,180f,true,p)
  c.drawRect(106f,22f,111f,51f,p)
  for(x in listOf(25f,186f)){c.drawRect(x,49f,x+9,130f,p);c.drawOval(x-4,40f,x+13,53f,p);c.drawRect(x+3,16f,x+6,42f,p)}
  p.shader=null;p.clearShadowLayer();p.style=Paint.Style.STROKE;p.strokeWidth=1f;p.color=0xffffe2a1.toInt()
  for(y in listOf(80f,90f,101f,115f,128f))c.drawLine(48f,y,175f,y,p)
  c.drawCircle(109f,16f,6f,p)
  for(x in listOf(26f,188f)){c.drawCircle(x+3,11f,5f,p);c.drawLine(x-4,62f,x+14,62f,p);c.drawLine(x-4,88f,x+14,88f,p)}
  p.style=Paint.Style.FILL;p.color=0xff18243a.toInt()
  for(x in listOf(62f,78f,136f,153f))c.drawRoundRect(x,94f,x+9,111f,5f,5f,p)
  p.color=0xff18243a.toInt()
  c.drawRoundRect(97f,92f,124f,133f,13f,13f,p)
  c.restore()
 }
}

class PrayerSymbol(c:Context,val index:Int):View(c){
 override fun onDraw(c:Canvas){
  c.save();c.scale(width/64f,height/40f)
  val p=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=0xffffe6a5.toInt();style=Paint.Style.STROKE;strokeWidth=2.4f}
  if(index==4){c.drawArc(20f,3f,45f,31f,45f,285f,false,p);c.drawArc(26f,0f,47f,25f,70f,170f,false,p)}
  else{
   c.drawCircle(30f,20f,9f,p)
   for(i in 0..7){val a=i*Math.PI/4; c.drawLine(30f+14*kotlin.math.cos(a).toFloat(),20f+14*kotlin.math.sin(a).toFloat(),30f+18*kotlin.math.cos(a).toFloat(),20f+18*kotlin.math.sin(a).toFloat(),p)}
   if(index==0||index==3){p.color=0xffbcecff.toInt();c.drawLine(7f,27f,55f,27f,p);c.drawLine(15f,33f,49f,33f,p)}
   if(index==2){p.color=0xffd5ecff.toInt();p.style=Paint.Style.FILL;c.drawOval(24f,20f,59f,34f,p);c.drawCircle(37f,22f,9f,p)}
  };c.restore()
 }
}
class NeonRim(c:Context,val tint:Int):View(c){
 var active=false
 private var cache:Bitmap?=null; private var cw=-1; private var ch=-1; private var ct=0
 override fun onDraw(c:Canvas){if(!active)return
  val need = cache==null || cache!!.isRecycled || cw!=width || ch!=height || ct!=tint
  if(need){
   try{
    cache?.recycle()
    val b=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
    val cc=Canvas(b)
    val p=Paint(Paint.ANTI_ALIAS_FLAG).apply{style=Paint.Style.STROKE}
    for(i in 12 downTo 1){p.color=(tint and 0xffffff) or ((18-i)*3 shl 24);p.strokeWidth=i*2f;cc.drawRoundRect(17f,17f,width-17f,height-17f,27f,27f,p)}
    p.color=tint;p.strokeWidth=3f;cc.drawRoundRect(17f,17f,width-17f,height-17f,27f,27f,p)
    cache=b;cw=width;ch=height;ct=tint
   }catch(e:Exception){}
  }
  val b=cache
  if(b!=null && !b.isRecycled) c.drawBitmap(b,0f,0f,null)
 }
 override fun onDetachedFromWindow(){ cache?.recycle(); cache=null; super.onDetachedFromWindow() }
}

class GlassContour(c:Context,val tint:Int,val radius:Float=32f):View(c){
 private var cache:Bitmap?=null; private var cw=-1; private var ch=-1; private var ct=0
 override fun onDraw(c:Canvas){
  val need = cache==null || cache!!.isRecycled || cw!=width || ch!=height || ct!=tint
  if(need){
   try{
    cache?.recycle()
    val b=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
    val cc=Canvas(b)
    val p=Paint(Paint.ANTI_ALIAS_FLAG).apply{style=Paint.Style.STROKE}
    for(i in 12 downTo 1){p.color=(tint and 0xffffff) or ((16-i)*4 shl 24);p.strokeWidth=i*1.7f; cc.drawRoundRect(15f,15f,width-15f,height-15f,radius,radius,p)}
    p.color=tint;p.strokeWidth=2f;cc.drawRoundRect(15f,15f,width-15f,height-15f,radius,radius,p)
    p.color=0xaae5faff.toInt();p.strokeWidth=1f;cc.drawRoundRect(17f,17f,width-17f,height-17f,radius-2,radius-2,p)
    cache=b;cw=width;ch=height;ct=tint
   }catch(e:Exception){ if(cache!=null) c.drawBitmap(cache!!,0f,0f,null) else null }
  }
  val b=cache
  if(b!=null && !b.isRecycled) c.drawBitmap(b,0f,0f,null)
 }
 override fun onDetachedFromWindow(){ cache?.recycle(); cache=null; super.onDetachedFromWindow() }
}
