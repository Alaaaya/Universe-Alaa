package com.alaa.universe;
import org.junit.Test;
import org.junit.runner.RunWith;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.alaa.universe.panel.*;
import org.json.*;
import android.os.Bundle;
import static org.junit.Assert.*;
@RunWith(AndroidJUnit4.class)
public class StableDeviceReinstallTest {
 @Test public void liveIdentityAndPlaylist() throws Exception {
  android.app.Instrumentation ins=InstrumentationRegistry.getInstrumentation();
  android.content.Context ctx=ins.getTargetContext();
  boolean active="active".equals(InstrumentationRegistry.getArguments().getString("phase"));
  JSONObject[] config={null};String[] status={""};
  PanelClient client=new PanelClient(new KeystorePanelStore(ctx),new HttpsPanelTransport(),System::currentTimeMillis,new java.security.SecureRandom(),new PanelClient.Listener(){public void onConfig(JSONObject c){config[0]=c;}public void onStopped(String s){status[0]=s;}});
  String code=client.displayCode();client.open();
  try(java.io.FileWriter f=new java.io.FileWriter(new java.io.File(ctx.getFilesDir(),"stable-test-token"))){f.write(new KeystorePanelStore(ctx).stableIdentity().token);}
  assertTrue(code.matches("[A-F0-9]{12}"));
  if(active){assertNotNull("Live panel playlist should restore on fresh install",config[0]);assertTrue(config[0].getJSONArray("playlists").length()>0);} else assertEquals("pending",status[0]);
  Bundle b=new Bundle();b.putString("deviceCode",code);b.putBoolean("playlistRestored",config[0]!=null);ins.sendStatus(0,b);
  try(java.io.FileWriter f=new java.io.FileWriter(new java.io.File(ctx.getExternalFilesDir(null),"stable-proof.json"))){f.write(new JSONObject().put("code",code).put("playlistRestored",config[0]!=null).toString());}
  if(active){
   android.content.Intent intent=new android.content.Intent(ctx,HomeActivity.class).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
   HomeActivity nativeActivity=(HomeActivity)ins.startActivitySync(intent);
   ins.runOnMainSync(()->nativeActivity.getUpdater().close());
   java.lang.reflect.Method showing=ZeroTapActivationTest.class.getDeclaredMethod("showing",String.class);showing.setAccessible(true);
   boolean visible=false;long end=System.nanoTime()+60_000_000_000L;
   while(System.nanoTime()<end && !visible){ins.waitForIdleSync();visible=(Boolean)showing.invoke(null,"Stable reinstall fixture");if(!visible)Thread.sleep(500);}
   assertTrue("Real app must automatically load channel item after reinstall without taps",visible);
   android.graphics.Bitmap image=ins.getUiAutomation().takeScreenshot();
   try(java.io.FileOutputStream f=new java.io.FileOutputStream(new java.io.File(ctx.getExternalFilesDir(null),"stable-active.png"))){image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,f);}
  }
 }
}
