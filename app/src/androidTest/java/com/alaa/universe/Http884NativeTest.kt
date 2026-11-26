package com.alaa.universe

import android.content.Intent
import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Local deterministic native transport, encrypted persistence and actual app playback proof. */
@RunWith(AndroidJUnit4::class)
class Http884NativeTest {
    @Test fun identityUsesAndroidId() {
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val actual=com.alaa.universe.panel.KeystorePanelStore(ctx).stableIdentity()
        val source=android.provider.Settings.Secure.getString(ctx.contentResolver,android.provider.Settings.Secure.ANDROID_ID)
        val expected=com.alaa.universe.panel.StablePanelIdentity.fromAndroidId(source)
        assertEquals(expected.code,actual.code)
        assertEquals(expected.token,actual.token)
        val phase=InstrumentationRegistry.getArguments().getString("phase") ?: "before"
        File(ctx.getExternalFilesDir(null),"identity-$phase.json").writeText(JSONObject().put("code",actual.code).put("derivedFromAndroidId",true).toString())
    }

    @Test fun automaticFallbackPersistsAndPlays() {
        val ins = InstrumentationRegistry.getInstrumentation()
        val ctx = ins.targetContext
        val cachedPhase = InstrumentationRegistry.getArguments().getString("phase") == "cached"
        val repository = ProviderRepository(ctx)
        val base = "http://127.0.0.1:19437"
        val snap = if (cachedPhase) repository.cached()!! else repository.connect(ProviderLogin(
            name = "Native HTTP884 fixture", server = "", m3uUrl = "$base/get.php?username=fixture&password=native884&type=m3u_plus&output=ts", allowHttp = true))
        assertEquals(1, snap.entries.size)
        val entry = snap.entries.single()
        assertEquals("HTTP884 native channel", entry.name)
        val resolved = ProviderRepository(ctx).login()!!
        assertEquals("Fallback must persist Xtream mode, not rejected M3U", "", resolved.m3uUrl)
        assertEquals(base, resolved.server)
        assertEquals("fixture", resolved.username)
        assertEquals("native884", resolved.password)
        assertEquals("$base/live/fixture/native884/884.ts", ProviderRepository(ctx).streamUrl(entry))
        val activity = ins.startActivitySync(Intent(ctx, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as HomeActivity
        val ui = activity.screen.provider
        fun await(message:String, condition:()->Boolean) {
            val end=System.nanoTime()+60_000_000_000L
            while(System.nanoTime()<end) { ins.waitForIdleSync(); if(condition()) return; Thread.sleep(250) }
            fail(message)
        }
        await("Actual app must restore catalogue") { var ok=false; ins.runOnMainSync { ok=ui.snapshot?.entries?.any{it.name==entry.name}==true }; ok }
        ins.runOnMainSync { ui.browse("live") }
        fun find(v:View):View? {
            if(v is TextView && v.isShown && v.text.toString()==entry.name) return v
            if(v is ViewGroup) for(i in 0 until v.childCount) find(v.getChildAt(i))?.let{return it}
            return null
        }
        var clicked=false
        await("Real channel row must be visible and clickable") {
            ins.runOnMainSync {
                var v=find(activity.window.decorView)
                while(v!=null && !v.isClickable) v=v.parent as? View
                if(v!=null) clicked=v.performClick()
            }; clicked
        }
        await("Actual app ExoPlayer must render and advance playback") {
            var playing=false
            ins.runOnMainSync { val p=ui.playback.player; playing=p?.isPlaying==true && p.currentPosition>1000 && p.videoSize.width>0 }
            playing
        }
        val phase=if(cachedPhase) "cached" else "fallback"
        val proof=JSONObject().put("automatic884Fallback",!cachedPhase).put("resolvedLoginPersisted",true)
            .put("realChannelClicked",clicked).put("nativeVideoPlaying",true).put("phase",phase)
        ins.runOnMainSync { proof.put("positionMs",ui.playback.player!!.currentPosition).put("videoWidth",ui.playback.player!!.videoSize.width) }
        File(ctx.getExternalFilesDir(null),"http884-$phase.json").writeText(proof.toString(2))
        File(ctx.getExternalFilesDir(null),"http884-$phase.png").outputStream().use { ins.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG,100,it) }
        ins.runOnMainSync { ui.playback.stop(); activity.finish() }
    }
}
