package com.alaa.universe

import android.content.Intent
import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ThemePickerNativeTest {
    private fun views(v:View):List<View> = listOf(v)+if(v is ViewGroup)(0 until v.childCount).flatMap{views(v.getChildAt(it))}else emptyList()
    @Test fun migrateRemovedThemeForRestart() {
        val ins=InstrumentationRegistry.getInstrumentation()
        val ctx=ins.targetContext
        val old=InstrumentationRegistry.getArguments().getString("previous")!!
        assertTrue(old in listOf("red","gold","blue"))
        assertTrue(ctx.getSharedPreferences("appearance",0).edit().clear()
            .putString("theme",old).putString("home","classic").commit())
        val a=ins.startActivitySync(Intent(ctx,HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as HomeActivity
        ins.runOnMainSync{
            assertEquals("harak",a.screen.theme)
            a.updater.close();a.screen.provider.close();a.finish()
        }
        ins.waitForIdleSync()
    }
    @Test fun keepsMigratedThemeAfterProcessRestart() {
        val ins=InstrumentationRegistry.getInstrumentation()
        val ctx=ins.targetContext
        val old=InstrumentationRegistry.getArguments().getString("previous")!!
        // This invocation runs after force-stop, before another activity can migrate anything.
        assertEquals("harak",ctx.getSharedPreferences("appearance",0).getString("theme",null))
        ins.runOnMainSync{assertEquals("harak",UniverseScreen(ctx).theme)}
        File(ctx.getExternalFilesDir(null),"migration-restart-$old.json").writeText(
            JSONObject().put("previous",old).put("persistedAfterForceStop","harak").toString())
    }
    @Test fun pickerAndPersistedMigration() {
        val ins=InstrumentationRegistry.getInstrumentation()
        val ctx=ins.targetContext
        val prefs=ctx.getSharedPreferences("appearance",0)
        val evidence=JSONArray()
        val expected=listOf("Royal Blue","Sunset Prayer","هارك · Noir et Or","أطلس · Atlas")
        val atlas=listOf("أزرق ملكي","صلاة الغروب","هارك · Noir et Or","أطلس · Atlas")
        for(old in listOf("red","gold","blue","royal","harak",Atlas.ID)){
            assertTrue(prefs.edit().clear().putString("theme",old).putString("home","classic").commit())
            val a=ins.startActivitySync(Intent(ctx,HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as HomeActivity
            ins.runOnMainSync {
                a.updater.close()
                // Startup can finish its update request before close; dismiss that real modal.
                val wmClass=Class.forName("android.view.WindowManagerGlobal")
                val wm=wmClass.getMethod("getInstance").invoke(null)
                val roots=wmClass.getDeclaredField("mViews").apply{isAccessible=true}.get(wm) as List<*>
                roots.filterIsInstance<View>().toList().flatMap{views(it)}.filterIsInstance<TextView>()
                    .filter{it.text.toString()=="Later"}.forEach{assertTrue(it.performClick())}
                a.screen.provider.close()
                a.screen.provider.testMode=true
                val target=if(old in listOf("red","gold","blue"))"harak" else old
                assertEquals(target,a.screen.theme)
                assertEquals(target,prefs.getString("theme",null))
                assertEquals(target,UniverseScreen(a).theme)
                a.screen.openThemes()
            }
            ins.waitForIdleSync()
            val labels=mutableListOf<String>()
            ins.runOnMainSync {
                val texts=views(a.screen).filterIsInstance<TextView>()
                val allowed=if(old==Atlas.ID)atlas else expected
                labels.addAll(texts.filter{it.isClickable&&it.text.toString() in allowed}.map{it.text.toString()})
                assertEquals(allowed,labels)
                assertFalse(texts.any{it.text.toString() in listOf("Red","Gold","Blue","أحمر","ذهبي","أزرق")})
                for(row in texts.filter{it.isClickable&&it.text.toString() in allowed}){
                    val bounds=android.graphics.Rect()
                    assertTrue("Picker row must be fully visible",row.getGlobalVisibleRect(bounds))
                    assertEquals(row.height,bounds.height())
                }
            }
            ins.uiAutomation.waitForIdle(300,5000)
            ins.runOnMainSync{assertEquals("themes",a.screen.page)}
            val b=ins.uiAutomation.takeScreenshot()
            File(ctx.getExternalFilesDir(null),"theme-picker-$old.png").outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)}
            evidence.put(JSONObject().put("previous",old).put("persisted",prefs.getString("theme",null)).put("picker",JSONArray(labels)))
            // Verify every retained choice uses its original theme/home combination.
            for(i in expected.indices){
                ins.runOnMainSync {
                    a.screen.theme=if(old==Atlas.ID)Atlas.ID else "harak"
                    a.screen.homeTheme="classic"
                    a.screen.openThemes()
                    val allowed=if(old==Atlas.ID)atlas else expected
                    val row=views(a.screen).filterIsInstance<TextView>().single{it.isClickable&&it.text.toString()==allowed[i]}
                    assertTrue(row.performClick())
                    assertEquals(if(i==1)(if(old==Atlas.ID)Atlas.ID else "harak") else listOf("royal","","harak",Atlas.ID)[i],a.screen.theme)
                    assertEquals(if(i==1)"prayer" else "classic",a.screen.homeTheme)
                    val restored=UniverseScreen(a)
                    assertEquals(a.screen.theme,restored.theme);assertEquals(a.screen.homeTheme,restored.homeTheme)
                }
            }
            ins.runOnMainSync{a.finish()}
            ins.waitForIdleSync()
        }
        File(ctx.getExternalFilesDir(null),"theme-picker-native.json").writeText(JSONObject().put("cases",evidence).put("retainedSelectionChecks",24).toString(2))
    }
}
