package com.alaa.universe

import android.content.Context
import android.graphics.drawable.StateListDrawable
import android.view.*
import android.widget.*

/** Bounded current-category window. Never rebuilds or downloads the provider list. */
class ChannelOverlay(context:Context,private val channels:List<MediaEntry>,private val playing:String,
                     private val accent:Int,private val choose:(MediaEntry)->Unit,
                     private val close:()->Unit,
                     private val atlasLogo:((MediaEntry,ImageView)->Unit)?=null,
                     private val roomy:Boolean=false,
                     private val cineTheme:String?=null):FrameLayout(context) {
    private val stage=Stage(context).apply{transparent=true}
    private var at=BrowseIndex.positionOf(channels,playing).coerceAtLeast(0)
    private var releasedKey:Int?=null
    private val gold=0xffe9bd70.toInt()
    private val white=0xfff7f1e7.toInt()
    private val divider=0xff494137.toInt()
    private val atlasPage=if(roomy)7 else 10
    private val cineDef=CineThemes.def(cineTheme?:"")
    private val cinePage=8
    private val pageSize=if(atlasLogo!=null)atlasPage else if(cineDef!=null)cinePage else 9
    private var windowStart=(at-4).coerceIn(0,(channels.size-pageSize).coerceAtLeast(0))
    init {addView(stage,LayoutParams(-1,-1));render()}
    private fun render(){
        stage.removeAllViews()
        val logo=atlasLogo
        if(logo!=null){renderAtlas(logo);return}
        if(cineDef!=null){renderCine(cineDef);return}
        stage.put(View(context).apply{setBackgroundColor(0xee101621.toInt())},0,0,660,1080)
        val back=BackButton.add(stage,accent,close)
        Harak.label(stage,"القنوات",120,24,480,72,32f).setTextColor(accent)
        stage.swipe={x,_,dx,dy->
            if(x in 0f..660f && kotlin.math.abs(dy)>kotlin.math.abs(dx))scrollPage(if(dy<0)1 else -1)
        }
        BrowseIndex.page(channels,windowStart,pageSize).forEachIndexed{i,e->
            val index=i+windowStart
            val y=126+i*98
            val row=Harak.button(stage,e.name,28,y,602,86,26f){choose(e)}
            row.tag="channel-drawer-row-$index"
            row.contentDescription="Channel ${e.name}"
            row.setOnFocusChangeListener(null)
            row.background=StateListDrawable().apply {
                fun surface(fill:Int,stroke:Int=0x334f6077)=Atlas.shape(fill,16f,stroke,2)
                addState(intArrayOf(android.R.attr.state_focused),surface(0xff29354a.toInt(),accent))
                addState(intArrayOf(android.R.attr.state_pressed),surface(0xff29354a.toInt(),accent))
                addState(intArrayOf(),surface(if(e.id==playing)0xff1d2939.toInt() else 0xff141a25.toInt(),if(e.id==playing)accent else 0x334f6077))
            }
            if(index==at){row.requestFocus();back.nextFocusDownId=row.id;row.nextFocusUpId=back.id}
        }
    }
    private fun renderCine(d:CineThemes.Def){
        val variant=when(d.layout){
            CineThemes.Layout.SIDE_RAIL,CineThemes.Layout.CHIP_GRID->"RIGHT"
            CineThemes.Layout.GUIDE,CineThemes.Layout.FULL_LIST,CineThemes.Layout.SHELF_STACK->"LEFT"
            else->"CENTER"
        }
        val panelX=when(variant){"RIGHT"->1260;"LEFT"->0;else->610}
        val panelW=when(variant){"RIGHT"->620;"LEFT"->640;else->700}
        val panelY=when(variant){"CENTER"->140;else->60}
        val panelH=when(variant){"CENTER"->800;else->960}
        stage.put(View(context).apply{background=android.graphics.drawable.GradientDrawable().apply{setColor(d.panel);cornerRadius=d.radius;setStroke(2,d.accent)}}.also{
            it.tag="cine-drawer-panel"
        },panelX,panelY,panelW,panelH)
        val back=BackButton.add(stage,accent,close)
        stage.place(back,panelX+16,panelY+16,66,66)
        stage.put(TextView(context).apply{
            text=if(d.name.contains("·"))d.name.substringAfter("·").trim() else "القنوات"
            textSize=30f;setTextColor(d.fg);typeface=android.graphics.Typeface.DEFAULT_BOLD;gravity=Gravity.CENTER_VERTICAL
        },panelX+96,panelY+16,panelW-130,66,30f)
        stage.swipe={x,y,dx,dy->
            if(x in panelX.toFloat()..(panelX+panelW).toFloat() && kotlin.math.abs(dy)>kotlin.math.abs(dx))scrollPage(if(dy<0)1 else -1)
        }
        val rowX=panelX+24;val rowW=panelW-48;val rowTop=panelY+104;val rowH=74;val rowStep=86
        BrowseIndex.page(channels,windowStart,cinePage).forEachIndexed{i,e->
            val index=windowStart+i
            val y=rowTop+i*rowStep
            val onAir=e.id==playing
            val row=TextView(context).apply{
                text=e.name;textSize=26f;setTextColor(d.fg);gravity=Gravity.CENTER_VERTICAL;maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END
                id=View.generateViewId();tag="cine-drawer-row-$index"
                contentDescription="Channel ${e.name}"
                isFocusable=true;isFocusableInTouchMode=true;isClickable=true
                background=StateListDrawable().apply{
                    fun surf(fill:Int,stroke:Int)=Atlas.shape(fill,d.radius,stroke,2)
                    addState(intArrayOf(android.R.attr.state_focused),surf(d.accent,d.accent))
                    addState(intArrayOf(android.R.attr.state_pressed),surf(d.accent,d.accent))
                    addState(intArrayOf(),surf(if(onAir)d.tile else d.panel,if(onAir)d.accent else d.line))
                }
                setPadding(18,0,18,0)
                setOnClickListener{choose(e)}
            }
            stage.put(row,rowX,y,rowW,rowH,26f)
            if(onAir)stage.put(TextView(context).apply{text="●";textSize=22f;setTextColor(d.accent);gravity=Gravity.CENTER},rowX+rowW-56,y,44,rowH,22f)
            if(index==at){row.requestFocus();back.nextFocusDownId=row.id;row.nextFocusUpId=back.id}
        }
    }
    private fun scrollPage(delta:Int){
        if(channels.isEmpty())return
        val next=(windowStart+delta*pageSize).coerceIn(0,(channels.size-pageSize).coerceAtLeast(0))
        if(next!=windowStart){windowStart=next;at=next;render()}
    }
    private fun renderAtlas(bindLogo:(MediaEntry,ImageView)->Unit){
        // Use the available vertical space and a wider cinema drawer, while keeping
        // a bounded seven- or ten-row window, independent of catalogue size.
        val panelX=30;val panelY=22;val panelW=720;val panelH=1036
        val rowX=49;val rowW=682;val rowH=if(roomy)118 else 88;val rowStep=if(roomy)129 else 92;val rowTop=111
        Atlas.block(stage,panelX,panelY,panelW,panelH,0xed161416.toInt(),24f,divider)
        val back=BackButton.add(stage,gold,close)
        stage.place(back,44,32,55,55)
        Atlas.label(stage,"القنوات",126,32,510,55,32f,gold,true).gravity=Gravity.CENTER
        Atlas.icon(stage,R.drawable.ic_live_tv,696,42,36,gold)
        Atlas.block(stage,49,101,682,1,divider)
        stage.swipe={x,y,dx,dy->
            if(x in 30f..750f && y in 112f..1045f && kotlin.math.abs(dy)>kotlin.math.abs(dx)) {
                scrollPage(if(dy<0)1 else -1)
            }
        }
        BrowseIndex.page(channels,windowStart,atlasPage).forEachIndexed{i,entry->
            val index=windowStart+i
            val number=(index+1).toString().padStart(2,'0')
            val y=rowTop+i*rowStep
            val onAir=entry.id==playing
            val row=Atlas.label(stage,entry.name,rowX,y,rowW,rowH,if(roomy)35f else 29f,white,true,right=false).apply {
                id=View.generateViewId();tag="atlas-drawer-row-$index"
                contentDescription="$number، ${entry.name}"
                isFocusable=true;isFocusableInTouchMode=true;isClickable=true
                background=StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_focused),Atlas.shape(0x7f554021,17f,gold,3))
                    addState(intArrayOf(android.R.attr.state_pressed),Atlas.shape(0x7f554021,17f,gold,3))
                    addState(intArrayOf(),Atlas.shape(if(onAir)0x523c2e20 else 0x00161416,17f))
                }
                addOnLayoutChangeListener { v,_,t,_,b,_,ot,_,ob ->
                    if(b-t!=ob-ot){val scale=(b-t).toFloat()/rowH;v.setPadding((204*scale).toInt(),0,((if(onAir)64 else 18)*scale).toInt(),0)}
                }
                setOnClickListener{choose(entry)}
            }
            Atlas.label(stage,number,59,y,108,rowH,26f,gold,true,right=false).apply {
                gravity=Gravity.CENTER;tag="atlas-drawer-number-$index";importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val logo=ImageView(context).apply {
                tag="atlas-drawer-logo-$index";scaleType=ImageView.ScaleType.FIT_CENTER
                background=Atlas.shape(0xff282427.toInt(),10f,divider)
                addOnLayoutChangeListener { v,_,t,_,b,_,ot,_,ob -> if(b-t!=ob-ot){val pad=(b-t)/9;v.setPadding(pad,pad,pad,pad)} }
                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            stage.put(logo,175,y+(rowH-58)/2,58,58);bindLogo(entry,logo)
            Atlas.block(stage,243,y+(rowH-54)/2,1,54,divider)
            if(onAir){
                val marker=FullscreenControls.Control(context,"play",gold).apply {
                    isFocusable=false;isClickable=false
                    importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    tag="atlas-drawer-current-$index"
                }
                stage.put(marker,685,y+(rowH-38)/2,38,38)
            }
            if(i<atlasPage-1)Atlas.block(stage,58,y+rowH+1,663,1,divider)
            if(index==at){row.requestFocus();back.nextFocusDownId=row.id;row.nextFocusUpId=back.id}
        }
    }
    private fun selectRow(index:Int){
        at=index
        // Page-aligned windows: stepping inside a page never re-renders.
        if(at<windowStart||at>=windowStart+pageSize)windowStart=(at/pageSize)*pageSize
        val tag=when{atlasLogo!=null->"atlas-drawer-row-$at";cineDef!=null->"cine-drawer-row-$at";else->"channel-drawer-row-$at"}
        val visible=stage.findViewWithTag<View>(tag)
        if(visible!=null){
            visible.requestFocus()
            val back=stage.findViewWithTag<View>("universe-back")
            back.nextFocusDownId=visible.id;visible.nextFocusUpId=back.id
        }else render()
    }
    fun key(e:KeyEvent):Boolean {
        val ok=e.keyCode in listOf(KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_NUMPAD_ENTER)
        if(e.keyCode==KeyEvent.KEYCODE_BACK){
            if(e.action==KeyEvent.ACTION_UP&&!e.isCanceled)close()
            return true
        }
        if(e.action==KeyEvent.ACTION_UP){
            if(releasedKey==e.keyCode){releasedKey=null;return true}
            if(ok){if(!e.isCanceled){if(findFocus()?.tag=="universe-back")close() else channels.getOrNull(at)?.let(choose)};return true}
            return true
        }
        if(e.action!=KeyEvent.ACTION_DOWN)return true
        if(e.keyCode==KeyEvent.KEYCODE_DPAD_UP||e.keyCode==KeyEvent.KEYCODE_DPAD_DOWN){
            releasedKey=e.keyCode
            if(e.keyCode==KeyEvent.KEYCODE_DPAD_UP&&at==0){stage.findViewWithTag<View>("universe-back").requestFocus()}
            else if(findFocus()?.tag=="universe-back"){if(e.keyCode==KeyEvent.KEYCODE_DPAD_DOWN && channels.isNotEmpty())selectRow(at)}
            else if(channels.isNotEmpty()) selectRow(Math.floorMod(at+if(e.keyCode==KeyEvent.KEYCODE_DPAD_DOWN)1 else -1,channels.size))
        }
        return true
    }
}
object BackButton {
    fun add(stage:Stage,accent:Int,action:()->Unit):View {
        val v=FullscreenControls.Control(stage.context,"back",accent).apply{
            id=View.generateViewId();tag="universe-back";contentDescription="Back"
            isFocusable=true;isFocusableInTouchMode=true;isClickable=true
            setOnClickListener{action()}
            setOnFocusChangeListener{_,_->invalidate()}
        }
        stage.put(v,24,24,74,74);return v
    }
}

internal object DrawerAppearance {
    fun roomy(context:Context)=context.getSharedPreferences("appearance",0).getBoolean("atlas_roomy_drawer",false)
    fun toggle(context:Context){context.getSharedPreferences("appearance",0).edit().putBoolean("atlas_roomy_drawer",!roomy(context)).apply()}
}
