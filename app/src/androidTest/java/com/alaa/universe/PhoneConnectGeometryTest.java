package com.alaa.universe;
import org.junit.Test;
import org.junit.runner.RunWith;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import static org.junit.Assert.*;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.view.*;
import android.widget.*;
import java.util.*;
@RunWith(AndroidJUnit4.class)
public class PhoneConnectGeometryTest {
 private android.app.Instrumentation ins(){return InstrumentationRegistry.getInstrumentation();}
 private void collect(View v,List<View> out){out.add(v);if(v instanceof ViewGroup)for(int i=0;i<((ViewGroup)v).getChildCount();i++)collect(((ViewGroup)v).getChildAt(i),out);}
 private View dialogRoot() throws Exception {
  final View[] r={null};
  ins().runOnMainSync(()->{try{
   Class<?> cl=Class.forName("android.view.WindowManagerGlobal");Object wm=cl.getMethod("getInstance").invoke(null);
   java.lang.reflect.Field f=cl.getDeclaredField("mViews");f.setAccessible(true);
   for(View root:(ArrayList<View>)f.get(wm)){List<View> n=new ArrayList<>();collect(root,n);for(View x:n)if(x instanceof Button&&(((Button)x).getText().toString().contains("M3U")))r[0]=root;}
  }catch(Exception e){throw new RuntimeException(e);}});
  return r[0];
 }
 private void shot(String name){
  ins().waitForIdleSync();
  Bitmap b=ins().getUiAutomation().takeScreenshot();
  try(java.io.FileOutputStream o=new java.io.FileOutputStream(new java.io.File(ins().getTargetContext().getExternalFilesDir(null),name+".png"))){b.compress(Bitmap.CompressFormat.PNG,100,o);}catch(Exception e){throw new RuntimeException(e);}
 }
 @Test public void compactCenteredCardWithFixedFooterAndVisibleFields() throws Exception {
  android.content.Intent i=new android.content.Intent(ins().getTargetContext(),HomeActivity.class);i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
  HomeActivity a=(HomeActivity)ins().startActivitySync(i);
  ins().runOnMainSync(()->a.getUpdater().close());
  ins().waitForIdleSync();Thread.sleep(1500);ins().waitForIdleSync();
  View root=null;
  for(int tries=0;tries<6&&root==null;tries++){
   ins().runOnMainSync(()->a.getScreen().getProvider().loginDialog());
   for(int k=0;k<10&&root==null;k++){ins().waitForIdleSync();Thread.sleep(300);root=dialogRoot();}
  }
  assertNotNull("Connect dialog not found after retries",root);final View[] rootF={root};
  android.util.DisplayMetrics m=ins().getTargetContext().getResources().getDisplayMetrics();
  float d=m.density;
  android.graphics.Point rs=new android.graphics.Point();((android.view.WindowManager)ins().getTargetContext().getSystemService(android.content.Context.WINDOW_SERVICE)).getDefaultDisplay().getRealSize(rs);final int sw=rs.x,sh=rs.y;
  String tag=m.widthPixels+"x"+m.heightPixels;
  for(int pass=0;pass<2;pass++){
   final int p=pass;
   if(p==1){ins().runOnMainSync(()->{List<View> n=new ArrayList<>();collect(rootF[0],n);for(View v:n)if(v instanceof Button&&((Button)v).getText().toString().contains("M3U"))v.performClick();});Thread.sleep(700);}
   ins().waitForIdleSync();Thread.sleep(500);
   List<View> n=new ArrayList<>();collect(root,n);
   Rect card=new Rect();root.getGlobalVisibleRect(card);{int[] o=new int[2];root.getLocationOnScreen(o);card.offsetTo(o[0],o[1]);}
   assertTrue("card narrower than 450dp",card.width()<=450*d+1);
   assertTrue("card not full height",card.height()<=sh-30*d);
   assertTrue("card centered",Math.abs((card.left+card.right)/2-sw/2)<=8*d);
   int found=0;
   for(View v:n){
    if(v instanceof Button&&v.getVisibility()==View.VISIBLE){
     String t=((Button)v).getText().toString();
     if(t.equals("Connect")||t.equals("Cancel")||t.equals("ربط")||t.equals("إلغاء")){Rect r=new Rect();assertTrue("footer button hidden",v.getGlobalVisibleRect(r));assertEquals("footer clipped h",v.getHeight(),r.height());assertEquals("footer clipped w",v.getWidth(),r.width());assertTrue(r.bottom<=m.heightPixels&&r.right<=m.widthPixels);found++;}
    }
    if(v instanceof EditText&&v.isShown()){Rect r=new Rect();v.getGlobalVisibleRect(r);if(r.height()>0)found+=100;}
   }
   assertEquals("2 footer buttons",2,found%100);
   assertTrue("source fields visible/reachable (>=1 per source)",found/100>=1);
   shot("connect-"+tag+"-"+(p==0?"xtream":"m3u"));
  }
 }
}
