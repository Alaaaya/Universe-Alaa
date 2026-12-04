package com.alaa.universe

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class StagePerformanceTest {
    @Test fun backDefaultDoesNotOverwriteExplicitUpTarget() {
        val context=Robolectric.buildActivity(HomeActivity::class.java).create().get()
        val stage=Stage(context)
        fun target()=View(context).apply { id=View.generateViewId(); isFocusable=true }
        val back=target().apply { tag="universe-back" }
        val linked=target()
        val ordinary=target()
        val other=target()
        linked.nextFocusUpId=other.id
        stage.put(back,20,10,60,60)
        stage.put(linked,120,130,60,60)
        stage.put(ordinary,220,130,60,60)
        stage.put(other,320,230,60,60)
        stage.measure(View.MeasureSpec.makeMeasureSpec(960,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(540,View.MeasureSpec.EXACTLY))
        stage.layout(0,0,960,540)
        assertEquals(other.id,linked.nextFocusUpId)
        assertEquals(back.id,ordinary.nextFocusUpId)
    }

    @Test fun staticThemeBackgroundIsRasterizedOnceUntilItsStyleChanges() {
        val context=Robolectric.buildActivity(HomeActivity::class.java).create().get()
        val stage=Stage(context).apply{theme="gold";waves=true}
        stage.measure(View.MeasureSpec.makeMeasureSpec(960,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(540,View.MeasureSpec.EXACTLY))
        stage.layout(0,0,960,540)
        val bitmap=Bitmap.createBitmap(960,540,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(bitmap)
        repeat(5){stage.invalidate();stage.draw(canvas)}
        assertEquals(1,stage.backgroundRenderCount)
        stage.waves=false;stage.invalidate();stage.draw(canvas)
        assertEquals(2,stage.backgroundRenderCount)
        stage.theme="royal";stage.invalidate();stage.draw(canvas)
        assertEquals(3,stage.backgroundRenderCount)
        bitmap.recycle()
    }
}
