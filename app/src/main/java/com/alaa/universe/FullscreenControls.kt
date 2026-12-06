package com.alaa.universe

import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.*
import android.widget.*
import androidx.media3.common.C
import androidx.media3.common.Player

/** Native TV controls on a transparent design surface. Video remains the only backdrop. */
class FullscreenControls(
    context:Context, val session:PlaybackSession, var item:MediaEntry, val accent:Int, val themeId:String="",
    subtitle:String, favorite:Boolean, private val leave:()->Unit,
    private val previous:()->Unit, private val next:()->Unit, var toggleFavorite:()->Boolean,
    var artwork:(ImageView)->Unit
):FrameLayout(context) {
    val stage=Stage(context).apply{transparent=true}
    private val main=Handler(Looper.getMainLooper())
    private val hide=Runnable{conceal()}
    private val tick=object:Runnable{override fun run(){update();main.postDelayed(this,500)}}
    private val buttons=mutableListOf<View>()
    private var attached=false
    val live=item.kind=="live"
    private val harak=themeId=="harak" || (themeId.isEmpty() && accent==Harak.GOLD)
    private val atlas=themeId==Atlas.ID || (themeId.isEmpty() && accent==Atlas.mint)
    private fun copy(ar:String,en:String)=if(atlas)ar else en
    private fun leadingControl()=pillChannels ?: atlasChannels ?: if(atlas)buttons.drop(1).firstOrNull{it.isFocusable}?:pause else pause
    private var atlasChannels:Control?=null
    private var atlasState:TextView?=null
    private var atlasClock:TextView?=null
    private val localClock by lazy { android.text.format.DateFormat.getTimeFormat(context) }
    private val pillActive=live && PlayerBarStyle.pill(context)
    val pillStyleActive get()=pillActive
    private var pillChannels:Control?=null
    private var pillName:TextView?=null
    private var pillMeta:TextView?=null
    private var pillTooltip:TextView?=null
    private var pillShowing=false
    private var pillSubtitleText=subtitle
    var openChannels:(()->Unit)?=null
    private lateinit var pause:Control
    private lateinit var heart:Control
    private lateinit var elapsed:TextView
    private lateinit var total:TextView
    private lateinit var remaining:TextView
    private lateinit var percent:TextView
    private lateinit var progress:Progress
    private var headerArtwork:ImageView?=null
    private var isFavorite=favorite
    private var atlasTransportPanel:View?=null
    private var atlasTransport=listOf<Control>()
    init {
        layoutDirection=View.LAYOUT_DIRECTION_LTR
        addView(stage,LayoutParams(-1,-1))
        stage.put(View(context).apply{background=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(0xaa000000.toInt(),0x00000000,0x00000000,0xee000000.toInt()))},0,0,1920,1080)
        val back=control(copy("رجوع","Back"),"back",24,24,74){leave()}
        stage.put(View(context).apply{background=rounded(0xad121820.toInt(),22f)},130,28,1120,108)
        stage.put(TextView(context).apply{text=item.name.trim().split(Regex("\\s+")).take(2).joinToString(""){it.take(1)}.uppercase();gravity=Gravity.CENTER;setTextColor(Color.WHITE);background=rounded(0x66323b45,14f);tag="player-initials"},146,42,78,78,28f)
        val image=ImageView(context).apply{scaleType=ImageView.ScaleType.FIT_CENTER;clipToOutline=true;background=rounded(Color.TRANSPARENT,12f)}
        stage.put(image,146,42,78,78);headerArtwork=image;artwork(image)
        label(item.name,244,43,978,43,33f).apply{setTypeface(null,Typeface.BOLD);tag="player-name"}
        label(subtitle,244,91,978,28,23f).apply{setTextColor(0xffc4cbd3.toInt());tag="player-subtitle"}
        label(if(live)copy("مباشر","LIVE") else if(item.kind=="episode")copy("حلقة","EPISODE") else copy("فيلم","MOVIE"),1725,44,135,42,22f).apply{gravity=Gravity.CENTER;background=rounded(accent,22f);setTypeface(null,Typeface.BOLD)}
        elapsed=label(if(live)copy("على الهواء","ON AIR") else copy("الوقت المنقضي","Elapsed"),90,888,155,28,21f).apply{setTextColor(0xffbcc3cb.toInt())}
        val time=label(if(live)copy("● مباشر","● LIVE") else "00:00",90,921,170,40,30f)
        time.tag="elapsed-time"
        progress=Progress(context,accent).apply{
            isFocusable=!live;isClickable=!live;contentDescription=copy("موضع التشغيل","Seek position")
            setOnFocusChangeListener{_,focused->invalidate();if(focused)show()}
            setOnKeyListener{_,key,e->
                if(e.action==KeyEvent.ACTION_DOWN && (key==21 || key==22)){if(key==21)session.player?.seekBack() else session.player?.seekForward();show();update();true}else false
            }
        }
        stage.put(progress,278,884,1394,35)
        percent=label("",278,930,200,30,22f)
        total=label("",1370,930,302,30,22f).apply{gravity=Gravity.RIGHT}
        label(if(live)copy("البث","Broadcast") else copy("الوقت المتبقي","Time left"),1730,873,160,30,21f).setTextColor(0xffbcc3cb.toInt())
        remaining=label(if(live)copy("الآن","Real time") else "—",1730,914,170,44,28f)
        val specs=listOf("Previous" to "prev","Rewind 10 seconds" to "rewind","Play or pause" to "pause","Forward 10 seconds" to "forward","Next" to "next","Audio" to "audio","Subtitles" to "subs","Stream quality" to "quality","Playback speed" to "speed","Playback settings" to "gear","Favorite" to "heart")
        val captions=listOf("السابق","ترجيع ١٠ ثوانٍ","تشغيل أو إيقاف مؤقت","تقديم ١٠ ثوانٍ","التالي","الصوت","الترجمة","الجودة","السرعة","الإعدادات","المفضلة")
        specs.forEachIndexed{i,(name,icon)->
            val size=if(i==2)92 else 74
            val x=listOf(432,520,608,714,802,890,978,1066,1154,1242,1330)[i]
            val b=control(if(atlas)captions[i] else name,icon,x,if(i==2)969 else 978,size){
                when(i){
                    0->previous()
                    1->session.player?.seekBack()
                    2->session.player?.let{if(it.playWhenReady)it.pause() else it.play()}
                    3->session.player?.seekForward()
                    4->next()
                    5->session.tracks(C.TRACK_TYPE_AUDIO)
                    6->session.tracks(C.TRACK_TYPE_TEXT)
                    7->session.tracks(C.TRACK_TYPE_VIDEO)
                    8->session.speedMenu()
                    9->session.moreMenu()
                    10->{isFavorite=toggleFavorite();heart.selectedIcon=isFavorite}
                };show();update()
            }
            if(i==2){pause=b;b.primary=true}
            if(i==10){heart=b;b.selectedIcon=isFavorite}
            if(live && i in listOf(5,6,8)){b.visibility=View.GONE;b.isFocusable=false;b.isEnabled=false}
            if(live && (i==1||i==3)){b.isEnabled=false;b.isFocusable=false;b.alpha=.28f}
        }
        back.tag="universe-back"
        val row=buttons.drop(1).filter{it.isFocusable}
        row.forEachIndexed{i,v->
            v.nextFocusLeftId=row.getOrNull(i-1)?.id?:v.id
            v.nextFocusRightId=row.getOrNull(i+1)?.id?:v.id
            v.nextFocusUpId=if(live)back.id else progress.id
            v.nextFocusDownId=v.id
        }
        progress.id=View.generateViewId();row.forEach{it.nextFocusUpId=if(live)back.id else progress.id}
        progress.nextFocusDownId=pause.id;progress.nextFocusUpId=back.id;back.nextFocusDownId=if(live)pause.id else progress.id
        progress.nextFocusLeftId=progress.id;progress.nextFocusRightId=progress.id
        if(pillActive)applyPill(back,image,subtitle)
        else if(harak)applyHarak(subtitle)
        else if(atlas&&live)applyAtlasLive(back,image,subtitle)
        update()
    }

    /** Atlas live uses a single lower dock over the video; secondary transport stays available. */
    private fun applyAtlasLive(back:Control,image:ImageView,subtitle:String) {
        val original=(0 until stage.childCount).map(stage::getChildAt)
        original.forEach { if(it!==back && it!==image) {it.visibility=View.GONE;it.isFocusable=false} }
        back.goldStyle=true
        stage.put(View(context).apply {
            background=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.TRANSPARENT,Color.TRANSPARENT,0x65000000))
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        },0,0,1920,1080)
        val glass=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xf5141417.toInt(),0xf00c0c0f.toInt())).apply {
                cornerRadius=28f;setStroke(1,0x807b6545.toInt())
            }
        stage.put(View(context).apply{background=glass;tag="atlas-live-dock"},30,840,1860,170)
        Atlas.block(stage,63,865,116,116,0xffeeede9.toInt(),22f)
        stage.place(image,71,873,100,100)
        image.tag="atlas-player-logo";image.bringToFront()
        Atlas.label(stage,item.name,209,866,261,59,38f,color=0xfffbf6ed.toInt(),bold=true,right=false).apply{tag="atlas-player-name"}
        Atlas.label(stage,subtitle,209,926,261,42,27f,color=0xffc1baaf.toInt(),right=false).apply{tag="atlas-player-subtitle"}
        fun rule(x:Int,y:Int=873,h:Int=104){Atlas.block(stage,x,y,2,h,0xff816744.toInt(),1f)}
        rule(490)
        Atlas.chip(stage,"●  مباشر",530,899,145,50,color=Color.WHITE,bg=0xffaa2228.toInt())
        rule(696,898,52)
        atlasClock=Atlas.label(stage,"",721,894,144,62,32f,color=0xfffbf6ed.toInt(),bold=true,right=false).apply{
            tag="atlas-player-clock";textDirection=View.TEXT_DIRECTION_LTR
        }
        rule(886)
        Atlas.label(stage,"حالة البث",918,874,300,38,24f,color=CINEMA_GOLD,right=false)
        atlasState=Atlas.label(stage,"قناة مباشرة",918,918,300,54,30f,color=0xfffbf6ed.toInt(),bold=true,right=false)
        rule(1231)

        val channels=control("القنوات","channels",1250,850,125){openChannels?.invoke()}.also{
            it.tag="atlas-player-channels";atlasChannels=it
        }
        heart.visibility=View.VISIBLE;heart.isFocusable=true;heart.isFocusableInTouchMode=!PhoneInput.enabled(context);heart.alpha=1f
        heart.bringToFront();heart.tag="atlas-player-favorite"
        val quality=control("الجودة","hd",1560,850,125){show();session.tracks(C.TRACK_TYPE_VIDEO)}.apply{tag="atlas-player-quality"}
        val more=control("خيارات التشغيل","gear",1715,850,125){session.moreMenu();show()}.apply{tag="atlas-player-more"}
        val row=listOf(channels,heart,quality,more)
        row.forEachIndexed { i,v ->
            stage.place(v,1250+i*154,851,144,147)
            v.goldStyle=true
            v.dockLabel=listOf("القنوات","المفضلة","الجودة","الإعدادات")[i]
            v.nextFocusLeftId=row.getOrNull(i-1)?.id?:v.id
            v.nextFocusRightId=row.getOrNull(i+1)?.id?:v.id
            v.nextFocusDownId=v.id;v.nextFocusUpId=back.id
            if(i in 1..3)rule(1245+i*154,927,51)
        }
        back.bringToFront();back.nextFocusDownId=channels.id

    }


    /**
     * Floating pill for live channels. Layout is fixed at
     * 1920x1080 design units; only real channel data and the existing
     * actions (channels, favourite, quality, subtitles, more) are used.
     */
    private fun applyPill(back:Control,image:ImageView,subtitle:String) {
        pillSubtitleText=subtitle
        val original=(0 until stage.childCount).map(stage::getChildAt)
        original.forEach { if(it!==back && it!==image) {it.visibility=View.GONE;it.isFocusable=false;it.isFocusableInTouchMode=false} }
        back.goldStyle=false
        // Soft dark gradient behind the capsule so text stays readable on bright video.
        stage.put(View(context).apply{
            background=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x00000000,0x8c000000.toInt()))
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        },0,702,1920,378)
        // Capsule: centered, 56 units above the bottom edge, auto-width content.
        val capsuleX=436;val capsuleY=904;val capsuleW=1048;val capsuleH=120
        val capsule=GradientDrawable().apply{
            setColor(0xd10e1414.toInt());cornerRadius=capsuleH/2f;setStroke(2,0x1fffffff)
        }
        stage.put(View(context).apply{background=capsule;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO},capsuleX,capsuleY,capsuleW,capsuleH)
        // Circular white logo (right side in RTL).
        stage.put(View(context).apply{
            background=GradientDrawable().apply{setColor(Color.WHITE);cornerRadius=42f}
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        },454,922,84,84)
        stage.place(image,460,928,72,72);image.bringToFront()
        // Info block: name + red live pill, then quality / on-air / clock.
        pillName=label(" ",556,922,309,44,30f).apply{
            setTypeface(null,Typeface.BOLD);setTextColor(Color.WHITE);tag="pill-player-name"
            gravity=Gravity.LEFT or Gravity.CENTER_VERTICAL
        }
        pillMeta=label(" ",556,974,444,34,20f).apply{
            setTextColor(0xffb9b9c9.toInt());tag="pill-player-meta"
            textDirection=View.TEXT_DIRECTION_FIRST_STRONG
            textAlignment=View.TEXT_ALIGNMENT_VIEW_START
            gravity=Gravity.LEFT or Gravity.CENTER_VERTICAL
        }
        label("● مباشر",870,926,80,36,20f).apply{
            gravity=Gravity.CENTER;background=rounded(0xffe5392f.toInt(),18f)
            setTypeface(null,Typeface.BOLD);setTextColor(Color.WHITE);tag="pill-player-live"
        }
        pillName?.text=item.name.trim()
        pillMeta?.text=pillMetaText()
        // Thin vertical divider between info and the action buttons.
        stage.put(View(context).apply{background=rounded(0x33ffffff,1f);importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO},1010,932,2,64)
        val channels=control("القنوات","channels",817,926,76){openChannels?.invoke()}
        channels.tag="pill-player-channels"
        val subs=buttons.filterIsInstance<Control>().first{it.icon=="subs"}
        val quality=buttons.filterIsInstance<Control>().first{it.icon=="quality"}
        val gear=buttons.filterIsInstance<Control>().first{it.icon=="gear"}
        val row=listOf(
            channels to "القنوات",
            heart to "المفضلة",
            quality to "الجودة",
            subs to "الترجمة",
            gear to "الإعدادات"
        )
        val xs=listOf(1030,1120,1210,1300,1390)
        row.forEachIndexed { i,(b,_) ->
            b.pillStyle=true
            b.visibility=View.VISIBLE;b.isFocusable=true;b.isFocusableInTouchMode=true;b.isEnabled=true
            stage.place(b,xs[i],926,76,76);b.bringToFront()
            b.nextFocusLeftId=row.getOrNull(i-1)?.first?.id?:b.id
            b.nextFocusRightId=row.getOrNull(i+1)?.first?.id?:b.id
            b.nextFocusUpId=b.id;b.nextFocusDownId=b.id
        }
        // Toggle wiring matches the current bar; subtitles are dimmed when the stream has none.
        channels.contentDescription="القنوات"
        heart.contentDescription="المفضلة";heart.tag="pill-player-favorite"
        quality.contentDescription="الجودة";quality.tag="pill-player-quality";quality.icon="hd"
        subs.contentDescription="الترجمة";subs.tag="pill-player-subs"
        gear.contentDescription="الإعدادات";gear.tag="pill-player-gear"
        subs.alpha=.35f
        pillTooltip=label("",0,0,170,44,20f).apply{
            gravity=Gravity.CENTER;setTextColor(0xff141419.toInt())
            background=rounded(Color.WHITE,10f);tag="pill-player-tooltip";visibility=View.GONE
            isFocusable=false;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        row.forEach { (b,text) ->
            b.setOnFocusChangeListener{_,focused->
                if(focused)show()
                b.scaleX=if(focused)1.12f else 1f;b.scaleY=if(focused)1.12f else 1f
                if(focused){pillTooltip?.let{t->t.text=text;t.visibility=View.VISIBLE;
                    b.post{stage.place(t,b.x.toInt()+38-85,870,170,44);t.bringToFront()}}}
                else if(row.none{(it.first.hasFocus())})pillTooltip?.visibility=View.GONE
                b.invalidate()
            }
        }
        pillChannels=channels
        // Back stays the escape hatch; Back key hides the bar via ProviderUi.
        back.nextFocusDownId=channels.id
        stage.place(back,24,24,74,74);back.bringToFront()
    }

    private fun pillMetaText():String {
        val quality=runCatching {
            val p=session.player
            val group=p?.currentTracks?.groups?.firstOrNull{it.type==C.TRACK_TYPE_VIDEO}
            val format=group?.let{g->(0 until g.length).firstOrNull{g.isTrackSupported(it)}?.let{g.getTrackFormat(it)}}
            val h=format?.height?:0
            when{
                h>=2160->"4K · UHD ${h}P"
                h>=1080->"HD · ${h}P"
                h>=720->"HD · ${h}P"
                h>0->"${h}P"
                else->null
            }
        }.getOrNull() ?: pillSubtitleText.ifBlank{"بث مباشر"}
        return "$quality · على الهواء الآن · ${PlayerBarStyle.arabicClock()}"
    }

    private fun toggleAtlasTransport(){
        val panel=atlasTransportPanel?:return
        setAtlasTransport(panel.visibility!=View.VISIBLE)
        show()
    }
    private fun setAtlasTransport(expanded:Boolean){
        val panel=atlasTransportPanel?:return
        val more=stage.findViewWithTag<Control>("atlas-player-more")
        val restoreFocus=!expanded && atlasTransport.any{it.hasFocus()}
        panel.visibility=if(expanded)View.VISIBLE else View.GONE
        atlasTransport.forEach {v->
            v.visibility=panel.visibility
            v.isFocusable=expanded
            v.isFocusableInTouchMode=expanded&&!PhoneInput.enabled(context)
        }
        more?.nextFocusUpId=if(expanded)atlasTransport.last().id else buttons.first().id
        if(restoreFocus)more?.requestFocus()
        if(expanded && more?.hasFocus()==true)atlasTransport.first().requestFocus()
    }

    private fun applyHarak(subtitle:String) {
        val original=(0 until stage.childCount).map{stage.getChildAt(it)}
        original.filterIsInstance<TextView>().forEach{it.typeface=Harak.font(context);it.setTextColor(Harak.FG)}
        if(live) {
            original.forEach{it.visibility=View.GONE;it.isFocusable=false}
            // Keep no playback buttons on live. Hidden UP/DOWN zapping remains in ProviderUi.
            stage.put(View(context).apply{background=Harak.box(0xef0e0d11.toInt(),34f)},50,786,1820,250)
            Harak.label(stage,item.name.take(2),94,820,150,150,40f,true,Harak.INK).apply{gravity=Gravity.CENTER;background=rounded(Color.WHITE,30f)}
            val art=original.filterIsInstance<ImageView>().firstOrNull()
            if(art!=null){art.visibility=View.VISIBLE;stage.place(art,94,820,150,150);art.bringToFront()}
            Harak.label(stage,item.name,280,826,810,70,40f,true).apply{tag="harak-player-name"}
            Harak.label(stage,subtitle,280,901,810,44,25f,false,Harak.MUTED).apply{tag="harak-player-subtitle"}
            Harak.label(stage,java.text.SimpleDateFormat("HH:mm",java.util.Locale.getDefault()).format(java.util.Date()),1160,829,230,50,38f,true,Harak.GOLD)
            Harak.label(stage,"مباشر",1160,891,130,38,22f).apply{gravity=Gravity.CENTER;background=rounded(0xffb51e2e.toInt(),14f)}
            val channels=pause
            channels.icon="channels";channels.primary=false;channels.contentDescription="Channels"
            channels.setOnClickListener{openChannels?.invoke()}
            heart.contentDescription="Favorite"
            val quality=buttons.filterIsInstance<Control>().first{it.icon=="audio"}
            quality.icon="quality";quality.contentDescription="Quality";quality.setOnClickListener{session.tracks(C.TRACK_TYPE_VIDEO)}
            val row=listOf(channels,heart,quality)
            row.forEachIndexed{i,v->
                v.visibility=View.VISIBLE;v.isFocusable=true;v.isFocusableInTouchMode=true;v.isEnabled=true;v.alpha=1f
                stage.place(v,1460+i*122,850,84,84);v.bringToFront()
                v.nextFocusLeftId=row.getOrNull(i-1)?.id?:v.id;v.nextFocusRightId=row.getOrNull(i+1)?.id?:v.id
                v.nextFocusUpId=buttons.first().id;v.nextFocusDownId=v.id
                Harak.label(stage,listOf("القنوات","المفضلة","الجودة")[i],1436+i*122,947,132,38,19f,false,Harak.MUTED).gravity=Gravity.CENTER
            }
            buttons.first().apply{visibility=View.VISIBLE;isFocusable=true;isFocusableInTouchMode=true;bringToFront();nextFocusDownId=channels.id}
        } else {
            // Remove the standard theme's header card and duplicate metadata completely.
            original.filter{it !is Control&&it!==progress&&it!==percent&&it!==total&&it!==remaining&&it.tag!="elapsed-time"}.forEach{it.visibility=View.GONE}
            Harak.label(stage,item.name,128,48,1540,80,46f,true)
            stage.place(pause,906,475,108,108)
            val rewind=buttons.first{it.contentDescription=="Rewind 10 seconds"}
            val forward=buttons.first{it.contentDescription=="Forward 10 seconds"}
            stage.place(rewind,686,475,108,108);stage.place(forward,1126,475,108,108)
            Harak.label(stage,"ترجيع 10 ث",654,600,172,42,22f).gravity=Gravity.CENTER
            Harak.label(stage,"تشغيل / إيقاف",864,600,192,42,22f).gravity=Gravity.CENTER
            Harak.label(stage,"تقديم 10 ث",1094,600,172,42,22f).gravity=Gravity.CENTER
            stage.place(progress,100,810,1720,35)
            stage.findViewWithTag<TextView>("elapsed-time")?.let{stage.place(it,100,750,250,42,28f)}
            stage.place(percent,100,861,400,40,22f);stage.place(total,1420,861,400,40,22f)
            stage.place(remaining,1620,915,200,40,24f)
            stage.place(heart,1740,970,74,74)
            buttons.filterIsInstance<Control>().firstOrNull{it.icon=="prev"}?.let{stage.place(it,686,900,74,74)}
            buttons.filterIsInstance<Control>().firstOrNull{it.icon=="next"}?.let{stage.place(it,1126,900,74,74)}
            reapplyHarakVod()
        }
    }
    private fun reapplyHarakVod(){
        if(!harak||live||pillActive)return
        val backV=stage.findViewWithTag<Control>("universe-back")?:buttons.filterIsInstance<Control>().firstOrNull()?:return
        val rewind=buttons.filterIsInstance<Control>().firstOrNull{it.icon=="rewind"}?:return
        val forward=buttons.filterIsInstance<Control>().firstOrNull{it.icon=="forward"}?:return
        val prev=buttons.filterIsInstance<Control>().firstOrNull{it.icon=="prev"}
        val next=buttons.filterIsInstance<Control>().firstOrNull{it.icon=="next"}
        buttons.forEach{if(it!==rewind&&it!==pause&&it!==forward&&it!==prev&&it!==next&&it!==heart&&it!==backV){it.visibility=View.GONE;it.isFocusable=false;it.isFocusableInTouchMode=false}}
        listOf(rewind,pause,forward).forEach{it.visibility=View.VISIBLE;it.isFocusable=true;it.isFocusableInTouchMode=true;it.isEnabled=true;it.nextFocusUpId=backV.id;it.nextFocusDownId=progress.id}
        rewind.nextFocusLeftId=rewind.id;rewind.nextFocusRightId=pause.id
        pause.nextFocusLeftId=rewind.id;pause.nextFocusRightId=forward.id
        forward.nextFocusLeftId=pause.id;forward.nextFocusRightId=forward.id
        progress.nextFocusUpId=pause.id;progress.nextFocusDownId=prev?.id?:pause.id
        progress.nextFocusLeftId=progress.id;progress.nextFocusRightId=progress.id
        backV.nextFocusDownId=progress.id
        prev?.let{it.visibility=View.VISIBLE;it.isFocusable=true;it.isFocusableInTouchMode=true;it.nextFocusUpId=progress.id;it.nextFocusDownId=it.id;it.nextFocusLeftId=it.id;it.nextFocusRightId=next?.id?:it.id}
        next?.let{it.visibility=View.VISIBLE;it.isFocusable=true;it.isFocusableInTouchMode=true;it.nextFocusUpId=progress.id;it.nextFocusDownId=it.id;it.nextFocusLeftId=prev?.id?:it.id;it.nextFocusRightId=it.id}
    }
    private fun rounded(color:Int,r:Float)=GradientDrawable().apply{setColor(color);cornerRadius=r}
    private fun label(s:String,x:Int,y:Int,w:Int,h:Int,size:Float)=TextView(context).apply{
        text=s;setTextColor(if(harak)Harak.FG else Color.WHITE);if(harak)typeface=Harak.font(context);gravity=Gravity.LEFT or Gravity.CENTER_VERTICAL;textDirection=View.TEXT_DIRECTION_FIRST_STRONG;includeFontPadding=false;maxLines=1
        ellipsize=android.text.TextUtils.TruncateAt.END
        stage.put(this,x,y,w,h,size)
    }
    private fun control(name:String,icon:String,x:Int,y:Int,size:Int,action:()->Unit):Control {
        val b=Control(context,icon,accent).apply{
            id=View.generateViewId();contentDescription=name;isFocusable=true;isFocusableInTouchMode=true;isClickable=true
            setOnClickListener{action()};setOnFocusChangeListener{_,focused->invalidate();if(focused)show()}
        };stage.put(b,x,y,size,size);buttons.add(b);return b
    }
    private var atlasDrawerOpen=false
    fun show(){
        if(atlasDrawerOpen)return
        if(pillActive){
            pillShowing=true
            animate().cancel()
            visibility=View.VISIBLE
            alpha=0f;translationY=12f
            animate().alpha(1f).translationY(0f).setDuration(150).start()
        } else {
            visibility=View.VISIBLE
        }
        main.removeCallbacks(hide)
        if(attached)main.postDelayed(hide,if(pillActive) 1000 else 4000)
    }
    fun setAtlasDrawerOpen(open:Boolean){
        val channels=atlasChannels?:return
        atlasDrawerOpen=open
        channels.selectedIcon=open
        conceal()
    }
    fun conceal(){
        main.removeCallbacks(hide)
        setAtlasTransport(false)
        if(pillActive){
            pillShowing=false
            pillTooltip?.visibility=View.GONE
            animate().cancel()
            // The requested one-second timeout ends with a fully hidden bar.
            visibility=View.INVISIBLE;alpha=1f;translationY=0f
        } else {
            visibility=View.INVISIBLE
        }
        clearFocus()
        // Keep a real focus target when the overlay disappears, not PlayerView.
        (parent as? View)?.apply{isFocusable=true;isFocusableInTouchMode=true;requestFocus()}
    }
    fun reveal():Boolean {
        if(atlasDrawerOpen)return false
        val hidden=visibility!=View.VISIBLE || (pillActive && !pillShowing)
        show()
        if(hidden || findFocus()==null)leadingControl().requestFocus()
        return hidden
    }
    fun initialFocus(){show();if(!PhoneInput.enabled(context))leadingControl().requestFocus()}
    /** Fast in-place channel switch: retitles the existing header and rebinds artwork.
     *  Caller must check item.kind matches (zap is live->live, skip is episode->episode). */
    fun showChannel(newItem:MediaEntry,newSubtitle:String,favorite:Boolean){
        item=newItem
        isFavorite=favorite;heart.selectedIcon=favorite
        val name=newItem.name
        val initials=name.trim().split(Regex("\\s+")).take(2).joinToString(""){it.take(1)}.uppercase()
        stage.findViewWithTag<TextView>("player-name")?.let{it.text=name}
        stage.findViewWithTag<TextView>("player-subtitle")?.let{it.text=newSubtitle}
        stage.findViewWithTag<TextView>("player-initials")?.let{it.text=initials}
        stage.findViewWithTag<TextView>("atlas-player-name")?.let{it.text=name}
        stage.findViewWithTag<TextView>("atlas-player-subtitle")?.let{it.text=newSubtitle}
        stage.findViewWithTag<TextView>("harak-player-name")?.let{it.text=name}
        stage.findViewWithTag<TextView>("harak-player-subtitle")?.let{it.text=newSubtitle}
        pillSubtitleText=newSubtitle
        pillName?.text=name
        pillMeta?.text=pillMetaText()
        headerArtwork?.let{artwork(it)}
        update()
    }
    fun update(){
        if(visibility!=View.VISIBLE)return
        val p=session.player
        val duration=p?.duration?.takeIf{it>0 && it!=C.TIME_UNSET}?:0L
        val position=(p?.currentPosition?:0L).coerceAtLeast(0)
        val known=duration>0
        progress.fraction=if(known)(position.toFloat()/duration).coerceIn(0f,1f) else 0f
        progress.visibility=if(live)View.INVISIBLE else View.VISIBLE
        progress.isEnabled=known && !live
        progress.isFocusable=known && !live
        if(harak && !live && !pillActive){reapplyHarakVod()}
        else {
            if(!((harak||atlas)&&live) && !pillActive)buttons.drop(1).forEach{it.nextFocusUpId=if(known && !live)progress.id else buttons.first().id}
            if(!(harak&&live) && !pillActive)buttons.first().nextFocusDownId=if(known && !live)progress.id else leadingControl().id
        }
        (stage.findViewWithTag<TextView>("elapsed-time")).text=if(live)copy("● مباشر","● LIVE") else clock(position)
        percent.text=if(live)copy("بث مباشر","Live broadcast") else if(known)"${(progress.fraction*100).toInt()}%" else if(harak||atlas)"المدة غير متاحة" else "Duration unavailable"
        total.text=if(!live&&known)(if(harak||atlas)"المدة  " else "Total  ")+clock(duration) else ""
        remaining.text=if(live)copy("الآن","Real time") else if(known)"−${clock((duration-position).coerceAtLeast(0))}" else "—"
        atlasClock?.let { time ->
            val value=localClock.format(java.util.Date())
            if(time.text!=value)time.text=value
        }
        atlasState?.let { state ->
            val value=when {
                p?.playerError!=null -> "البث غير متاح"
                p?.playbackState==Player.STATE_BUFFERING -> "جارٍ التحميل"
                p?.playWhenReady==false -> "متوقف مؤقتًا"
                p?.playbackState==Player.STATE_ENDED -> "انتهى البث"
                p?.isPlaying==true -> "على الهواء الآن"
                else -> "قناة مباشرة"
            }
            if(state.text!=value)state.text=value
        }
        pillMeta?.let{pillMeta?.text=pillMetaText()}
        if(!(harak&&live))pause.icon=if(p?.playWhenReady==false)"play" else "pause";pause.invalidate()
    }
    override fun onAttachedToWindow(){super.onAttachedToWindow();attached=true;main.post(tick);show()}
    override fun onDetachedFromWindow(){attached=false;main.removeCallbacksAndMessages(null);super.onDetachedFromWindow()}
    companion object { private val CINEMA_GOLD=0xffe9bd70.toInt(); fun clock(ms:Long):String {val s=ms.coerceAtLeast(0)/1000;return if(s>=3600)"%d:%02d:%02d".format(s/3600,(s/60)%60,s%60) else "%02d:%02d".format(s/60,s%60)} }
    class Progress(context:Context,private val accent:Int):View(context){
        var fraction=0f;set(v){field=v;invalidate()}
        override fun onDraw(c:Canvas){val p=Paint(3);val y=height/2f;val pad=height*.3f;val end=pad+(width-pad*2)*fraction
            p.strokeWidth=if(hasFocus())8f else 5f;p.strokeCap=Paint.Cap.ROUND;p.color=0xff69717c.toInt();c.drawLine(pad,y,width-pad,y,p)
            p.color=accent;c.drawLine(pad,y,end,y,p);p.color=Color.WHITE;c.drawCircle(end,y,if(hasFocus())height*.36f else height*.26f,p)
            if(hasFocus()){p.style=Paint.Style.STROKE;p.strokeWidth=2f;c.drawRoundRect(1f,1f,width-1f,height-1f,12f,12f,p)}
        }
    }
    class Control(context:Context,var icon:String,private val accent:Int):View(context){
        var primary=false
        var dockLabel:String?=null
        var goldStyle=false
        var pillStyle=false
        private var dockLayout:android.text.StaticLayout?=null
        private var dockLayoutText:String?=null
        private var dockLayoutHeight=0
        var selectedIcon=false;set(v){field=v;invalidate()}
        override fun onDraw(c:Canvas){
            val dock=dockLabel
            val s=if(dock!=null)height*(if(goldStyle).51f else .57f) else minOf(width,height).toFloat()
            if(goldStyle && dock!=null){
                val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=0xff242126.toInt()}
                val centerY=height*.35f
                c.drawCircle(width/2f,centerY,s*.49f,paint)
                if(hasFocus()||isPressed||(icon=="channels" && selectedIcon)){
                    paint.style=Paint.Style.STROKE;paint.strokeWidth=maxOf(1.5f,height*.022f);paint.color=CINEMA_GOLD
                    c.drawRoundRect(3f,3f,width-3f,height-3f,height*.15f,height*.15f,paint)
                }
            } else if(dock!=null){
                val focused=hasFocus()||isPressed
                val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=if(focused)0xffeddaff.toInt() else 0xff292341.toInt()}
                val r=height*.18f
                c.drawRoundRect(1f,1f,width-1f,height-1f,r,r,paint)
                paint.style=Paint.Style.STROKE;paint.strokeWidth=maxOf(1f,height*.018f)
                paint.color=if(focused)accent else 0xff57426f.toInt()
                c.drawRoundRect(1f,1f,width-1f,height-1f,r,r,paint)
            }
            c.save();c.translate((width-s)/2,if(dock!=null)height*(if(goldStyle).095f else .06f) else (height-s)/2);c.scale(s/80,s/80)
            val themed=accent==Harak.GOLD
            val goldFill=themed&&(primary||hasFocus())
            val p=Paint(3).apply{color=if(primary)accent else if(themed)0xff201d26.toInt() else 0xb5222932.toInt()}
            if(pillStyle)p.color=if(hasFocus()||isPressed)Color.WHITE else 0x14ffffff
            if(goldFill)p.shader=LinearGradient(8f,8f,72f,72f,intArrayOf(0xfffdeeb5.toInt(),0xffb98b2d.toInt()),null,Shader.TileMode.CLAMP)
            if(dock==null)c.drawCircle(40f,40f,36f,p);p.shader=null
            if(pillStyle){
                if(hasFocus()||isPressed){p.color=0x40ffffff;p.style=Paint.Style.STROKE;p.strokeWidth=5f;c.drawCircle(40f,40f,38f,p)}
            } else if(dock==null&&hasFocus()){p.color=if(themed)Harak.GOLD else Color.WHITE;p.style=Paint.Style.STROKE;p.strokeWidth=3f;c.drawCircle(40f,40f,39f,p)}
            p.color=if(pillStyle) { if(hasFocus()||isPressed)0xff141419.toInt() else 0xffe6e6ee.toInt() }
                else if(goldStyle)CINEMA_GOLD else if(dock!=null) { if(hasFocus()||isPressed)Atlas.ink else accent } else if(goldFill)Harak.INK else if(selectedIcon||themed)accent else Color.WHITE;p.style=Paint.Style.STROKE;p.strokeWidth=2.8f;p.strokeJoin=Paint.Join.ROUND;p.strokeCap=Paint.Cap.ROUND
            fun line(x:Float,y:Float,a:Float,b:Float)=c.drawLine(x,y,a,b,p)
            fun triangle(x:Float,reverse:Boolean=false){val d=if(reverse)-1 else 1;val path=Path().apply{moveTo(x-6*d,29f);lineTo(x+9*d,40f);lineTo(x-6*d,51f);close()};p.style=Paint.Style.FILL;c.drawPath(path,p);p.style=Paint.Style.STROKE}
            when(icon){
                "channels"->{c.drawRoundRect(22f,24f,58f,56f,4f,4f,p);line(27f,34f,53f,34f);line(27f,44f,53f,44f)}
                "more"->{p.style=Paint.Style.FILL;for(x in listOf(26f,40f,54f))c.drawCircle(x,40f,3.1f,p)}
                "hd"->{c.drawRoundRect(18f,24f,62f,56f,5f,5f,p)
                    line(27f,33f,27f,47f);line(35f,33f,35f,47f);line(27f,40f,35f,40f)
                    val d=Path().apply{moveTo(43f,47f);lineTo(43f,33f);lineTo(47f,33f);quadTo(55f,33f,55f,40f);quadTo(55f,47f,47f,47f);close()};c.drawPath(d,p)}
                "gear"->{c.drawCircle(40f,40f,13f,p);c.drawCircle(40f,40f,5f,p)
                    for(i in 0..7){c.save();c.rotate(i*45f,40f,40f);line(40f,20f,40f,27f);c.restore()}}
                "quality"->{c.drawCircle(40f,40f,13f,p);for(i in 0..7){c.save();c.rotate(i*45f,40f,40f);line(40f,19f,40f,25f);c.restore()}}
                "pause"->{p.style=Paint.Style.FILL;c.drawRoundRect(30f,27f,36f,53f,1f,1f,p);c.drawRoundRect(44f,27f,50f,53f,1f,1f,p)}
                "play"->triangle(40f)
                "prev"->{line(27f,28f,27f,52f);triangle(43f,true)}
                "next"->{triangle(37f);line(53f,28f,53f,52f)}
                "rewind"->{triangle(32f,true);triangle(48f,true)}
                "forward"->{triangle(32f);triangle(48f)}
                "back"->{line(45f,27f,32f,40f);line(32f,40f,45f,53f)}
                "audio"->{val path=Path().apply{moveTo(26f,35f);lineTo(33f,35f);lineTo(42f,27f);lineTo(42f,53f);lineTo(33f,45f);lineTo(26f,45f);close()};c.drawPath(path,p);c.drawArc(39f,28f,57f,52f,-55f,110f,false,p);c.drawArc(43f,22f,65f,58f,-55f,110f,false,p)}
                "subs"->{c.drawRoundRect(23f,28f,57f,52f,4f,4f,p);line(29f,37f,35f,37f);line(42f,37f,51f,37f);line(29f,44f,42f,44f);line(47f,44f,51f,44f)}
                "heart"->{val path=Path().apply{moveTo(40f,54f);cubicTo(12f,35f,29f,18f,40f,31f);cubicTo(51f,18f,68f,35f,40f,54f)};if(selectedIcon)p.style=Paint.Style.FILL;c.drawPath(path,p)}
            };c.restore()
            if(dock!=null){
                if(dockLayout?.width!=width || dockLayoutHeight!=height || dockLayoutText!=dock){
                    val labelPaint=android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply{
                        textSize=height*.18f;typeface=Typeface.DEFAULT_BOLD
                    }
                    dockLayout=android.text.StaticLayout.Builder.obtain(dock,0,dock.length,labelPaint,width)
                        .setTextDirection(android.text.TextDirectionHeuristics.FIRSTSTRONG_RTL)
                        .setAlignment(android.text.Layout.Alignment.ALIGN_CENTER).setIncludePad(false).build()
                    dockLayoutHeight=height;dockLayoutText=dock
                }
                dockLayout?.let { layout ->
                    layout.paint.color=if(goldStyle)CINEMA_GOLD else if(hasFocus()||isPressed)Atlas.ink else Atlas.fg
                    c.save();c.translate(0f,height*(if(goldStyle).69f else .71f));layout.draw(c);c.restore()
                }
            }
        }
    }
}
