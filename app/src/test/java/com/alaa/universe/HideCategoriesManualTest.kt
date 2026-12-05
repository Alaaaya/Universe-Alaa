package com.alaa.universe

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],qualifiers="w1920dp-h1080dp-land-television-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HideCategoriesManualTest {
    private val login=ProviderLogin("Fixture","https://provider.invalid","u","p")
    private fun vault(name:String="hide-manual")=CredentialVault(org.robolectric.RuntimeEnvironment.getApplication(),{SecretKeySpec(ByteArray(16){9},"AES")},name)
    private fun response(url:String):String=when {
        url.contains("categories") -> """[{"category_id":"1","category_name":"Visible"},{"category_id":"2","category_name":"To Hide"}]"""
        url.contains("action=") -> """[{"stream_id":"10","category_id":"1","name":"Keep Live"},{"stream_id":"20","category_id":"2","name":"Hidden Live"}]"""
        else -> """{"user_info":{"auth":1,"status":"Active"}}"""
    }
    private fun setField(p:Any,n:String,v:Any){p.javaClass.getDeclaredField(n).apply{isAccessible=true}.set(p,v)}
    private fun getField(p:Any,n:String):Any?{val f=p.javaClass.getDeclaredField(n).apply{isAccessible=true};return f.get(p)}
    private fun all(v:View):List<View> = listOf(v)+if(v is ViewGroup)(0 until v.childCount).flatMap{all(v.getChildAt(it))} else emptyList()
    private fun shot(v:View,path:String){
        v.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY))
        v.layout(0,0,1920,1080)
        val b=Bitmap.createBitmap(1920,1080,Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        File(path).parentFile?.mkdirs()
        File(path).outputStream().use{assertTrue(path,b.compress(Bitmap.CompressFormat.PNG,100,it))}
        b.recycle()
    }

    @Test fun hidePersistsAndExcludesAndUnhideRestores() {
        val v=vault().also{it.clear()}
        val repo=ProviderRepository(v,::response)
        val snap=repo.connect(login)
        assertEquals(2, snap.entries.size)
        // snapshot categories for live: 1 and 2
        assertTrue(repo.hideCategory("live","2","To Hide"))
        // idempotent
        assertFalse(repo.hideCategory("live","2","To Hide"))
        // builtin never hides
        assertFalse(repo.hideCategory("live","","All"))
        assertFalse(repo.hideCategory("live","favorites","Fav"))
        assertTrue(repo.isHiddenCategory("live","2"))
        assertFalse(repo.isHiddenCategory("live","1"))
        // excludes from cached + isVisible
        val hiddenEntry=MediaEntry("20","Hidden Live","2","live",categoryIds=setOf("2"))
        val visibleEntry=MediaEntry("10","Keep Live","1","live",categoryIds=setOf("1"))
        assertFalse(repo.isVisible(hiddenEntry))
        assertTrue(repo.isVisible(visibleEntry))
        assertTrue(repo.cached()!!.entries.none{it.id=="20"})
        // BrowseIndex visibility respects hide
        val vis=repo.visibility()
        assertFalse(vis.allows(hiddenEntry))
        assertTrue(vis.allows(visibleEntry))
        assertFalse(vis.allowsCategory("live","2"))
        assertTrue(vis.allowsCategory("live","1"))
        // persists across restart (new repo same vault)
        val reopened=ProviderRepository(v)
        assertTrue(reopened.isHiddenCategory("live","2"))
        assertTrue(reopened.cached()!!.entries.none{it.id=="20"})
        // Settings snapshot
        val settings=reopened.hiddenCategoriesForSettings()
        assertEquals(setOf("2" to "To Hide"), settings["live"]!!.toSet())
        // unhide restores category metadata via refresh (entries on open)
        assertTrue(reopened.unhideCategory("live","2"))
        assertFalse(reopened.isHiddenCategory("live","2"))
        reopened.refreshCategories()
        assertTrue(reopened.cached()!!.categories.any{it.kind=="live"&&it.id=="2"})
        reopened.loadCategory("live","2")
        assertTrue(reopened.cached()!!.entries.any{it.id=="20"})
        println("hide/unhide persisted OK")
    }

    @Test fun hideSkipsFetchingFasterLoading() {
        val v=vault("hide-fast").also{it.clear()}
        val urls=mutableListOf<String>()
        val repo=ProviderRepository(v){url->urls.add(url);response(url)}
        assertTrue(repo.hideCategory("live","2","To Hide"))
        urls.clear()
        val snap=repo.connect(login)
        // hidden category_id=2 must not be fetched
        assertFalse(urls.any{it.contains("category_id=2")})
        assertFalse(snap.categories.any{it.id=="2"})
        println("no fetch for hidden: urls=${urls.size}")
    }

    private fun uiSnapshot(): ProviderSnapshot = ProviderSnapshot("Fixture", null,
        listOf(
            MediaEntry("10","Keep Live","1","live",categoryIds=setOf("1")),
            MediaEntry("20","Hidden Live","2","live",categoryIds=setOf("2")),
            MediaEntry("30","Movie Keep","1","movie",categoryIds=setOf("1")),
            MediaEntry("40","Movie Hidden","2","movie",categoryIds=setOf("2"))
        ),
        listOf(
            MediaCategory("1","Visible","live"),
            MediaCategory("2","To Hide","live"),
            MediaCategory("1","Visible","movie"),
            MediaCategory("2","To Hide","movie")
        ))

    @Test fun providerUiHidesCategoryRowAndSettingsListsIt() {
        val v=vault("hide-ui").also{it.clear()}
        val repo=ProviderRepository(v,::response)
        repo.connect(login)
        repo.hideCategory("live","2","To Hide")
        repo.hideCategory("movie","2","To Hide")
        val c=Robolectric.buildActivity(HomeActivity::class.java).create().start().resume().visible()
        val s=c.get().screen
        s.theme=Atlas.ID
        val p=s.provider
        p.testMode=true
        // Use the real repository for visibility (testMode now uses visibility)
        setField(p,"snapshot",uiSnapshot())
        p.browse("live")
        shadowOf(Looper.getMainLooper()).idle()
        // Hidden category row must be absent
        val hiddenRow = all(s).firstOrNull{ (it.tag as? String)=="atlas-category-2" }
        println("hidden atlas-category-2 present=${hiddenRow!=null}")
        assertNull("hidden category row must be absent", hiddenRow)
        val visibleRow = all(s).firstOrNull{ (it.tag as? String)=="atlas-category-1" }
        assertNotNull("visible category must be present", visibleRow)
        shot(s, "app/build/hide-category-row-absent.png")
        // Settings: open atlasSettings and verify hidden row exists
        s.openThemes()
        shadowOf(Looper.getMainLooper()).idle()
        val settingsRow = all(s).firstOrNull{ (it.tag as? String)=="atlas-hidden-categories" }
        assertNotNull("Settings hidden row must exist", settingsRow)
        println("settings hidden text=${(settingsRow as? android.widget.TextView)?.text}")
        shot(s, "app/build/settings-hidden.png")
        // Dialog: click hidden row opens الفئات المخفية dialog listing hidden
        settingsRow!!.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val dialogs = org.robolectric.Shadows.shadowOf(Robolectric.getBackgroundThreadScheduler()).queue
        // Latest alert dialog via shadows
        val latest = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
        println("dialog shown=${latest!=null}")
        assertNotNull("hidden dialog must show", latest)
        val msg = latest!!.listView?.adapter?.let{ a -> (0 until a.count).map{a.getItem(it).toString()} }
        println("dialog items=$msg")
        assertNotNull(msg)
        assertTrue(msg!!.any{it.contains("To Hide")})
        shot(latest.window!!.decorView, "app/build/hidden-dialog.png")
        latest.dismiss()
        println("UI hide OK")
    }

    @Test fun longPressMenuOffersMoveAndHide_forCategories() {
        val v=vault("hide-menu").also{it.clear()}
        val repo=ProviderRepository(v,::response)
        repo.connect(login)
        val c=Robolectric.buildActivity(HomeActivity::class.java).create().start().resume().visible()
        val s=c.get().screen
        s.theme=Atlas.ID
        val p=s.provider
        p.testMode=true
        setField(p,"snapshot",uiSnapshot())
        p.browse("live")
        shadowOf(Looper.getMainLooper()).idle()
        val row = all(s).firstOrNull{ (it.tag as? String)=="atlas-category-1" }
        assertNotNull(row)
        row!!.performLongClick()
        shadowOf(Looper.getMainLooper()).idle()
        val dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull("long-press menu must show", dialog)
        val items = (0 until dialog!!.listView!!.adapter.count).map{ dialog.listView!!.adapter.getItem(it).toString() }
        println("long-press items=$items")
        assertTrue(items.contains("نقل"))
        assertTrue(items.contains("إخفاء"))
        shot(dialog.window!!.decorView, "app/build/longpress-menu.png")
        // Pick Hide (index 1)
        dialog.listView!!.performItemClick(dialog.listView, 1, 1)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(repo.isHiddenCategory("live","1"))
        dialog.dismiss()
        println("menu hide OK")
    }

    @Test fun moveOrderPersists() {
        val prefs = org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences("media-order-v1",0)
        prefs.edit().clear().commit()
        val scope=listOf("manual","acct","live","categories","")
        val order=MediaOrder(prefs)
        order.save(scope,listOf("c","b","a"))
        val reopened=MediaOrder(prefs)
        assertEquals(listOf("c","b","a"), reopened.ids(scope,listOf("a","b","c")))
        println("move persists")
    }
}
