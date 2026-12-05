package com.alaa.universe

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.robolectric.RuntimeEnvironment
import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class ThemePickerTest {
    private val context get()=RuntimeEnvironment.getApplication()
    private val prefs get()=context.getSharedPreferences("appearance",0)
    private val legacyClassic=listOf("Royal Blue","Sunset Prayer","هارك · Noir et Or","أطلس · Atlas","Graphite · غرافيت","Aurora · شفق")
    private val legacyAtlas=listOf("أزرق ملكي","صلاة الغروب","هارك · Noir et Or","أطلس · Atlas","Graphite · غرافيت","Aurora · شفق")
    private val classic=legacyClassic+CineThemes.names()
    private val atlas=legacyAtlas
    private fun views(v:View):List<View> = listOf(v)+if(v is ViewGroup)(0 until v.childCount).flatMap{views(v.getChildAt(it))}else emptyList()
    private fun rows(s:UniverseScreen)=views(s).filterIsInstance<TextView>().filter{it.isClickable&&it.text.toString()!="Check for updates"}.filter{it.text.isNotEmpty()}

    @Test fun removedPersistedThemesMigrateOnceAndKeepOtherPreferences() {
        for(old in listOf("red","gold","blue")){
            prefs.edit().clear().putString("theme",old).putString("home","classic").putString("unrelated","kept").commit()
            val s=UniverseScreen(context)
            assertEquals("harak",s.theme)
            assertEquals("harak",prefs.getString("theme",null))
            assertEquals("classic",s.homeTheme)
            assertEquals("kept",prefs.getString("unrelated",null))
            assertEquals("harak",UniverseScreen(context).theme)
        }
    }
    @Test fun retainedAppearancesKeepStoredSelectionAndHomeMode() {
        for(theme in listOf("royal","harak",Atlas.ID,"graphite","aurora")+CineThemes.ALL.map{it.id}){
            for(home in listOf("classic","prayer")){
                prefs.edit().clear().putString("theme",theme).putString("home",home).commit()
                val before=prefs.all
                val s=UniverseScreen(context)
                assertEquals(theme,s.theme);assertEquals(home,s.homeTheme)
                assertEquals(before,prefs.all)
            }
        }
        prefs.edit().clear().commit()
        assertEquals("harak",UniverseScreen(context).theme)
    }
    @Test fun modernGridLinksFocusWithVisualDirection(){
        for(mode in listOf("graphite","aurora"))for(rtl in listOf(false,true)){
            prefs.edit().clear().putString("theme",mode).commit()
            val s=UniverseScreen(context).apply{arabic=rtl;home()}
            val first=s.findViewWithTag<View>("modern-home-0")
            val next=s.findViewWithTag<View>("modern-home-1")
            val below=s.findViewWithTag<View>("modern-home-3")
            assertEquals(next.id,if(rtl)first.nextFocusLeftId else first.nextFocusRightId)
            assertEquals(below.id,first.nextFocusDownId)
            assertEquals(first.id,below.nextFocusUpId)
        }
    }
    @Test fun exactPickerSetsAndRetainedSelectionsFromEveryPicker() {
        for(source in listOf("royal","harak",Atlas.ID,"graphite","aurora")){
            // Atlas picker intentionally offers only the six legacy appearances;
            // other pickers offer the six legacy plus all 14 cine styles (20 total).
            for(i in (if(source==Atlas.ID)atlas else classic).indices){
                prefs.edit().clear().putString("theme",source).putString("home","classic").commit()
                val s=UniverseScreen(context)
                s.openThemes()
                val options=rows(s).filter{it.text.toString() in if(source==Atlas.ID)atlas else classic}
                assertEquals(if(source==Atlas.ID)atlas else classic,options.map{it.text.toString()})
                assertFalse(views(s).filterIsInstance<TextView>().any{it.text.toString() in listOf("Red","Gold","Blue","أحمر","ذهبي","أزرق")})
                assertTrue(options[i].performClick())
                assertEquals(if(i==1)source else (listOf("royal","","harak",Atlas.ID,"graphite","aurora")+CineThemes.ALL.map{it.id})[i],s.theme)
                assertEquals(if(i==1)"prayer" else "classic",s.homeTheme)
                val restored=UniverseScreen(context)
                assertEquals(s.theme,restored.theme);assertEquals(s.homeTheme,restored.homeTheme)
            }
        }
    }
}
