package com.alaa.universe

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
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
class MoviesCategoryLoadTest {
    private val login=ProviderLogin("Fixture","https://provider.invalid","u","p")
    private fun vault(name:String="movies-cat")=CredentialVault(org.robolectric.RuntimeEnvironment.getApplication(),{SecretKeySpec(ByteArray(16){11},"AES")},name)
    private fun response(url:String):String=when {
        url.contains("get_vod_categories") -> """[{"category_id":"amazon","category_name":"AMAZON MOVIES"},{"category_id":"jf","category_name":"JAMES BOND"}]"""
        url.contains("get_live_categories") -> """[{"category_id":"1","category_name":"Live"}]"""
        url.contains("get_series_categories") -> """[{"category_id":"s1","category_name":"Series"}]"""
        url.contains("category_id=amazon") -> """[{"stream_id":"m1","category_id":"amazon","name":"Amazon One"},{"stream_id":"m2","category_id":"amazon","category_ids":["amazon","jf"],"name":"Amazon Two"}]"""
        url.contains("category_id=jf") -> """[{"stream_id":"m2","category_id":"amazon","category_ids":["amazon","jf"],"name":"Amazon Two"},{"stream_id":"m3","category_id":"jf","name":"Bond One"}]"""
        url.contains("category_id=1") -> """[{"stream_id":"l1","category_id":"1","name":"Live One"}]"""
        url.contains("category_id=s1") -> """[{"series_id":"se1","category_id":"s1","name":"Series One"}]"""
        else -> """{"user_info":{"auth":1,"status":"Active"}}"""
    }
    @Test fun moviesPluralMembershipLoads() {
        val v=vault().also{it.clear()}
        val repo=ProviderRepository(v,::response)
        repo.connect(login)
        // Catalog arrays use numeric regex in loadXtream for category_id? VOD ids here are non-numeric intentionally?
        // loadXtream requires [0-9]{1,64} for category_id, so use numeric fixture instead below.
        println("snapshot categories=${repo.cached()?.categories}")
        println("entries=${repo.cached()?.entries?.map{it.kind+":"+it.id+":"+it.categoryId}}")
    }

    // Numeric-id fixture (matches provider regex) covering plural category_ids for VOD.
    private fun numericResponse(url:String):String=when {
        url.contains("get_vod_categories") -> """[{"category_id":"101","category_name":"AMAZON MOVIES"},{"category_id":"202","category_name":"JAMES BOND"}]"""
        url.contains("get_live_categories") -> """[{"category_id":"1","category_name":"Live"}]"""
        url.contains("get_series_categories") -> """[{"category_id":"501","category_name":"Series"}]"""
        url.contains("category_id=101") -> """[{"stream_id":"m1","category_id":"101","name":"Amazon One"},{"stream_id":"m2","category_id":"101","category_ids":["101","202"],"name":"Amazon Two"}]"""
        url.contains("category_id=202") -> """[{"stream_id":"m2","category_id":"101","category_ids":["101","202"],"name":"Amazon Two"},{"stream_id":"m3","category_id":"202","name":"Bond One"}]"""
        url.contains("category_id=1") -> """[{"stream_id":"l1","category_id":"1","name":"Live One"}]"""
        url.contains("category_id=501") -> """[{"series_id":"se1","category_id":"501","name":"Series One"}]"""
        else -> """{"user_info":{"auth":1,"status":"Active"}}"""
    }
    @Test fun loadCategoryEntriesVodPlural() {
        val v=vault("movies-cat-num").also{it.clear()}
        val repo=ProviderRepository(v,::numericResponse)
        val snap=repo.connect(login)
        println("num snap cats=${snap.categories}")
        println("num snap entries=${snap.entries.map{"${it.kind}:${it.id}:${it.categoryId}:${it.categoryIds}"}}")
        // Movies category 101 must show content (not empty, counter 1-N/N via UI below)
        val loaded=repo.loadCategory("movie","101")
        println("loaded 101=${loaded.entries.map{it.id}}")
        assertEquals(setOf("m1","m2"), loaded.entries.map{it.id}.toSet())
        val loaded2=repo.loadCategory("movie","202")
        assertEquals(setOf("m2","m3"), loaded2.entries.map{it.id}.toSet())
        // BrowseIndex groups under every category in categoryIds (dedup)
        val vis=repo.visibility()
        val index=BrowseIndex(repo.cached()!!,{vis.allows(it)},{vis.allowsCategory(it.kind,it.id)})
        assertEquals(2, index.select("movie","101",emptySet(),emptySet()).size)
        assertEquals(2, index.select("movie","202",emptySet(),emptySet()).size)
        println("vod plural OK")
    }

    private fun setField(p:Any,n:String,v:Any){p.javaClass.getDeclaredField(n).apply{isAccessible=true}.set(p,v)}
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
    @Test fun moviesCategoryUiShowsContent() {
        val c=Robolectric.buildActivity(HomeActivity::class.java).create().start().resume().visible()
        val s=c.get().screen
        s.theme=Atlas.ID
        val p=s.provider
        p.testMode=true
        val snap=ProviderSnapshot("Fixture",null,
            listOf(
                MediaEntry("m1","Amazon One","101","movie",categoryIds=setOf("101")),
                MediaEntry("m2","Amazon Two","101","movie",categoryIds=setOf("101","202")),
                MediaEntry("m3","Bond One","202","movie",categoryIds=setOf("202"))
            ),
            listOf(MediaCategory("101","AMAZON MOVIES","movie"),MediaCategory("202","JAMES BOND","movie")))
        setField(p,"snapshot",snap)
        p.browse("movie")
        shadowOf(Looper.getMainLooper()).idle()
        val sel=all(s).firstOrNull{(it.tag as? String)=="atlas-category-101"}
        assertNotNull("movies category 101 must exist", sel)
        sel!!.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        // Counter text 1-2 / 2 present?
        val texts=all(s).filterIsInstance<android.widget.TextView>().map{it.text.toString()}
        println("texts=$texts")
        assertTrue(texts.any{it.contains("/ 2") || it.contains("/2") || it.contains("1–2") || it.contains("1-2")})
        val emptyLabel = all(s).filterIsInstance<android.widget.TextView>().any{it.text.toString().contains("لا يوجد محتوى")}
        assertFalse("movies category must not be empty", emptyLabel)
        shot(s,"app/build/movies-category-content.png")
        println("movies category UI OK")
    }
}
