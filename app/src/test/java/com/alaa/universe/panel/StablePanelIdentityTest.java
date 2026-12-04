package com.alaa.universe.panel;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.json.JSONObject;
import java.security.SecureRandom;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class) @Config(sdk=28,manifest=Config.NONE)
public class StablePanelIdentityTest {
 static class Memory implements PanelClient.Store {
  String value; public String read(){return value;} public void write(String v){value=v;}
  public StablePanelIdentity stableIdentity() throws Exception{return StablePanelIdentity.fromAndroidId("ab019aef5678cdef");}
 }
 PanelClient client(Memory m,PanelClient.Transport t) {return new PanelClient(m,t,()->1000000L,new SecureRandom(),new PanelClient.Listener(){public void onConfig(JSONObject c){}public void onStopped(String s){}});}
 PanelClient.Transport absent=(f,r)->new JSONObject().put("status","not_found");
 @Test public void deterministicAcrossUninstallAndSeparateDomains() throws Exception {
  StablePanelIdentity a=StablePanelIdentity.fromAndroidId("ab019aef5678cdef"),b=StablePanelIdentity.fromAndroidId("AB019AEF5678CDEF");
  assertEquals(a.code,b.code);assertEquals(a.token,b.token);assertTrue(a.code.matches("[A-F0-9]{12}"));assertTrue(a.token.matches("[a-f0-9]{64}"));assertFalse(a.token.startsWith(a.code.toLowerCase()));
  assertEquals(client(new Memory(),absent).displayCode(),client(new Memory(),absent).displayCode());
  assertNotEquals(a.code,StablePanelIdentity.fromAndroidId("ab019aef5678cdea").code);
 }
 @Test public void preservesExistingCodeWithoutNetwork() throws Exception {
  Memory m=new Memory();m.value=new JSONObject().put("code","7A409B12A465").put("token",new String(new char[64]).replace('\0','a')).put("everActive",true).put("pendingProof",false).toString();
  assertEquals("7A409B12A465",client(m,(f,r)->{throw new AssertionError("No network during saved load");}).displayCode());
 }
 @Test public void legacyRecoveryKeepsCodeAndUsesAliasSecret() throws Exception {
  Memory m=new Memory();String code=client(m,(f,r)->new JSONObject().put("status","recovered").put("device_code","7A409B12A465").put("app_type","universe")).displayCode();
  assertEquals("7A409B12A465",code);assertEquals(m.stableIdentity().token,new JSONObject(m.value).getString("token"));assertTrue(new JSONObject(m.value).getBoolean("recoveryBound"));
 }
 @Test public void failedRecoveryNeverPersistsOrRegisters() throws Exception {
  Memory m=new Memory();int[] calls={0};PanelClient c=client(m,(f,r)->{assertEquals("recover_device_v1",f);calls[0]++;throw new java.io.IOException();});
  c.open();c.open();assertNull(m.value);assertEquals(1,calls[0]);
 }
 @Test public void malformedRecoveryDoesNotLeakAnInMemoryPairing() throws Exception {
  Memory m=new Memory();int[] calls={0};long[] now={1000000L};
  PanelClient c=new PanelClient(m,(f,r)->{assertEquals("recover_device_v1",f);calls[0]++;return new JSONObject().put("status","recovered").put("app_type","universe").put("device_code","invalid");},()->now[0],new SecureRandom(),new PanelClient.Listener(){public void onConfig(JSONObject value){fail();}public void onStopped(String reason){assertEquals("recovery_unavailable",reason);}});
  c.open(); assertNull(m.value);
  try { c.displayCode(); fail(); } catch(Exception expected) {}
  assertFalse(c.enforceLease());assertEquals(1,calls[0]);
  now[0]+=10000;c.open();assertEquals(2,calls[0]);assertNull(m.value);
 }
 @Test public void rejectsInvalidId() throws Exception {
  for(String id:new String[]{"0000000000000000","9774d56d682e549c","",null}) {try{StablePanelIdentity.fromAndroidId(id);fail();}catch(IllegalArgumentException expected){}}
 }
}
