package com.alaa.universe;
import org.junit.Test;
import org.junit.runner.RunWith;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import static org.junit.Assert.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;
import com.alaa.universe.panel.PanelClient;
/** Test-only: real PanelIntegration + real HomeActivity UI, fake transport pending -> active; no taps. */
@RunWith(AndroidJUnit4.class)
public class ZeroTapActivationTest {
 private static void collect(View v,List<View> out){out.add(v);if(v instanceof ViewGroup)for(int i=0;i<((ViewGroup)v).getChildCount();i++)collect(((ViewGroup)v).getChildAt(i),out);}
 private static List<View> roots() throws Exception {
  Class<?> cl=Class.forName("android.view.WindowManagerGlobal");
  Object wm=cl.getMethod("getInstance").invoke(null);
  java.lang.reflect.Field f=cl.getDeclaredField("mViews");f.setAccessible(true);
  return new ArrayList<>((ArrayList<View>)f.get(wm));
 }
 private static void frames(int n){
  android.app.Instrumentation ins=InstrumentationRegistry.getInstrumentation();
  for(int i=0;i<n;i++){final CountDownLatch l=new CountDownLatch(1);ins.runOnMainSync(()->android.view.Choreographer.getInstance().postFrameCallback(x->l.countDown()));try{l.await(2,TimeUnit.SECONDS);}catch(Exception e){}}
  ins.waitForIdleSync();
 }
 private static void shot(String name){
  try{
   android.app.Instrumentation ins=InstrumentationRegistry.getInstrumentation();
   android.graphics.Bitmap b=ins.getUiAutomation().takeScreenshot();
   android.util.DisplayMetrics m=ins.getTargetContext().getResources().getDisplayMetrics();
   String f=name+"-"+m.widthPixels+"x"+m.heightPixels+"-"+java.util.Locale.getDefault().getLanguage()+".png";
   try(java.io.FileOutputStream o=new java.io.FileOutputStream(new java.io.File(ins.getTargetContext().getExternalFilesDir(null),f))){b.compress(android.graphics.Bitmap.CompressFormat.PNG,100,o);}
  }catch(Throwable e){android.util.Log.w("ZeroTap","shot failed "+e);}
 }
 private static boolean dialogUp() throws Exception {final boolean[] r={false};InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{try{for(View root:roots()){List<View> n=new ArrayList<>();collect(root,n);for(View v:n)if(v instanceof EditText&&v.isShown())r[0]=true;}}catch(Exception e){throw new RuntimeException(e);}});return r[0];}
 private static boolean showing(String text) throws Exception {
  final boolean[] r={false};
  InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{try{for(View root:roots()){List<View> n=new ArrayList<>();collect(root,n);for(View v:n)if(v instanceof TextView&&v.isShown()&&v.isAttachedToWindow()&&v.getWidth()>0&&v.getHeight()>0&&((TextView)v).getText().toString().contains(text)){android.graphics.Rect g=new android.graphics.Rect();if(v.getGlobalVisibleRect(g)&&g.width()>0&&g.height()>0&&v.getRootView().isAttachedToWindow())r[0]=true;}}}catch(Exception e){throw new RuntimeException(e);}});
  return r[0];
 }
 @Test public void pendingToActiveDismissesDialogAndOpensChannelsWithoutTaps() throws Throwable {
  android.app.Instrumentation ins=InstrumentationRegistry.getInstrumentation();
  android.content.Intent i=new android.content.Intent(ins.getTargetContext(),HomeActivity.class);
  i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
  HomeActivity a=(HomeActivity)ins.startActivitySync(i);
  ins.runOnMainSync(()->a.getUpdater().close());
  final ProviderUi ui=a.getScreen().getProvider();
  final int[] polls={0};
  final String[] code={null};final int[] regCalls={0};final Set<String> codes=new HashSet<>();
  PanelClient.Transport transport=(fn,req)->{
   if(fn.equals("register_device_v2")){regCalls[0]++;codes.add(req.optString("p_device_code"));return new JSONObject().put("status","registered");}
   if(false)return new JSONObject().put("status","registered");
   code[0]=req.getString("p_device_code");codes.add(code[0]);
   if(++polls[0]<3)return new JSONObject().put("status","pending");
   return new JSONObject().put("status","active").put("device_code",code[0]).put("app_type","universe").put("expires_at",JSONObject.NULL)
    .put("playlists",new JSONArray().put(new JSONObject().put("id","zt").put("name","ZeroTap").put("type","m3u").put("url","http://127.0.0.1:18639/playlist.m3u")));
  };
  final String[] mem={null};
  PanelClient.Store store=new PanelClient.Store(){public String read(){return mem[0];}public void write(String s){mem[0]=s;}};
  java.lang.reflect.Field rf=ProviderUi.class.getDeclaredField("panelRepository");rf.setAccessible(true);
  ProviderRepository repo=(ProviderRepository)rf.get(ui);
  java.lang.reflect.Method hm=ProviderUi.class.getDeclaredMethod("handlePanelChange",ProviderSnapshot.class,String.class);hm.setAccessible(true);
  android.os.Handler main=new android.os.Handler(android.os.Looper.getMainLooper());
  ExecutorService worker=Executors.newSingleThreadExecutor();
  kotlin.jvm.functions.Function2<ProviderSnapshot,String,kotlin.Unit> changed=(v,x)->{try{hm.invoke(ui,v,x);}catch(Exception e){throw new RuntimeException(e);}return kotlin.Unit.INSTANCE;};
  PanelIntegration panel=new PanelIntegration(store,transport,repo,worker,main::post,()->System.currentTimeMillis(),()->android.os.SystemClock.elapsedRealtime(),changed,()->kotlin.Unit.INSTANCE,worker);
  java.lang.reflect.Field df=ProviderUi.class.getDeclaredField("panel$delegate");df.setAccessible(true);
  ins.waitForIdleSync();Thread.sleep(1500);ins.waitForIdleSync();
  ins.runOnMainSync(()->{try{df.set(ui,kotlin.LazyKt.lazyOf(panel));}catch(Exception e){throw new RuntimeException(e);}});
  boolean up=false;
  for(int tries=0;tries<6&&!up;tries++){
   ins.runOnMainSync(()->ui.loginDialog());
   for(int k=0;k<10&&!up;k++){ins.waitForIdleSync();Thread.sleep(300);up=dialogUp();}
  }
  assertTrue("dialog should be visible first",up);
  shot("zerotap-pending");
  long until=System.nanoTime()+60_000_000_000L;
  boolean gone=false;
  while(System.nanoTime()<until){
   worker.execute(()->panel.open(5_000L));
   ins.waitForIdleSync();Thread.sleep(1000);
   if(polls[0]>=3&&!dialogUp()){gone=true;break;}
  }
  assertTrue("dialog auto-dismissed after activation with zero taps (polls="+polls[0]+")",gone);
  boolean item=false;long u2=System.nanoTime()+45_000_000_000L;
  while(System.nanoTime()<u2&&!item){item=showing("Native verification fixture");if(!item){ins.waitForIdleSync();Thread.sleep(500);}}
  if(item){frames(3);shot("zerotap-activated");}
  Bundle st=new Bundle();st.putInt("registerCalls",regCalls[0]);st.putInt("configCalls",polls[0]);st.putBoolean("sameDeviceCode",codes.size()==1);st.putBoolean("channelItemShown",item);ins.sendStatus(0,st);
  assertTrue("fixture playlist loaded: production lands on categories showing group 'Native fixture' (or channel) with no taps",item);
 }
}
