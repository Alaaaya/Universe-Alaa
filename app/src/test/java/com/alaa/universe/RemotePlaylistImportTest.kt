package com.alaa.universe

import android.app.AlertDialog
import android.os.Looper
import com.alaa.universe.panel.PanelClient
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.Executor
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],qualifiers="w1920dp-h1080dp-land-television-mdpi")
class RemotePlaylistImportTest {
    @Test fun completedRemoteAssignmentClosesManualPromptAndLoadsWithoutClick() {
        val activity=Robolectric.buildActivity(HomeActivity::class.java).create()
        val screen=activity.get().screen
        val ui=screen.provider
        val loop=shadowOf(Looper.getMainLooper())
        val immediate=Executor{it.run()}
        val loads=ArrayDeque<Runnable>()
        val repo=ProviderRepository(CredentialVault(screen.context,{SecretKeySpec(ByteArray(16),"AES")},"remote-fixture")) {
            "#EXTM3U\n#EXTINF:-1 group-title=\"Live\",Fixture channel\nhttps://playlist.example/live.ts\n"
        }
        val store=object:PanelClient.Store {
            var payload:String?=null
            override fun read()=payload
            override fun write(value:String){payload=value}
        }
        var clock=1_000_000L
        var submitted=false
        var link="https://playlist.example/list.m3u"
        var configRequests=0
        val transport=PanelClient.Transport{fn,req->
            if(fn=="register_device_v2") JSONObject().put("status","registered")
            else {
                configRequests++
                if(!submitted) JSONObject().put("status","pending")
                else JSONObject().put("status","active").put("device_code",req.getString("p_device_code"))
                    .put("app_type","universe").put("playlists",JSONArray().put(JSONObject()
                        .put("id","p1").put("type","m3u").put("name","Sent from website").put("url",link)))
            }
        }
        fun field(name:String)=ProviderUi::class.java.getDeclaredField(name).apply{isAccessible=true}
        val callback=ProviderUi::class.java.getDeclaredMethod("handlePanelChange",ProviderSnapshot::class.java,String::class.java).apply{isAccessible=true}
        val panel=PanelIntegration(store,transport,repo,Executor{loads.addLast(it)},immediate,
            {clock},{clock},{value,status->callback.invoke(ui,value,status)},{},network=immediate)
        field("panel\$delegate").set(ui,lazyOf(panel))
        field("panelRepository").set(ui,repo)
        field("foreground").set(ui,true)
        try {
            screen.home();ui.loginDialog()
            val dialog=field("playlistDialog").get(ui) as AlertDialog
            assertTrue(dialog.isShowing)
            assertTrue(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled)
            panel.open(5_000)
            assertTrue(dialog.isShowing);assertTrue(loads.isEmpty());assertNull(ui.snapshot)
            // A form draft is not an active assignment; polling still does not import it.
            clock+=5_000;panel.open(5_000)
            assertTrue(dialog.isShowing);assertTrue(loads.isEmpty());assertEquals(2,configRequests)
            submitted=true
            clock+=4_999;panel.open(5_000)
            assertEquals(2,configRequests);assertTrue(loads.isEmpty())
            clock++;panel.open(5_000);loop.idle()
            assertFalse(dialog.isShowing);assertEquals(1,loads.size)
            assertTrue(panel.isLoading());assertNotNull(field("panelProgressView").get(ui))
            loads.removeFirst().run();loop.idle()
            assertEquals("Fixture channel",ui.snapshot?.entries?.single()?.name)
            assertFalse(panel.isLoading());assertNull(field("panelProgressView").get(ui))
            ui.loginDialog();val manual=field("playlistDialog").get(ui) as AlertDialog
            clock+=5_000;panel.open(5_000)
            assertTrue(manual.isShowing);assertTrue(loads.isEmpty())
            // Even an active response must validate before starting a provider import.
            link="not-a-url";clock+=5_000;panel.open(5_000)
            assertTrue(manual.isShowing);assertTrue(loads.isEmpty());assertFalse(panel.ownsProvider)
        } finally { ui.close();activity.destroy() }
    }
}
