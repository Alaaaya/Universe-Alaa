package com.alaa.universe

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.*
import android.widget.*
import androidx.media3.ui.PlayerView
import java.util.concurrent.Executors

/** Real-provider routes. Lists are paged so a 50,000 item account never creates 50,000 Views. */
class ProviderUi(private val screen:UniverseScreen) {
    private val context=screen.context
    private val manualRepository=ProviderRepository(context)
    private val panelRepository=ProviderRepository(CredentialVault.named(context,"panel-provider-v2"))
    private var manualOverrideAt:Long?=null
    private var manualConnecting=false
    private var deferredPanelUpdate=false
    private var shownRemoteAssignment=0L
    private var panelProgressView:TextView?=null
    private var panelSelected=false
    val repository get()=if(panelSelected)panelRepository else manualRepository
    var snapshot:ProviderSnapshot?=null
        private set(value) { field=value; invalidateBrowseIndex() }
    private val worker=Executors.newSingleThreadExecutor()
    private val main=Handler(Looper.getMainLooper())
    private var browseIndex:BrowseIndex?=null
    private var indexedSnapshot:ProviderSnapshot?=null
    private var indexedRepository:ProviderRepository?=null
    private var indexedRevision=-1L
    private var indexPending=false
    private var indexSerial=0
    private var stateRevision=0L
    private var orderRevision=0L
    private var moveAvailable=emptyList<String>()
    private data class ListKey(val kind:String,val category:String,val state:Long,val order:Long,val draft:List<String>?)
    private val browseLists=object:LinkedHashMap<ListKey,List<MediaEntry>>(8,0.75f,true){
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<ListKey,List<MediaEntry>>?)=size>8
    }
    private val pendingLists=mutableSetOf<ListKey>()
    private fun invalidateBrowseIndex(){
        indexSerial++;indexPending=false;browseIndex=null;indexedSnapshot=null;indexedRepository=null
        browseLists.clear();pendingLists.clear();currentList=emptyList()
    }
    private fun indexReady():Boolean = indexedSnapshot===snapshot && indexedRepository===repository &&
        indexedRevision==(if(testMode)0L else repository.visibilityRevision) && browseIndex!=null
    private fun ensureBrowseIndex():Boolean {
        if(indexReady())return true
        if(indexPending)return false
        browseLists.clear();pendingLists.clear();currentList=emptyList()
        val source=snapshot?:return false
        val target=repository
        val serial=++indexSerial
        indexPending=true
        val work={
            val visibility=if(testMode)null else target.visibility()
            val built=BrowseIndex(source,{visibility?.allows(it)!=false},
                {visibility?.policy?.allows(it.kind,listOf(it.id))!=false})
            Triple(built,visibility?.revision?:0L,serial)
        }
        val install:(Triple<BrowseIndex,Long,Int>)->Unit={ (built,revision,ticket)->
            if(ticket==indexSerial){
                indexPending=false
                if(!closed && snapshot===source && repository===target && (testMode||target.visibilityRevision==revision)){
                    browseIndex=built;indexedSnapshot=source;indexedRepository=target;indexedRevision=revision
                    browseLists.clear();pendingLists.clear()
                    if(moving!=null && !movingCategories)moveAvailable=built.select(mode,category,
                        if(category=="favorites")favorites.toSet() else emptySet(),recents.toSet()).map{it.id}
                    if(!testMode)redrawBrowsePage()
                }else if(!closed)ensureBrowseIndex()
            }
        }
        if(testMode)install(work()) else worker.execute{
            val result=runCatching{work()}
            main.post{result.onSuccess(install).onFailure{if(serial==indexSerial){indexPending=false;toast("Catalogue unavailable. Please retry.")}}}
        }
        return indexReady()
    }
    private fun redrawBrowsePage(){
        if(full)return
        when(screen.page){
            "home"->screen.home()
            "categories"->browse("live",true)
            "live","movies","series","catalogue"->browse(mode,categoryOnlyView)
        }
    }
    private var closed=false
    private var busy=false
    private var generation=0
    private var mode="live"
    private var category=""
    private var offset=0
    private var catOffset=0
    private var nextCatFocus:Int?=null
    private var nextCardFocus:Int?=null
    private var categoryOnlyView=false
    private val mediaOrder=MediaOrder(context.getSharedPreferences("media-order-v1",0))
    private val sortPrefs=context.getSharedPreferences("media-sort-v1",0)
    private fun sortKey(kind:String):String {
        val scope=orderScope(false).take(2)+kind
        val bytes=java.security.MessageDigest.getInstance("SHA-256").digest(org.json.JSONArray(scope).toString().toByteArray())
        return "sort_"+bytes.joinToString(""){"%02x".format(it)}
    }
    private fun sortMode(kind:String)=sortPrefs.getString(sortKey(kind),"default")?:"default"
    private fun sortLabel(kind:String)=when(sortMode(kind)){"year"->"السنة: الأحدث";"newest"->"الإضافات الأحدث";"popular"->"الأكثر مشاهدة";else->"ترتيب افتراضي"}
    private fun sortMedia(values:List<MediaEntry>,kind:String):List<MediaEntry> = MediaSort.sort(values,kind,sortMode(kind))
    private fun showSortOptions(kind:String){
        if(kind=="live")return
        val choices=arrayOf("ترتيب افتراضي","سنة الإصدار · الأحدث أولاً","الإضافات الأحدث أولاً","الأكثر مشاهدة")
        PremiumDialogs.builder(context).setTitle("ترتيب ${if(kind=="movie")"الأفلام" else "المسلسلات"}").setItems(choices){_,which->
            val value=listOf("default","year","newest","popular")[which]
            if(value=="popular" && browseIndex?.hasSortData(kind,"popular") != true){
                toast("المصدر ما بيوفر بيانات المشاهدات؛ ما في ترتيب شعبية موثوق.");return@setItems
            }
            if(value=="year" && browseIndex?.hasSortData(kind,"year") != true){
                toast("المصدر ما بيوفر سنة إصدار للمحتوى؛ ما في ترتيب سنة موثوق.");return@setItems
            }
            if(value=="newest" && browseIndex?.hasSortData(kind,"newest") != true){
                toast("المصدر ما بيوفر تاريخ الإضافة؛ ما في ترتيب أحدث موثوق.");return@setItems
            }
            sortPrefs.edit().putString(sortKey(kind),value).apply();orderRevision++;browseLists.clear();browse(kind,categoryOnlyView)
        }.show()
    }
    private data class MoveTarget(val categoryRow:Boolean,val id:String)
    private val moveRows=mutableMapOf<View,MoveTarget>()
    private var moving:MediaMove?=null
    private var movingCategories=false
    private var heldOk:Int?=null
    private var pendingSave=false
    private var pendingMove:MoveTarget?=null
    private var pendingClick:View?=null
    private var longStarted=false
    private val longOk=Runnable {
        val target=pendingMove
        if(heldOk!=null && target!=null && moving==null && pendingClick?.hasFocus()==true){
            longStarted=true;showItemMenu(target)
        }
    }
    private fun orderScope(categories:Boolean):List<String> {
        val login=runCatching{repository.login()}.getOrNull()
        // Credentials are used only as an in-memory scope input, then hashed by MediaOrder.
        val account=org.json.JSONArray(listOf(login?.server,login?.username,login?.m3uUrl,
            if(login==null)snapshot?.name else "")).toString()
        return listOf(if(panelSelected)"panel" else "manual",account,mode,
            if(categories)"categories" else "channels",if(categories)"" else category)
    }
    private fun <T> ordered(values:List<T>,categories:Boolean,id:(T)->String):List<T> {
        val byId=values.associateBy(id)
        val scope=orderScope(categories)
        val ids=if(moving?.scope==scope)moving!!.ids(values.map(id)) else mediaOrder.ids(scope,values.map(id))
        return ids.mapNotNull{byId[it]}
    }
    private fun allCategories()=ordered(listOf(MediaCategory("","All",mode),MediaCategory("favorites","Favorites",mode),MediaCategory("recent","Recently viewed",mode))+kindCategories(),true){it.id}
    private fun moveIds(categories:Boolean):List<String> {
        val move=moving
        return if(move!=null && !categories && !movingCategories)move.ids(moveAvailable)
            else if(categories)allCategories().map{it.id} else entries().map{it.id}
    }
    private fun bindMove(view:View,categories:Boolean,id:String) {
        val target=MoveTarget(categories,id);moveRows[view]=target
        view.setOnLongClickListener{longStarted=true;showItemMenu(target);true}
        if(moving?.id==id && movingCategories==categories){
            view.contentDescription="Moving "+view.contentDescription+". Up or Down to move, OK to save, Back to cancel."
            (view as? TextView)?.let{it.text="↕ "+it.text}
        }
    }
    private fun showItemMenu(target:MoveTarget){
        val scope=orderScope(target.categoryRow)
        val entry=if(target.categoryRow)null else currentList.firstOrNull{it.id==target.id}
        val labels=mutableListOf("نقل")
        if(entry!=null)labels.add(if(identity(entry) in favorites)"احذف من المفضلة" else "أضف إلى المفضلة")
        val menu=PremiumDialogs.builder(context).setTitle("خيارات العنصر").setItems(labels.toTypedArray()){_,which->
            clearMoveInput()
            if(scope!=orderScope(target.categoryRow))return@setItems
            if(which==0)beginMove(target)
            else if(entry!=null){
                if(!favorites.add(identity(entry)))favorites.remove(identity(entry))
                saveState();browse(mode,categoryOnlyView)
            }
        }.create()
        // The dialog owns the window as soon as it opens. Consume the initiating
        // hold's remaining repeats/release there too, not just in the screen.
        menu.setOnKeyListener{_,key,event->
            if(heldOk==key){
                if(event.action==KeyEvent.ACTION_UP)clearMoveInput()
                true
            }else false
        }
        menu.show()
        menu.window?.decorView?.layoutDirection=View.LAYOUT_DIRECTION_LTR
    }
    private fun beginMove(target:MoveTarget){
        if(moving!=null)return
        movingCategories=target.categoryRow
        moveAvailable=moveIds(target.categoryRow)
        moving=MediaMove(orderScope(target.categoryRow),target.id,moveAvailable)
        renderMove()
    }
    private fun renderMove(){
        val move=moving?:return
        val at=moveIds(movingCategories).indexOf(move.id)
        if(movingCategories){
            if(at>=0){catOffset=catOffset.coerceIn(maxOf(0,at-(if(atlas)Atlas.CAT_PAGE-1 else 9)),at);nextCatFocus=at-catOffset}
        }else if(at>=0){
            offset=if(atlas)(at/Atlas.LIVE_PAGE)*Atlas.LIVE_PAGE else offset.coerceIn(maxOf(0,at-11),at);nextCardFocus=at-offset
        }
        browse(mode,categoryOnlyView)
    }
    private fun finishMove(save:Boolean){
        val move=moving?:return
        val categories=movingCategories
        val focusId=move.id
        if(save && !mediaOrder.save(move.scope,move.ids(moveIds(categories)))){
            toast("Could not save order. Try again.");return
        }
        moving=null
        orderRevision++;browseLists.clear()
        val at=moveIds(categories).indexOf(focusId)
        if(categories && at>=0){catOffset=catOffset.coerceIn(maxOf(0,at-(if(atlas)Atlas.CAT_PAGE-1 else 9)),at);nextCatFocus=at-catOffset}
        else if(at>=0){offset=if(atlas)(at/Atlas.LIVE_PAGE)*Atlas.LIVE_PAGE else offset.coerceIn(maxOf(0,at-11),at);nextCardFocus=at-offset}
        browse(mode,categoryOnlyView)
    }
    private fun clearMoveInput(){main.removeCallbacks(longOk);pendingMove=null;pendingClick=null;heldOk=null;longStarted=false;pendingSave=false}
    private var selected:MediaEntry?=null
    private var episodeList=emptyList<MediaEntry>()
    private var season=0
    private var seasonOffset=0
    private var nextSeasonFocus:Int?=null
    private var nextEpisodeFocus:Int?=null
    private var detailGeneration=0
    private var episodeOffset=0
    private var full=false
    private var fullscreenControls:FullscreenControls?=null
    private var fullscreenFavoriteItem:MediaEntry?=null
    private var statusView:TextView?=null
    private fun statusCopy(message:String)=when(message){
        "Loading stream…", "Buffering…"->local("Loading stream…","جارٍ تحميل البث…")
        "Playback ended"->local(message,"انتهى البث")
        "Unable to play this stream. Check connection or choose another item."->local(message,"تعذّر تشغيل البث. تحقّق من الاتصال أو اختر محتوى آخر.")
        "Stream unavailable. Check playlist settings."->local(message,"البث غير متاح. تحقّق من إعدادات القائمة.")
        else->message
    }
    private fun bindStatus(view:TextView){statusView=view;renderStatus(playback.statusMessage)}
    private fun renderStatus(message:String){statusView?.apply{
        val copy=statusCopy(message)
        if(text.toString()!=copy)text=copy
        visibility=if(copy.isEmpty())View.INVISIBLE else View.VISIBLE
    }}

    private var stage:Stage?=null
    private val pictures=mutableListOf<ImageView>()
    var imageHttpAllowed=false; private set
    private var currentList=emptyList<MediaEntry>()
    private var favoriteScope=""
    private var favoriteSnapshot:ProviderSnapshot?=null
    private var favoriteIds=mutableSetOf<String>()
    private var favoriteKeyScope:List<String>?=null
    private var favoriteKeyValue=""
    private fun favoriteKey():String {
        val scope=orderScope(false).take(2)
        if(scope==favoriteKeyScope)return favoriteKeyValue
        val bytes=java.security.MessageDigest.getInstance("SHA-256").digest(org.json.JSONArray(scope).toString().toByteArray())
        favoriteKeyScope=scope
        favoriteKeyValue="favorites-"+bytes.joinToString(""){"%02x".format(it)}
        return favoriteKeyValue
    }
    private val favorites:MutableSet<String> get(){
        val key=favoriteKey()
        if(key!=favoriteScope){favoriteScope=key;favoriteSnapshot=null;favoriteIds=loadSet(key)}
        val current=snapshot
        val state=context.getSharedPreferences("media-state",0)
        if(current!=null && state.contains("favorites")){
            favoriteIds.addAll(loadSet("favorites"))
            val valid=current.entries.mapTo(HashSet()){identity(it)}
            favoriteIds.retainAll(valid)
            state.edit().putStringSet(key,favoriteIds.toSet()).remove("favorites").commit()
        }
        if(current!=null && current!==favoriteSnapshot){
            favoriteSnapshot=current
            val valid=current.entries.mapTo(HashSet()){identity(it)}
            if(favoriteIds.retainAll(valid))context.getSharedPreferences("media-state",0).edit().putStringSet(key,favoriteIds.toSet()).apply()
        }
        return favoriteIds
    }
    private var recents=loadSet("recent")
    private fun playbackScope()=orderScope(false).take(2).joinToString("|")
    private fun progressStore()=PlaybackProgressStore(context,playbackScope())
    private fun settingKey(name:String):String {
        val bytes=java.security.MessageDigest.getInstance("SHA-256").digest(playbackScope().toByteArray())
        return name+"_"+bytes.joinToString(""){"%02x".format(it)}
    }
    private fun autoPlayNextEnabled()=context.getSharedPreferences("series-playback-settings-v1",0).getBoolean(settingKey("autoplay_next"),true)
    private fun toggleAutoPlayNext(){
        val prefs=context.getSharedPreferences("series-playback-settings-v1",0)
        prefs.edit().putBoolean(settingKey("autoplay_next"),!autoPlayNextEnabled()).apply()
        renderEpisodes()
    }
    private var endedPlaybackKey=""
    private fun onPlaybackProgress(item:MediaEntry,position:Long,duration:Long,ended:Boolean){
        if(ended){
            progressStore().clear(item)
            val key=identity(item)+":"+item.season
            if(key==endedPlaybackKey)return
            endedPlaybackKey=key
            if(item.kind=="episode" && autoPlayNextEnabled() && selected?.kind=="series"){
                val at=episodeList.indexOfFirst{it.id==item.id && it.season==item.season}
                val next=episodeList.getOrNull(at+1)
                if(at>=0 && next!=null){
                    recents.add(identity(next));saveState()
                    playChecked(next)
                    if(full){if(!refreshFullscreen())fullscreen()} else renderEpisodes()
                }
            }
        } else progressStore().save(item,position,duration)
    }
    val playback=PlaybackSession(context,{repository},{message->renderStatus(message)},
        progressChanged={item,position,duration,ended->onPlaybackProgress(item,position,duration,ended)},
        seriesScope={selected?.takeIf{it.kind=="series"}?.id})
    private val panelNetwork=Executors.newSingleThreadExecutor()
    private val panelLoads=Executors.newSingleThreadExecutor()
    private val panel by lazy { PanelIntegration(
        com.alaa.universe.panel.KeystorePanelStore(context),
        com.alaa.universe.panel.HttpsPanelTransport(),panelRepository,
        java.util.concurrent.Executor { panelLoads.execute(it) },
        java.util.concurrent.Executor { main.post(it) },
        changed={value,message->handlePanelChange(value,message)},stopped={if(panelSelected){generation++;detailGeneration++;playback.stop();snapshot=null
            pictures.forEach{com.bumptech.glide.Glide.with(context).clear(it)};pictures.clear()
            com.bumptech.glide.Glide.get(context).clearMemory()
        }},network=panelNetwork
    ) }
    private fun updatePanelProgress(message:String?) {
        if(message==null || !foreground || closed) {
            panelProgressView?.let{screen.removeView(it)}
            panelProgressView=null
            return
        }
        val view=panelProgressView ?: PremiumDialogs.text(context,message,14f).apply {
            setPadding(18,9,18,9);isFocusable=false;isClickable=false
            background=PremiumDialogs.surface(context,0xff111629.toInt(),0xff6c5833.toInt())
            panelProgressView=this
        }
        if(view.text.toString()!=message)view.text=message
        if(view.parent==null)screen.addView(view,FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM or Gravity.END).apply {
            val gap=PremiumDialogs.dp(context,16);bottomMargin=gap;marginEnd=gap
        })
    }
    private fun handlePanelChange(value:ProviderSnapshot?,message:String){
            if(closed)return
            val assignment=panel.remoteAssignment
            val remoteUpdate=panel.ownsProvider && assignment!=shownRemoteAssignment
            if(manualOverrideAt!=null && (!remoteUpdate || manualOverrideAt==assignment))return
            if(manualConnecting){deferredPanelUpdate=true;return}
            if(remoteUpdate){
                manualOverrideAt=null
                shownRemoteAssignment=assignment
                connectDialog?.dismiss()
            }
            run{
                val selectedNow=panel.ownsProvider
                if(selectedNow || panelSelected){
                    val openChannels=selectedNow && value!=null && (connectDialog?.isShowing==true || !panelSelected || snapshot==null)
                    if(selectedNow && value!=null && value===snapshot && !openChannels)return
                    moving=null;clearMoveInput();full=false;playback.stop()
                    generation++;detailGeneration++;busy=false
                    panelSelected=selectedNow
                    snapshot=if(selectedNow)value else runCatching{manualRepository.cached()}.getOrNull()
                    if(selectedNow && value!=null){
                        val valid=value.entries.mapTo(HashSet()){identity(it)}
                        recents.retainAll(valid);saveState()
                    }
                    imageHttpAllowed=runCatching{repository.login()?.allowHttp==true}.getOrDefault(false)
                    episodeList=emptyList();selected=null;currentList=emptyList()
                    if(!closed){
                        if(openChannels){
                            connectDialog?.dismiss()
                            screen.home()
                            screen.categories()
                            // Phone zero-tap activation lands on the channel list itself (no autoplay).
                            if(PhoneInput.enabled(context))screen.live()
                        }else screen.home()
                    }
                    if(selectedNow && panel.isLoading())updatePanelProgress(message)
                    else {
                        updatePanelProgress(null)
                        if(foreground && selectedNow && message.startsWith("Active · "))toast(message.removePrefix("Active · "))
                    }
                }
            }
    }
    private var foreground=false
    private val panelTick=object:Runnable {
        override fun run(){
            if(closed||!foreground||testMode)return
            if(panel.tick() && panelSelected && panel.isLoading())updatePanelProgress(panel.status)
            else updatePanelProgress(null)
            main.postDelayed(this,1000)
        }
    }
    private val panelPoll=object:Runnable {
        override fun run(){
            if(closed||!foreground||testMode)return
            panel.open(5_000)
            main.postDelayed(this,5_000)
        }
    }
    fun panelSummary():String = if(testMode)"Device code unavailable" else
        "Device code  "+panel.code.ifBlank{"Preparing…"}+"\n"+panel.status
    var testMode=false
    private fun loadSet(key:String)=context.getSharedPreferences("media-state",0).getStringSet(key,emptySet())!!.toMutableSet()
    private fun identity(e:MediaEntry)=e.kind+":"+e.id
    private fun saveState(){stateRevision++;browseLists.keys.removeAll{it.category=="favorites"||it.category=="recent"};context.getSharedPreferences("media-state",0).edit().putStringSet(favoriteKey(),favorites.toSet()).putStringSet("recent",recents).apply()}
    fun start(){
        if(testMode||closed)return
        foreground=true
        panel.tick()
        main.removeCallbacks(panelTick);main.post(panelTick)
        main.removeCallbacks(panelPoll);main.post(panelPoll)
        val startToken=generation
        worker.execute {
            val cached=runCatching{manualRepository.cached()}.getOrNull()
            val http=runCatching{repository.login()?.allowHttp==true}.getOrDefault(false)
            main.post{if(!closed&&startToken==generation&&!panelSelected){snapshot=cached;imageHttpAllowed=http;redrawBrowsePage();refresh(false)}}
        }
    }
    fun refresh(notify:Boolean=true) {
        if(testMode||busy||closed)return
        if(panelSelected){
            // Refresh secure policy before starting provider work, never bypass panel hides.
            if(panelRepository.login()==null){
                if(notify)panel.retryFailedImport() else panel.open(5_000)
                return
            }
            panel.open(5_000)
        }
        val target=repository
        if(target.login()==null) {
            panel.open(5_000)
            return
        }
        busy=true
        val token=generation
        worker.execute {
            val result=runCatching{target.refresh(loadAllCategories=target!==panelRepository)}
            main.post {
                busy=false
                if(!closed&&token==generation){
                    result.onSuccess{snapshot=it;redrawBrowsePage();if(notify)toast("Playlist updated")}
                    result.onFailure { error ->
                        if(notify) toast(if(error is ProviderFailure) error.message.orEmpty() else "Refresh failed. Saved playlist remains available.")
                    }
                }
            }
        }
    }
    private fun toast(value:String){PremiumDialogs.toast(context,value,true)}
    private var playlistDialog:AlertDialog?=null // Compatibility for remote-import integration checks.
    private var connectDialog:AlertDialog?=null
    fun loginDialog(){
        connectDialog?.takeIf{it.isShowing}?.let{return}
        if(busy){toast("Playlist is updating");return}
        val phone=PhoneInput.enabled(context)
        val ar=atlas||screen.arabic||harak
        fun L(en:String,arb:String)=if(ar)arb else en
        val root=LinearLayout(context).apply{
            orientation=LinearLayout.VERTICAL
            if(atlas)layoutDirection=View.LAYOUT_DIRECTION_LTR
            setPadding(PremiumDialogs.dp(context,24),PremiumDialogs.dp(context,6),PremiumDialogs.dp(context,24),PremiumDialogs.dp(context,8))
            if(atlas&&!phone)background=PremiumDialogs.surface(context,0xff111629.toInt(),0xff6c5833.toInt())
        }
        val device=LinearLayout(context).apply{
            orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
            if(phone)setPadding(PremiumDialogs.dp(context,10),PremiumDialogs.dp(context,3),PremiumDialogs.dp(context,6),PremiumDialogs.dp(context,3)) else setPadding(12,8,12,8)
            background=PremiumDialogs.surface(context,if(atlas)0xff171d34.toInt() else 0xff1a2433.toInt(),if(atlas)0xff68552f.toInt() else 0x334f6077)
        }
        fun summary():String {
            if(!ar||testMode)return if(phone)panelSummary().replace("\n","  ·  ") else panelSummary()
            val state=when(panel.status){"Waiting for activation"->"بانتظار التفعيل";"Connect to the internet to restore pairing"->"اتصل بالإنترنت لاستعادة الربط";"Connecting playlist"->"جاري تحميل القائمة";"Active"->"مفعّل";"Subscription expired"->"انتهى الاشتراك";"Subscription unavailable"->"الاشتراك غير متاح";else->"جاري التحديث"}
            return "رمز الجهاز  "+panel.code.ifBlank{"…"}+"  ·  "+state
        }
        val deviceStatus=PremiumDialogs.text(context,summary(),if(phone)12f else 13f).apply{if(phone){setPadding(0,0,0,0);maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END;layoutDirection=View.LAYOUT_DIRECTION_LTR;textDirection=View.TEXT_DIRECTION_FIRST_STRONG}}
        device.addView(deviceStatus,LinearLayout.LayoutParams(0,-2,1f))
        val copyBtn=PremiumDialogs.button(context,L("Copy","نسخ")) copy@{
            val code=if(testMode) "" else panel.code
            if(code.isBlank()){toast(L("Device code unavailable","رمز الجهاز غير متاح بعد"));return@copy}
            (context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                .setPrimaryClip(android.content.ClipData.newPlainText("Device code",code))
            toast(L("Device code copied","تم نسخ رمز الجهاز"))
        }
        if(phone){copyBtn.minimumHeight=0;copyBtn.minHeight=0;copyBtn.textSize=12f;copyBtn.setPadding(PremiumDialogs.dp(context,12),0,PremiumDialogs.dp(context,12),0);device.addView(copyBtn,LinearLayout.LayoutParams(-2,PremiumDialogs.dp(context,32)))}else device.addView(copyBtn)
        root.addView(device)
        root.addView(PremiumDialogs.text(context,L("Playlist source","مصدر القنوات"),14f).apply{
            if(atlas){setTextColor(0xffe9bd70.toInt());setTypeface(android.graphics.Typeface.DEFAULT_BOLD);gravity=Gravity.LEFT or Gravity.CENTER_VERTICAL}
        })
        val tabs=LinearLayout(context).apply{
            orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
            setPadding(PremiumDialogs.dp(context,8),PremiumDialogs.dp(context,if(phone)3 else 8),PremiumDialogs.dp(context,8),PremiumDialogs.dp(context,if(phone)3 else 8))
            background=PremiumDialogs.surface(context,if(atlas)0xff0c1020.toInt() else 0xff151e2d.toInt(),if(atlas)0xff56482d.toInt() else 0x334f6077)
        }
        root.addView(tabs,LinearLayout.LayoutParams(-1,PremiumDialogs.dp(context,if(phone)38 else 76)).apply{bottomMargin=PremiumDialogs.dp(context,if(phone)6 else 12)})
        val xtream=LinearLayout(context).apply{orientation=LinearLayout.VERTICAL}
        val m3uGroup=LinearLayout(context).apply{orientation=LinearLayout.VERTICAL;visibility=View.GONE}
        fun field(parent:LinearLayout,label:String,hint:String,password:Boolean=false):EditText {
            if(!phone)parent.addView(PremiumDialogs.text(context,label,13f).apply{if(atlas){gravity=Gravity.LEFT;textDirection=View.TEXT_DIRECTION_FIRST_STRONG}})
            return EditText(context).apply{
                this.hint=if(phone&&!hint.contains("playlist.m3u"))label else hint;contentDescription=label;setSingleLine(true);textSize=if(phone)14f else 16f;setTextColor(Color.WHITE);setHintTextColor(0xffadbcd1.toInt())
                inputType=if(password)InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                typeface=android.graphics.Typeface.create("sans-serif",0);textDirection=if(atlas&&parent===root)View.TEXT_DIRECTION_FIRST_STRONG else View.TEXT_DIRECTION_LTR
                if(atlas)gravity=Gravity.LEFT or Gravity.CENTER_VERTICAL
                val icon=context.getDrawable(if(password)android.R.drawable.ic_lock_lock else android.R.drawable.ic_menu_edit)?.mutate()?.apply{setTint(PremiumDialogs.accent(context));setBounds(0,0,PremiumDialogs.dp(context,18),PremiumDialogs.dp(context,18))}
                setCompoundDrawablesRelative(icon,null,null,null);compoundDrawablePadding=PremiumDialogs.dp(context,if(phone)8 else 12)
                background=if(atlas)PremiumDialogs.surface(context,0xff11182a.toInt(),0xff514a3e.toInt()) else PremiumDialogs.focus(context)
                setPadding(16,if(phone)4 else 8,16,if(phone)4 else 8);minimumHeight=PremiumDialogs.dp(context,if(phone)38 else 48)
                importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                parent.addView(this,LinearLayout.LayoutParams(-1,PremiumDialogs.dp(context,if(phone)38 else 48)).apply{if(phone)bottomMargin=PremiumDialogs.dp(context,6)})
            }
        }
        val gridL=LinearLayout(context).apply{orientation=LinearLayout.VERTICAL};val gridR=LinearLayout(context).apply{orientation=LinearLayout.VERTICAL}
        if(phone){
            val rowA=LinearLayout(context).apply{orientation=LinearLayout.HORIZONTAL;layoutDirection=View.LAYOUT_DIRECTION_LTR}
            rowA.addView(gridL,LinearLayout.LayoutParams(0,-2,1f).apply{marginEnd=PremiumDialogs.dp(context,8)});rowA.addView(gridR,LinearLayout.LayoutParams(0,-2,1f))
            root.addView(rowA);root.addView(xtream);root.addView(m3uGroup)
        }
        val name=field(if(phone)gridL else root,L("Playlist name","اسم القائمة"),"My playlist")
        if(!phone){root.addView(xtream);root.addView(m3uGroup)}
        val server=field(if(phone)gridR else xtream,L("Server address","عنوان الخادم"),"https://provider.example")
        val credParent:LinearLayout;val credParent2:LinearLayout
        if(phone){
            val row=LinearLayout(context).apply{orientation=LinearLayout.HORIZONTAL;layoutDirection=View.LAYOUT_DIRECTION_LTR}
            credParent=LinearLayout(context).apply{orientation=LinearLayout.VERTICAL};credParent2=LinearLayout(context).apply{orientation=LinearLayout.VERTICAL}
            row.addView(credParent,LinearLayout.LayoutParams(0,-2,1f).apply{marginEnd=PremiumDialogs.dp(context,8)});row.addView(credParent2,LinearLayout.LayoutParams(0,-2,1f))
            xtream.addView(row)
        }else{credParent=xtream;credParent2=xtream}
        val username=field(credParent,L("Username","اسم المستخدم"),"Your username")
        val password=field(credParent2,L("Password","كلمة المرور"),"Your password",true)
        val m3u=field(m3uGroup,L("M3U playlist URL","رابط قائمة M3U"),"https://provider.example/playlist.m3u")
        val saved=manualRepository.login() // Remote credentials never prefill the manual form.
        saved?.let{name.setText(it.name);server.setText(it.server);username.setText(it.username);password.setText(it.password);m3u.setText(it.m3uUrl)}
        var useM3u=false;var serverRef:EditText?=server
        lateinit var xTab:Button;lateinit var mTab:Button
        fun select(m:Boolean){useM3u=m;xtream.visibility=if(m)View.GONE else View.VISIBLE;if(phone){gridR.visibility=if(m)View.GONE else View.VISIBLE;(gridL.layoutParams as LinearLayout.LayoutParams).apply{width=if(m)-1 else 0;weight=if(m)0f else 1f;marginEnd=if(m)0 else PremiumDialogs.dp(context,8)};gridL.requestLayout()};m3uGroup.visibility=if(m)View.VISIBLE else View.GONE
            xTab.text=(if(!m)"✓  " else "")+"Xtream"
            mTab.text=(if(m)"✓  " else "")+L("M3U URL","رابط M3U")
            xTab.isSelected=!m;mTab.isSelected=m
            if(atlas){
                xTab.setTextColor(if(m)0xffe5e9f4.toInt() else 0xff111629.toInt())
                mTab.setTextColor(if(m)0xff111629.toInt() else 0xffe5e9f4.toInt())
                xTab.background=PremiumDialogs.surface(context,if(m)0xff1b2541.toInt() else 0xffe9bd70.toInt(),0xffe9bd70.toInt())
                mTab.background=PremiumDialogs.surface(context,if(m)0xffe9bd70.toInt() else 0xff1b2541.toInt(),0xffe9bd70.toInt())
            }else{
                xTab.setTextColor(if(m)Color.WHITE else 0xff090e17.toInt());mTab.setTextColor(if(m)0xff090e17.toInt() else Color.WHITE)
                xTab.background=PremiumDialogs.focus(context,!m);mTab.background=PremiumDialogs.focus(context,m)
            }
        }
        xTab=PremiumDialogs.button(context,"Xtream",true){select(false)}
        mTab=PremiumDialogs.button(context,L("M3U URL","رابط M3U")){select(true)}
        tabs.addView(xTab,LinearLayout.LayoutParams(0,PremiumDialogs.dp(context,if(phone)32 else 56),1f).apply{marginEnd=8})
        tabs.addView(mTab,LinearLayout.LayoutParams(0,PremiumDialogs.dp(context,if(phone)32 else 56),1f))
        if(phone){listOf(xTab,mTab).forEach{it.minimumHeight=0;it.minHeight=0;it.textSize=13f;it.setPadding(PremiumDialogs.dp(context,8),0,PremiumDialogs.dp(context,8),0)}}
        select(saved?.m3uUrl?.isNotBlank()==true)
        val http=CheckBox(context).apply{isChecked=saved?.allowHttp==true;text=L("Allow insecure HTTP (credentials may be exposed)","السماح باتصال HTTP غير الآمن (قد يكشف بيانات الدخول)");textSize=12f;buttonTintList=android.content.res.ColorStateList.valueOf(PremiumDialogs.accent(context));root.addView(this)}
        val help=PremiumDialogs.text(context,L("Use HTTPS where supported. Credentials stay encrypted on this device.","استخدم HTTPS إذا كان متاحاً. تُحفظ بيانات الدخول مشفّرة على هذا الجهاز."),12f).apply{
            tag="playlist-connection-status"
            accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
            if(phone){visibility=View.GONE;setPadding(0,PremiumDialogs.dp(context,3),0,PremiumDialogs.dp(context,5))}
        }
        root.addView(help)
        if(saved!=null&&!phone)root.addView(PremiumDialogs.button(context,if(ar)"إزالة القائمة المحفوظة" else "Remove saved playlist",danger=true){confirmRemove()},LinearLayout.LayoutParams(-1,PremiumDialogs.dp(context,if(phone)40 else 48)))
        val scroll=ScrollView(context).apply{isFillViewport=false}
        var phonePos:Button?=null;var phoneNeg:Button?=null
        var fit:()->Unit={}
        val dialog:AlertDialog
        if(phone){
            // Compact centered card: fixed header + bounded scrolling form + fixed footer.
            val hdr=listOf(root.getChildAt(0),root.getChildAt(2));hdr.forEach{root.removeView(it)};root.removeViewAt(0)
            val pad=PremiumDialogs.dp(context,14)
            val card=LinearLayout(context).apply{orientation=LinearLayout.VERTICAL;layoutDirection=View.LAYOUT_DIRECTION_LTR;setPadding(pad,pad-4,pad,pad-2)}
            val titleView=PremiumDialogs.text(context,L("Connect playlist","ربط قائمة القنوات"),17f).apply{setTypeface(typeface,android.graphics.Typeface.BOLD);setTextColor(accent);gravity=Gravity.CENTER;setPadding(0,0,0,PremiumDialogs.dp(context,6));includeFontPadding=false}
            val titleRow=android.widget.FrameLayout(context)
            titleRow.addView(titleView,android.widget.FrameLayout.LayoutParams(-1,-2))
            if(saved!=null){
                val more=TextView(context).apply{text="⋮";textSize=20f;setTextColor(accent);gravity=Gravity.CENTER;contentDescription=L("More options","خيارات إضافية");setOnClickListener{v->android.widget.PopupMenu(context,v).apply{menu.add(L("Remove saved playlist","إزالة القائمة المحفوظة"));setOnMenuItemClickListener{confirmRemove();true}}.show()}}
                titleRow.addView(more,android.widget.FrameLayout.LayoutParams(PremiumDialogs.dp(context,40),PremiumDialogs.dp(context,32),Gravity.END or Gravity.CENTER_VERTICAL))
            }
            card.addView(titleRow)
            hdr.forEach{card.addView(it,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=PremiumDialogs.dp(context,6)})}
            root.setPadding(0,PremiumDialogs.dp(context,4),0,0)
            scroll.addView(root)
            card.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
            val footer=LinearLayout(context).apply{orientation=LinearLayout.HORIZONTAL;setPadding(0,PremiumDialogs.dp(context,8),0,0)}
            phoneNeg=PremiumDialogs.button(context,L("Cancel","إلغاء")){}.apply{minimumHeight=0;minHeight=0}
            phonePos=PremiumDialogs.button(context,L("Connect","ربط"),true){}.apply{minimumHeight=0;minHeight=0}
            footer.addView(phoneNeg,LinearLayout.LayoutParams(0,PremiumDialogs.dp(context,38),1f).apply{marginEnd=PremiumDialogs.dp(context,8)})
            footer.addView(phonePos,LinearLayout.LayoutParams(0,PremiumDialogs.dp(context,38),1f))
            card.addView(footer,LinearLayout.LayoutParams(-1,-2))
            dialog=PremiumDialogs.builder(context).setView(card).create()
            fit={
                val m=context.resources.displayMetrics
                val avail=m.heightPixels-PremiumDialogs.dp(context,40)
                val chrome=card.height-scroll.height
                dialog.window?.setLayout(minOf(PremiumDialogs.dp(context,440),(m.widthPixels*.92f).toInt()),minOf(avail,chrome+run{root.measure(View.MeasureSpec.makeMeasureSpec(minOf(PremiumDialogs.dp(context,440),(m.widthPixels*.92f).toInt())-2*PremiumDialogs.dp(context,14),View.MeasureSpec.EXACTLY),0);root.measuredHeight}+PremiumDialogs.dp(context,10)))
            }
        }else{
            scroll.addView(root)
            dialog=PremiumDialogs.builder(context).setTitle(L("Connect playlist","ربط قائمة القنوات")).setView(scroll).setNegativeButton(L("Cancel","إلغاء"),null)
                .setPositiveButton(L("Connect","ربط"),null).create()
        }
        fun pos():Button?=if(phone)phonePos else dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        fun neg():Button?=if(phone)phoneNeg else dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
        connectDialog=dialog
        playlistDialog=dialog
        var connecting=false
        fun showStatus(text:String,error:Boolean=false){
            help.visibility=View.VISIBLE
            help.setTextColor(if(error)0xffffaeb7.toInt() else 0xffe9edf6.toInt())
            if(help.text.toString()!=text)help.text=text
            if(error)help.post { if(dialog.isShowing) help.requestRectangleOnScreen(android.graphics.Rect(0,0,help.width,help.height),false) }
        }
        val activationTick=object:Runnable {
            override fun run(){
                if(!dialog.isShowing||closed||(!foreground&&!testMode))return
                if(!connecting)deviceStatus.text=summary()
                if(!testMode)panel.open(5_000)
                main.postDelayed(this,5000)
            }
        }
        fun finishManualAttempt(){
            connecting=false;busy=false;manualConnecting=false
            if(deferredPanelUpdate && !closed && !testMode){
                deferredPanelUpdate=false
                handlePanelChange(panelRepository.cached(),panel.status)
            }
        }
        dialog.setOnDismissListener{
            main.removeCallbacks(activationTick)
            if(connectDialog===dialog)connectDialog=null
            if(playlistDialog===dialog)playlistDialog=null
            if(connecting){manualRepository.cancelConnect();generation++;finishManualAttempt()}
        }
        dialog.setOnShowListener{PremiumDialogs.style(dialog);pos()!!.setOnClickListener{
            if(connecting)return@setOnClickListener
            val login=ProviderLogin(name.text.toString().trim().ifBlank{runCatching{java.net.URI(if(useM3u)m3u.text.toString().trim() else server.text.toString().trim()).host}.getOrNull()?:"Playlist"},if(useM3u)"" else server.text.toString().trim(),if(useM3u)"" else username.text.toString().trim(),if(useM3u)"" else password.text.toString(),if(useM3u)m3u.text.toString().trim() else "",http.isChecked)
            // Validate before switching away from any working playlist or starting network I/O.
            if(useM3u && login.m3uUrl.isBlank()){
                showStatus(L("Enter the M3U playlist URL.","أدخل رابط قائمة M3U."),true);return@setOnClickListener
            }
            try { ProviderRepository.validateLogin(login) } catch(error:IllegalArgumentException){
                val message=when(error.message){
                    "Credentials required."->L("Enter the username and password.","أدخل اسم المستخدم وكلمة المرور.")
                    "Server URL must not contain a query."->L("Enter the server address without query parameters.","أدخل عنوان الخادم بدون معاملات الرابط.")
                    else->L("Check the playlist URL or server address. Use HTTPS when available.","تحقّق من رابط القائمة أو عنوان الخادم. استخدم HTTPS إن كان متاحاً.")
                }
                showStatus(message,true);return@setOnClickListener
            }
            connecting=true
            manualOverrideAt=if(testMode)0L else panel.remoteAssignment
            manualConnecting=true
            updatePanelProgress(null)
            if(panelSelected){playback.stop();panelSelected=false;generation++;detailGeneration++;snapshot=null}
            busy=true;showStatus(L("Connecting…","جارٍ الاتصال…"));pos()!!.isEnabled=false
            val target=repository
            val started=android.os.SystemClock.elapsedRealtime()
            val progressTick=object:Runnable {
                override fun run() {
                    if(!connecting || !dialog.isShowing)return
                    val seconds=(android.os.SystemClock.elapsedRealtime()-started)/1000
                    val progress=target.progress
                    if(ar)showStatus(when {
                        progress.startsWith("Saving ")->"جارٍ حفظ القائمة…"
                        progress.startsWith("Reading playlist")||progress.startsWith("Loading ")->"جارٍ تحميل القنوات…"
                        else->"جارٍ الاتصال بالخادم…"
                    }) else showStatus(progress.takeUnless{it.startsWith("Ready")} ?: "Connecting…")
                    if(seconds >= if(login.m3uUrl.isNotBlank()) 605 else 95){target.cancelConnect();generation++;finishManualAttempt();showStatus(L("Connection timed out. Please retry.","انتهت مهلة الاتصال. حاول مجدداً."),true);pos()!!.isEnabled=true;return}
                    main.postDelayed(this,500)
                }
            }
            main.post(progressTick)
            val token=generation
            Thread({
                val result=runCatching{target.connect(login)}
                main.post{
                    if(!closed&&generation==token&&connecting){
                        result.onSuccess{
                            finishManualAttempt()
                            snapshot=it;imageHttpAllowed=login.allowHttp;recents.clear();saveState()
                            password.text.clear();m3u.text.clear();dialog.dismiss();screen.home()
                        }
                        result.onFailure{error->
                            val message=error.message.orEmpty()
                            showStatus(if(!ar)message.ifBlank{"Connection failed."} else when {
                                error is ProviderHttpFailure->"رفض خادم القائمة الطلب (HTTP ${error.status}). تحقّق من الرابط أو تواصل مع المزوّد."
                                message.startsWith("Invalid provider URL")->"تحقّق من رابط القائمة أو عنوان الخادم. استخدم HTTPS إن كان متاحاً."
                                message=="Credentials required."->"أدخل اسم المستخدم وكلمة المرور."
                                message.startsWith("The server TLS certificate")->"تعذّر التحقّق من شهادة أمان الخادم. تواصل مع المزوّد."
                                message.startsWith("Playlist has no supported streams")->"ما في قنوات قابلة للتشغيل في القائمة. تأكّد من روابط البث مع المزوّد."
                                message.startsWith("The server did not return")->"الخادم لم يُرجع قائمة M3U. تحقّق من الرابط."
                                message.contains("timed out")->"انتهت مهلة الاتصال. حاول مجدداً."
                                message.startsWith("Server hostname")->"لم يتم العثور على الخادم. تحقّق من الرابط والاتصال."
                                else->"تعذّر ربط القائمة. تحقّق من الاتصال وبيانات المزوّد وحاول مجدداً."
                            },true)
                            pos()!!.isEnabled=true;finishManualAttempt()
                        }
                    }
                }
            },"playlist-connect").start()
        }}
        fun cancelManualAttempt(){if(connecting){manualRepository.cancelConnect();generation++;finishManualAttempt()}}
        dialog.setOnCancelListener{cancelManualAttempt()}
        dialog.show()
        if(atlas&&!phone)dialog.window?.let{window->
            val metrics=context.resources.displayMetrics
            val width=minOf(PremiumDialogs.dp(context,1360),(metrics.widthPixels*.94f).toInt())
            window.setLayout(width,WindowManager.LayoutParams.WRAP_CONTENT)
            window.setBackgroundDrawable(PremiumDialogs.surface(context,0xff111629.toInt(),0xff80683d.toInt()))
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.apply{
                setTextColor(0xff111629.toInt());background=PremiumDialogs.surface(context,0xffe9bd70.toInt(),0xffe9bd70.toInt())
            }
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.apply{
                setTextColor(0xffe9bd70.toInt());background=PremiumDialogs.surface(context,0xff1b2541.toInt(),0xff6c5833.toInt())
            }
        }
        if(phone)dialog.window?.let{window->
            val metrics=context.resources.displayMetrics
            window.setLayout(minOf(PremiumDialogs.dp(context,440),(metrics.widthPixels*.92f).toInt()),metrics.heightPixels-PremiumDialogs.dp(context,40))
            window.decorView.layoutDirection=View.LAYOUT_DIRECTION_LTR
            window.decorView.post{fit()}
            root.addOnLayoutChangeListener{_,_,_,_,_,_,_,_,_->window.decorView.post{fit()}}
        }
        main.post(activationTick)
        neg()?.setOnClickListener{cancelManualAttempt();dialog.dismiss()}
        if(atlas)dialog.window?.decorView?.layoutDirection=View.LAYOUT_DIRECTION_LTR
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }
    private fun confirmRemove(){
        val ar=screen.arabic||(PhoneInput.enabled(context)&&harak);fun L(en:String,arb:String)=if(ar)arb else en
        PremiumDialogs.builder(context).setTitle(L("Remove this playlist?","إزالة هذه القائمة؟"))
            .setMessage(L("This deletes saved credentials and private cached lists from this device. You will need to enter the login again.","سيتم حذف بيانات الدخول المحفوظة والقوائم المخزنة من هذا الجهاز. ستحتاج إلى إدخال بيانات الدخول من جديد."))
            .setNegativeButton(L("Cancel","إلغاء"),null).setPositiveButton(L("Remove","إزالة")){_,_->
                generation++;playback.stop();snapshot=null;favorites.clear();recents.clear();saveState()
                worker.execute{repository.clear()}
                screen.home()
            }.show()
    }
    fun requireConnection():Boolean {if(snapshot!=null)return true;loginDialog();return false}
    private val harak get()=screen.theme=="harak"
    private val atlas get()=screen.theme==Atlas.ID
    private val cine get()=screen.cineData!=null
    private fun cineDef()=screen.cineData
    private fun local(en:String, ar:String)=if(harak||atlas||cine||screen.arabic)ar else en
    private val accent get():Int=CineThemes.def(screen.theme)?.accent ?: when(screen.theme){Atlas.ID->Atlas.mint;"graphite"->0xff7fe7ff.toInt();"aurora"->0xffd3b5ff.toInt();"harak"->Harak.GOLD;"red"->0xffe50914.toInt();"gold"->0xffd8b602.toInt();else->0xff518df4.toInt()}
    private fun reset(){
        channelOverlay=null
        fullscreenControls=null
        hiddenRemoteKeys.clear()
        fullscreenClick=null
        moveRows.clear()
        pictures.forEach{com.bumptech.glide.Glide.with(context).clear(it)};pictures.clear()
        screen.removeAllViews()
        stage=Stage(context).also{it.theme=screen.theme;screen.addView(it,FrameLayout.LayoutParams(-1,-1))}
        statusView=null
    }
    private fun text(s:String,x:Int,y:Int,w:Int,h:Int,size:Float=28f):TextView{
        if(atlas)return Atlas.label(stage!!,s,x,y,w,h,size,right=false)
        val v=TextView(context).apply{text=s;setTextColor(Color.WHITE);gravity=Gravity.CENTER_VERTICAL;maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END;includeFontPadding=false;layoutDirection=View.LAYOUT_DIRECTION_LTR;textDirection=View.TEXT_DIRECTION_FIRST_STRONG}
        if(harak){v.typeface=Harak.font(context);v.setTextColor(Harak.FG);v.gravity=Gravity.LEFT or Gravity.CENTER_VERTICAL}
        if(cine)cineDef()?.let{v.setTextColor(it.fg)}
        stage!!.put(v,x,y,w,h,size);return v
    }
    private fun artwork(e:MediaEntry,x:Int,y:Int,w:Int,h:Int){
        if(!testMode && !repository.isVisible(e))return
        val uri=runCatching{ProviderRepository.validatedUrl(e.icon,imageHttpAllowed)}.getOrNull()?:return
        val image=ImageView(context).apply{scaleType=ImageView.ScaleType.FIT_CENTER;isFocusable=false}
        stage!!.put(image,x,y,w,h);pictures.add(image)
        com.bumptech.glide.Glide.with(context).asBitmap().load(uri.toASCIIString()).diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.RESOURCE).skipMemoryCache(false).override(w,h).timeout(15000).into(image)
    }
    private fun bindAtlasChannelLogo(e:MediaEntry,image:ImageView) = bindAtlasChannelLogo(e,image,Atlas.mint,64)
    private fun bindAtlasChannelLogo(e:MediaEntry,image:ImageView,placeholderTint:Int,decodeSize:Int) {
        val placeholder=androidx.core.content.ContextCompat.getDrawable(context,R.drawable.ic_live_tv)!!.mutate().apply{setTint(placeholderTint)}
        image.setImageDrawable(placeholder)
        if(!testMode && !repository.isVisible(e))return
        val uri=runCatching{ProviderRepository.validatedUrl(e.icon.trim(),imageHttpAllowed)}.getOrNull()?:return
        fun load(){
            if(!testMode && !repository.isVisible(e))return
            com.bumptech.glide.Glide.with(context).load(uri.toASCIIString())
                .placeholder(placeholder).error(placeholder)
                .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.RESOURCE)
                .override(decodeSize,decodeSize).timeout(10000).into(image)
        }
        image.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener{
            override fun onViewAttachedToWindow(v:View){load()}
            override fun onViewDetachedFromWindow(v:View){com.bumptech.glide.Glide.with(context).clear(image)}
        })
        if(image.isAttachedToWindow)load()
    }
    private fun detailsMetadata(e:MediaEntry):String = listOfNotNull(
        e.releaseYear?.toString(),e.durationSeconds?.let{PlaybackProgressStore.formatTime(it*1000)},
        e.rating?.takeIf{it>0}?.let{"★ ${"%.1f".format(java.util.Locale.ROOT,it)}"}
    ).joinToString("  ·  ")
    private fun showEpg(){
        val channel=playback.entry?.takeIf{it.kind=="live"}?:selected?.takeIf{it.kind=="live"}?:run{toast("اختار قناة مباشرة أولاً");return}
        val operation=runCatching{repository.prepareEpg(channel)}.getOrElse{toast("دليل البرامج غير متاح لهذا المصدر");return}
        toast("عم حمّل دليل البرامج…")
        worker.execute{
            val result=runCatching{operation()}
            main.post{
                if(closed)return@post
                result.onSuccess{programs->
                    if(programs.isEmpty()){toast("ما في بيانات دليل برامج لهالقناة");return@onSuccess}
                    val lines=programs.map{program->
                        val times=listOfNotNull(program.startTimestamp?.let{java.text.SimpleDateFormat("HH:mm",java.util.Locale.getDefault()).format(java.util.Date(it*1000))},program.endTimestamp?.let{java.text.SimpleDateFormat("HH:mm",java.util.Locale.getDefault()).format(java.util.Date(it*1000))}).joinToString("–")
                        listOf(times,program.title,program.description).filter{it.isNotBlank()}.joinToString("\n")
                    }
                    PremiumDialogs.builder(context).setTitle("دليل البرامج · ${channel.name}").setItems(lines.toTypedArray()){_,_->}.show()
                }.onFailure{toast("ما قدرنا نحمّل دليل البرامج من المصدر")}
            }
        }
    }
    private fun button(s:String,x:Int,y:Int,w:Int,h:Int,action:()->Unit):TextView=
        if(atlas) Atlas.row(stage!!,s,x,y,w,h,action=action).apply{gravity=Gravity.LEFT or Gravity.CENTER_VERTICAL} else text(s,x,y,w,h).apply{
            id=View.generateViewId();isFocusable=true;isFocusableInTouchMode=true;isClickable=true
            fun rowSurface(focused:Boolean)=when{harak->Harak.box(focus=focused);screen.modern->screen.modernSurface(focused);cine->screen.cineSurface(focused);else->surface(if(focused)accent else 0x44182438)}
            background=rowSurface(false);if(harak||screen.modern||cine)setPadding(18,0,18,0)
            setOnFocusChangeListener{_,f->background=rowSurface(f)}
            setOnClickListener{action()};contentDescription=s
        }
    private fun focus(v:View?){v?.requestFocus()}
    private fun header(title:String,atlasAlreadyLeft:Boolean=false){
        BackButton.add(stage!!,accent){screen.back()}
        if(cine){
            text("universe-Alaa",120,30,550,75,42f).setTextColor(accent)
            text(title,690,30,800,75,43f)
            val search=button(local("Search","بحث"),1520,38,170,64){showQuickSearch()};search.tag="cine-search"
            val sort=button(local("Sort","ترتيب"),1700,38,180,64){showSortOptions(mode)};sort.tag="cine-sort"
            search.nextFocusRightId=sort.id;sort.nextFocusLeftId=search.id
            search.nextFocusDownId=search.id;sort.nextFocusDownId=sort.id
            return
        }
        if(atlas){Atlas.heading(stage!!,title,"أطلس  /  مكتبة المشاهدة",leftFirst=atlasAlreadyLeft);return}
        if(harak){Harak.chrome(stage!!,screen,title,when(mode){"live"->1;"movie"->2;else->3});return}
        text("universe-Alaa",120,30,550,75,42f).setTextColor(accent)
        text(title,800,30,1072,75,43f)
    }
    fun openQuickSearch()=showQuickSearch()
    fun openSortOptions()=showSortOptions(mode)
    fun homeEntries():List<MediaEntry> = if(ensureBrowseIndex())browseIndex!!.home else emptyList()
    fun homeCount(kind:String):Int = if(ensureBrowseIndex())browseIndex!!.count(kind) else 0
    fun openSaved(saved:String) {
        if(!requireConnection())return
        mode="live";category=saved;offset=0;catOffset=0;screen.live()
    }
    fun openHomeEntry(e:MediaEntry) {
        if(!testMode&&!repository.isVisible(e))return
        selected=e
        recents.add(identity(e));saveState()
        if(e.kind=="series"){season=0;seasonOffset=0;episodeOffset=0;episodeList=emptyList();screen.seriesDetail()}
        else screen.movieDetail()
    }
    fun homeArtwork(e:MediaEntry,image:ImageView) {
        if(!testMode&&!repository.isVisible(e))return
        val uri=runCatching{ProviderRepository.validatedUrl(e.icon,imageHttpAllowed)}.getOrNull()?:return
        image.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener{
            override fun onViewAttachedToWindow(v:View){}
            override fun onViewDetachedFromWindow(v:View){
                com.bumptech.glide.Glide.with(context).clear(image)
                image.removeOnAttachStateChangeListener(this)
            }
        })
        val request={
            if(image.isAttachedToWindow && (testMode||repository.isVisible(e)))
                com.bumptech.glide.Glide.with(context).asBitmap().load(uri.toASCIIString())
                    .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.RESOURCE).skipMemoryCache(false)
                    .override(236,350).timeout(15000).into(image)
        }
        if(image.isAttachedToWindow)request() else image.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener{
            override fun onViewAttachedToWindow(v:View){image.removeOnAttachStateChangeListener(this);request()}
            override fun onViewDetachedFromWindow(v:View){}
        })
    }
    private fun kindCategories()=if(ensureBrowseIndex())browseIndex!!.categories[mode].orEmpty() else emptyList()
    private fun listKey()=ListKey(mode,category,if(category=="favorites"||category=="recent")stateRevision else 0L,orderRevision,moving?.takeIf{it.scope==orderScope(false)}?.draft)
    private fun entries():List<MediaEntry> {
        if(!ensureBrowseIndex())return emptyList()
        val index=browseIndex!!
        val key=listKey()
        browseLists[key]?.let{return it}
        if(!pendingLists.add(key))return emptyList()
        val scope=orderScope(false)
        val fav=if(category=="favorites")favorites.toSet() else emptySet()
        val recent=if(category=="recent")recents.toSet() else emptySet()
        val serial=indexSerial
        val work={
            val values=index.select(key.kind,key.category,fav,recent)
            val orderedValues=
            if(BrowseIndex.isPacked(values))BrowseIndex.orderedPacked(values,key.draft?:mediaOrder.saved(scope))
            else if(key.kind!="live" && sortMode(key.kind)!="default")sortMedia(values,key.kind)
            else {
                val available=values.map{it.id}
                val ids=key.draft?.let{MediaOrder.merge(it,available)}?:mediaOrder.ids(scope,available)
                BrowseIndex.ordered(values,ids)
            }
            if(key.kind=="live")BrowseIndex.indexLive(orderedValues) else orderedValues
        }
        val install:(List<MediaEntry>)->Unit={list->
            if(serial==indexSerial){
                pendingLists.remove(key)
                if(indexReady()){
                    browseLists[key]=list
                    if(!testMode && key==listKey())redrawBrowsePage()
                }
            }
        }
        if(testMode)install(work()) else worker.execute{
            val result=runCatching{work()}
            main.post{result.onSuccess(install).onFailure{if(serial==indexSerial)pendingLists.remove(key)}}
        }
        return browseLists[key].orEmpty()
    }
    fun categories(){
        playback.stop();full=false;mode="live";category="";offset=0;catOffset=0
        browse("live",!atlas&&!screen.modern&&!cine)
    }
    private fun loadOpenedCategory(c:MediaCategory){
        if(testMode || c.id.isBlank() || c.id=="favorites" || c.id=="recent" || repository.login()?.m3uUrl?.isNotBlank()==true)return
        val token=generation
        val load=runCatching{repository.prepareCategoryLoad(c.kind,c.id)}.getOrNull()?:return
        worker.execute {
            val result=runCatching{load()}
            main.post {
                if(!closed && token==generation && category==c.id && mode==c.kind){
                    result.onSuccess{snapshot=it;browse(mode)}
                    result.onFailure{toast("Category unavailable. Try again.")}
                }
            }
        }
    }
    fun browse(kind:String,categoryOnly:Boolean=false){
        full=false;detailGeneration++
        if(mode!=kind){category="";offset=0;catOffset=0}
        mode=kind
        categoryOnlyView=categoryOnly
        if(kind!="live")playback.stop()
        if(cine){browseCine(kind);return}
        if(atlas){browseAtlas(kind);return}
        val samePage=stage?.parent===screen && stage?.theme==screen.theme && stage?.tag=="provider-$kind-$categoryOnly"
        val previousFocus=if(samePage)screen.findFocus()?.tag as? String else null
        val priorPreview=if(samePage&&kind=="live"&&!categoryOnly)stage?.findViewWithTag<PlayerView>("provider-preview") else null
        priorPreview?.let{(it.parent as? ViewGroup)?.removeView(it)}
        reset();stage!!.tag="provider-$kind-$categoryOnly"
        header(when(kind){"live"->local("Live TV","البث المباشر");"movie"->local("Movies","الأفلام");else->local("Series","المسلسلات")})
        val cats=allCategories()
        val categoryPage=if(harak)8 else 10
        catOffset=catOffset.coerceIn(0,maxOf(0,cats.size-categoryPage))
        val catRows=BrowseIndex.page(cats,catOffset,categoryPage).mapIndexed{i,c->
            button(when(c.id){""->local(c.name,"الكل");"favorites"->local(c.name,"المفضلة");"recent"->local(c.name,"المشاهدة الأخيرة");else->c.name},if(harak)348 else 30,if(harak)160+i*98 else 160+i*76,if(harak)360 else if(categoryOnly)900 else 430,if(harak)86 else 70){
                category=c.id;offset=0
                if(categoryOnly)screen.live() else browse(mode)
                loadOpenedCategory(c)
            }.also{v->v.tag="provider-category-${c.id}";CategoryIcons.decorate(v);bindMove(v,true,c.id);v.setOnKeyListener{_,key,event->
                if(event.action!=KeyEvent.ACTION_DOWN)false
                else if(key==20&&i==categoryPage-1&&catOffset+categoryPage<cats.size){catOffset++;nextCatFocus=categoryPage-1;browse(mode,categoryOnly);true}
                else if(key==19&&i==0&&catOffset>0){catOffset--;nextCatFocus=0;browse(mode,categoryOnly);true}
                else false
            }}
        }
        if(categoryOnly){
            stage!!.swipe={_,_,dx,dy->
                val forward=if(kotlin.math.abs(dy)>=kotlin.math.abs(dx))dy<0 else dx<0
                catOffset=(catOffset+(if(forward)categoryPage else -categoryPage)).coerceIn(0,maxOf(0,cats.size-categoryPage))
                browse(mode,true)
            }
            text(snapshot?.name.orEmpty(),1070,410,760,90,46f)
            text(if(moving!=null)moveHint() else local("Choose a category to watch","اختر فئة للمشاهدة"),1070,520,800,65)
            text(local("Hold OK for category options","اضغط مطوّلاً على OK لخيارات الفئة"),1070,620,760,65)
            focus(nextCatFocus?.let{catRows.getOrNull(it)}?:previousFocus?.let{stage!!.findViewWithTag<View>(it)}?:catRows.firstOrNull());nextCatFocus=null;return
        }
        currentList=entries();if(currentList.isNotEmpty())offset=offset.coerceIn(0,currentList.size-1)
        val live=kind=="live";val count=if(live){if(harak)8 else 12} else 10
        val columns=if(live)1 else 5
        val items=BrowseIndex.page(currentList,offset,count)
        val cards=items.mapIndexed{i,e->
            val x=if(harak){if(live)738 else 738+(i%5)*231}else if(live)490 else 500+(i%5)*274
            val y=if(harak){if(live)160+i*100 else 160+(i/5)*344}else if(live)160+i*66 else 160+(i/5)*390
            val w=if(harak){if(live)520 else 205}else if(live){if(screen.modern)542 else 470} else 253;val h=if(harak){if(live)88 else 310}else if(live)60 else 370
            button(if(live)e.name else "",x,y,w,h){
                selected=e;recents.add(identity(e));saveState()
                when(e.kind){
                    "live"->{if(playback.entry?.id==e.id)fullscreen() else {playChecked(e);nextCardFocus=i;browse("live")}}
                    "series"->{season=0;seasonOffset=0;episodeOffset=0;episodeList=emptyList();screen.seriesDetail()}
                    else->screen.movieDetail()
                }
            }.also{v->
                v.tag="provider-entry-${e.id}"
                if(live)bindMove(v,false,e.id)
                if(!live){
                    text(e.name.take(1),x+14,y+28,w-28,if(harak)220 else 265,60f).apply{gravity=Gravity.CENTER;setTextColor(accent)}
                    artwork(e,x+5,y+5,w-10,if(harak)240 else 295)
                    text(e.name,x+12,y+if(harak)246 else 310,w-24,52,if(harak)18f else 24f).apply{maxLines=2;gravity=Gravity.CENTER}
                }
                v.setOnKeyListener{_,key,event->
                    if(event.action!=KeyEvent.ACTION_DOWN)false
                    else if(key==20&&i/columns==(items.lastIndex)/columns&&offset+count<currentList.size){offset+=count;nextCardFocus=i%(if(live)1 else 5);browse(mode);true}
                    else if(key==19&&i<(if(live)1 else 5)&&offset>0){offset=maxOf(0,offset-count);nextCardFocus=if(live)count-1 else count-5+i;browse(mode);true}
                    else false
                }
            }
        }
        catRows.forEach{it.nextFocusRightId=cards.firstOrNull()?.id?:it.id}
        cards.forEachIndexed{i,v->
            v.nextFocusLeftId=if(live||i%5==0)catRows.firstOrNull()?.id?:v.id else cards[i-1].id
            v.nextFocusRightId=if(live||i%columns==columns-1)v.id else cards.getOrNull(i+1)?.id?:v.id
            v.nextFocusUpId=cards.getOrNull(i-(if(live)1 else 5))?.id?:v.id
            v.nextFocusDownId=cards.getOrNull(i+(if(live)1 else 5))?.id?:v.id
        }
        stage!!.swipe={x,_,dx,dy->
            val forward=if(kotlin.math.abs(dy)>=kotlin.math.abs(dx))dy<0 else dx<0
            val step=if(forward)1 else -1
            if(x<(if(harak)730 else if(categoryOnly)950 else 480)){
                catOffset=(catOffset+step*categoryPage).coerceIn(0,maxOf(0,cats.size-categoryPage))
            }else offset=(offset+step*count).coerceIn(0,maxOf(0,((currentList.size-1)/count)*count))
            browse(mode,categoryOnly)
        }
        if(items.isEmpty())text(if(!indexReady()||listKey() in pendingLists)local("Loading…","جارٍ التحميل…") else local("No items in this category","لا يوجد محتوى في هذه الفئة"),if(harak)738 else 520,380,if(live)500 else 1000,100,34f)
        if(live){
            val target=priorPreview?:PlayerView(context).apply{useController=false;isFocusable=false;descendantFocusability=ViewGroup.FOCUS_BLOCK_DESCENDANTS;tag="provider-preview"}
            val previewX=if(harak)1288 else if(screen.modern)1064 else 990
            val previewWidth=if(harak)588 else if(screen.modern)808 else 882
            val previewHeight=(previewWidth*9+8)/16
            stage!!.put(target,previewX,160,previewWidth,previewHeight);playback.attach(target)
            if(playback.entry==null)text(local("Select a channel to start playback","اختر قناة لبدء المشاهدة"),previewX+20,160,previewWidth-40,previewHeight,30f).apply{
                gravity=Gravity.CENTER;setTextColor(0xffb3c5db.toInt());background=surface(0xff121c2a.toInt())
            }
            val title=playback.entry?.name?:local("Live preview","معاينة البث")
            text(title,previewX,if(harak)515 else 680,previewWidth,90,35f)
            val open=button(local("Fullscreen","ملء الشاشة"),previewX,if(harak)620 else 800,if(harak)260 else 360,72){if(playback.entry!=null)fullscreen()}
            val fav=button(local("Favorite","المفضّلة"),previewX,if(harak)718 else 890,if(harak)588 else 360,64){selected?.let{if(!favorites.add(identity(it)))favorites.remove(identity(it));saveState();toast("Favorites updated")}}
            open.tag="provider-fullscreen";fav.tag="provider-favorite"
            cards.forEach{it.nextFocusRightId=open.id};open.nextFocusLeftId=cards.firstOrNull()?.id?:open.id
            fav.nextFocusLeftId=open.nextFocusLeftId;fav.nextFocusUpId=open.id
            bindStatus(text("",previewX,if(harak)820 else 968,previewWidth,46,23f))
            playback.zap={delta->zap(delta)}
            open.nextFocusDownId=fav.id
        }
        val range=if(items.isEmpty())"0 / ${currentList.size}" else "${offset+1}–${offset+items.size} / ${currentList.size}"
        text(if(moving!=null)moveHint() else "$range   ·   "+local("Hold OK for options   ·   Back","اضغط مطوّلاً على OK للخيارات   ·   رجوع"),if(harak)738 else 490,1015,if(harak)1138 else 1380,45,24f)
        focus(nextCatFocus?.let{catRows.getOrNull(it)} ?: nextCardFocus?.let{cards.getOrNull(it.coerceAtMost(cards.lastIndex))} ?: previousFocus?.let{stage!!.findViewWithTag<View>(it)} ?: cards.firstOrNull() ?: catRows.firstOrNull())
        nextCatFocus=null;if(cards.isNotEmpty())nextCardFocus=null
    }
    private fun moveHint()=local("↑ ↓ Move   OK Save   BACK Cancel","↑ ↓ انقل العنصر   ·   OK حفظ   ·   رجوع إلغاء")
    private fun showQuickSearch(){
        if(!ensureBrowseIndex()){toast("المكتبة لسا عم تتحمّل");return}
        val all=browseIndex?.all.orEmpty()
        val edit=EditText(context).apply{
            hint="ابحث عن قناة أو فيلم أو مسلسل"
            inputType=InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            setPadding(PremiumDialogs.dp(context,18),PremiumDialogs.dp(context,12),PremiumDialogs.dp(context,18),PremiumDialogs.dp(context,12))
        }
        val list=ListView(context).apply{isFocusable=true;isFocusableInTouchMode=true;dividerHeight=1}
        val box=LinearLayout(context).apply{orientation=LinearLayout.VERTICAL;setPadding(PremiumDialogs.dp(context,18),0,PremiumDialogs.dp(context,18),PremiumDialogs.dp(context,8));addView(edit,LinearLayout.LayoutParams(-1,PremiumDialogs.dp(context,60)));addView(list,LinearLayout.LayoutParams(-1,PremiumDialogs.dp(context,440)))}
        val dialog=AlertDialog.Builder(context).setTitle("بحث سريع").setView(box).setNegativeButton("إغلاق",null).create()
        var matches=emptyList<MediaEntry>()
        fun showResults(values:List<MediaEntry>){
            matches=values
            val labels=values.map{e->"${when(e.kind){"live"->"قناة";"movie"->"فيلم";else->"مسلسل"}}  ·  ${e.name}"}
            list.adapter=ArrayAdapter(context,android.R.layout.simple_list_item_1,labels)
        }
        var queryToken=0
        var pending:Runnable?=null
        edit.addTextChangedListener(object:android.text.TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){
                val token=++queryToken;pending?.let{main.removeCallbacks(it)}
                val q=s?.toString().orEmpty()
                pending=Runnable{
                    val run={MediaQuickSearch.search(all,q)}
                    if(testMode)showResults(run()) else worker.execute{val result=run();main.post{if(dialog.isShowing&&token==queryToken)showResults(result)}}
                }
                main.postDelayed(pending!!,120)
            }
            override fun afterTextChanged(s:android.text.Editable?){}
        })
        list.setOnItemClickListener{_,_,position,_->
            val entry=matches.getOrNull(position)?:return@setOnItemClickListener
            dialog.dismiss()
            selected=entry;recents.add(identity(entry));saveState()
            when(entry.kind){
                "live"->{mode="live";category="";offset=0;playChecked(entry);browse("live")}
                "series"->{mode="series";category="";season=0;seasonOffset=0;episodeOffset=0;episodeList=emptyList();screen.seriesDetail()}
                else->{mode="movie";category="";screen.movieDetail()}
            }
        }
        dialog.setOnShowListener{
            val width=minOf(PremiumDialogs.dp(context,1250),(context.resources.displayMetrics.widthPixels*.90f).toInt())
            dialog.window?.setLayout(width,PremiumDialogs.dp(context,610))
            edit.requestFocus()
            edit.post{(context.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)?.showSoftInput(edit,android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)}
        }
        dialog.show()
        // setOnShowListener fires during show; repeat sizing after the decor has a window.
        dialog.window?.setLayout(minOf(PremiumDialogs.dp(context,1250),(context.resources.displayMetrics.widthPixels*.90f).toInt()),PremiumDialogs.dp(context,610))
    }

    // Only the visible pages get native Views and poster requests. Catalogue indexing and
    // custom ordering are already computed on the provider worker and cached by category.
    private fun browseCine(kind:String){
        val d=cineDef()!!
        val live=kind=="live"
        val samePage=stage?.parent===screen && stage?.theme==screen.theme && stage?.tag=="cine-$kind"
        val previousFocus=if(samePage)screen.findFocus()?.tag as? String else null
        val priorPreview=if(samePage&&live)stage?.findViewWithTag<PlayerView>("cine-preview") else null
        priorPreview?.let{(it.parent as? ViewGroup)?.removeView(it)}
        reset();stage!!.tag="cine-$kind"
        header(when(kind){"live"->local("Live TV","البث المباشر");"movie"->local("Movies","الأفلام");else->local("Series","المسلسلات")})
        val catMode=when(d.layout){
            CineThemes.Layout.SIDE_RAIL->"RAIL";CineThemes.Layout.FULL_LIST,CineThemes.Layout.PANEL_SPLIT,CineThemes.Layout.SPLIT_SCREEN->"LIST"
            CineThemes.Layout.GUIDE->"TABS";CineThemes.Layout.BOTTOM_DOCK->"DOCK";CineThemes.Layout.SHELF_STACK->"SHELVES";else->"CHIPS"
        }
        val itemMode=if(live)"ROWS" else when(d.layout){
            CineThemes.Layout.TILE_WALL,CineThemes.Layout.POSTER_WALL->"BIG3";CineThemes.Layout.CENTER_HERO->"GRID4";else->"GRID5"
        }
        val cats=allCategories()
        val categoryPage=when(catMode){"TABS","DOCK"->6;else->10}
        catOffset=catOffset.coerceIn(0,maxOf(0,cats.size-categoryPage))
        currentList=entries()
        val count=when(itemMode){"ROWS"->if(live)10 else 10;"GRID5"->10;"GRID4"->8;"BIG3"->6;else->10}
        offset=if(currentList.isEmpty())0 else offset.coerceIn(0,((currentList.size-1)/count)*count)
        val items=BrowseIndex.page(currentList,offset,count)
        val columns=when(itemMode){"ROWS"->1;"GRID5"->5;"GRID4"->4;"BIG3"->3;else->5}
        val itemLeft=when(catMode){"LIST"->540;"RAIL"->340;else->60}
        val itemTop=when(catMode){"CHIPS"->260;"SHELVES"->330;"TABS"->250;else->150}
        val previewX=1420;val previewW=440;val previewH=248
        if(catMode=="SHELVES")text(local("Shelf","رف"),60,285,300,45,28f).setTextColor(d.accent)
        val catRows=BrowseIndex.page(cats,catOffset,categoryPage).mapIndexed{i,c->
            val rect=when(catMode){
                "CHIPS","SHELVES"->intArrayOf(60+(i%5)*372,150+(i/5)*76,352,64)
                "TABS"->intArrayOf(60+i*310,150,290,70)
                "LIST"->intArrayOf(60,150+i*84,430,74)
                "RAIL"->intArrayOf(60,150+i*84,240,74)
                "DOCK"->intArrayOf(60+i*310,950,290,70)
                else->intArrayOf(60,150+i*84,430,74)
            }
            button(when(c.id){""->local(c.name,"الكل");"favorites"->local(c.name,"المفضلة");"recent"->local(c.name,"المشاهدة الأخيرة");else->c.name},rect[0],rect[1],rect[2],rect[3]){
                category=c.id;offset=0;nextCatFocus=i;browse(kind);loadOpenedCategory(c)
            }.also{v->
                v.tag="cine-category-${c.id}";CategoryIcons.decorate(v);bindMove(v,true,c.id)
                v.setOnKeyListener{_,key,event->
                    if(event.action!=KeyEvent.ACTION_DOWN)false
                    else if(key==KeyEvent.KEYCODE_DPAD_DOWN&&i==categoryPage-1&&catOffset+categoryPage<cats.size){catOffset++;nextCatFocus=categoryPage-1;browse(kind);true}
                    else if(key==KeyEvent.KEYCODE_DPAD_UP&&i==0&&catOffset>0){catOffset--;nextCatFocus=0;browse(kind);true}
                    else false
                }
            }
        }
        fun cellRect(i:Int):IntArray=when(itemMode){
            "ROWS"->intArrayOf(itemLeft,itemTop+i*84,if(live)previewX-itemLeft-30 else 1200,74)
            "GRID5"->{val cw=(1860-itemLeft)/5;intArrayOf(itemLeft+(i%5)*cw,itemTop+(i/5)*400,cw-17,370)}
            "GRID4"->{val cw=(1860-itemLeft)/4;intArrayOf(itemLeft+(i%4)*cw,itemTop+(i/4)*400,cw-17,370)}
            "BIG3"->{val cw=(1860-itemLeft)/3;intArrayOf(itemLeft+(i%3)*cw,itemTop+(i/3)*470,cw-17,420)}
            else->intArrayOf(itemLeft,itemTop+i*84,1200,74)
        }
        val cards=items.mapIndexed{i,e->
            val r=cellRect(i);val x=r[0];val y=r[1];val w=r[2];val h=r[3]
            button(if(live)e.name else "",x,y,w,h){
                selected=e;recents.add(identity(e));saveState()
                when(e.kind){
                    "live"->{if(playback.entry?.id==e.id)fullscreen() else {playChecked(e);nextCardFocus=i;browse(kind)}}
                    "series"->{season=0;seasonOffset=0;episodeOffset=0;episodeList=emptyList();screen.seriesDetail()}
                    else->screen.movieDetail()
                }
            }.also{v->
                v.tag="cine-entry-${e.id}";v.contentDescription=e.name
                if(live)bindMove(v,false,e.id)
                if(!live){
                    text(e.name.take(1),x+14,y+28,w-28,265,60f).apply{gravity=Gravity.CENTER;setTextColor(accent)}
                    artwork(e,x+5,y+5,w-10,295)
                    text(e.name,x+12,y+310,w-24,52,24f).apply{maxLines=2;gravity=Gravity.CENTER}
                }
                v.setOnKeyListener{_,key,event->
                    if(event.action!=KeyEvent.ACTION_DOWN)false
                    else if(key==KeyEvent.KEYCODE_DPAD_DOWN&&i/columns==items.lastIndex/columns&&offset+count<currentList.size){offset+=count;nextCardFocus=i%columns;browse(kind);true}
                    else if(key==KeyEvent.KEYCODE_DPAD_UP&&i<columns&&offset>0){offset=maxOf(0,offset-count);nextCardFocus=(i+columns).coerceAtMost(count-1);browse(kind);true}
                    else false
                }
            }
        }
        catRows.forEach{it.nextFocusRightId=cards.firstOrNull()?.id?:it.id;it.nextFocusDownId=cards.firstOrNull()?.id?:it.id}
        if(catMode=="LIST"||catMode=="RAIL")catRows.forEach{it.nextFocusRightId=cards.firstOrNull()?.id?:it.id}
        cards.forEachIndexed{i,v->
            v.nextFocusLeftId=if(columns==1||i%columns==0)catRows.firstOrNull()?.id?:v.id else cards[i-1].id
            v.nextFocusRightId=if(columns==1||i%columns==columns-1)v.id else cards.getOrNull(i+1)?.id?:v.id
            v.nextFocusUpId=cards.getOrNull(i-columns)?.id?:catRows.firstOrNull()?.id?:v.id
            v.nextFocusDownId=cards.getOrNull(i+columns)?.id?:v.id
        }
        stage!!.swipe={x,_,dx,dy->
            val forward=if(kotlin.math.abs(dy)>=kotlin.math.abs(dx))dy<0 else dx<0
            val step=if(forward)1 else -1
            if(x<itemLeft)catOffset=(catOffset+step*categoryPage).coerceIn(0,maxOf(0,cats.size-categoryPage))
            else offset=(offset+step*count).coerceIn(0,maxOf(0,((currentList.size-1)/count)*count))
            browse(kind)
        }
        if(items.isEmpty())text(if(!indexReady()||listKey() in pendingLists)local("Loading…","جارٍ التحميل…") else local("No items in this category","لا يوجد محتوى في هذه الفئة"),itemLeft,itemTop+120,1000,100,34f)
        var open:View?=null;var fav:View?=null
        if(live){
            val target=priorPreview?:PlayerView(context).apply{useController=false;isFocusable=false;descendantFocusability=ViewGroup.FOCUS_BLOCK_DESCENDANTS;tag="cine-preview"}
            stage!!.put(target,previewX,itemTop,previewW,previewH);playback.attach(target)
            if(playback.entry==null)text(local("Select a channel to start playback","اختر قناة لبدء المشاهدة"),previewX+16,itemTop,previewW-32,previewH,28f).apply{
                gravity=Gravity.CENTER;setTextColor(0xffb3c5db.toInt());background=surface(0xff121c2a.toInt())
            }
            val title=playback.entry?.name?:local("Live preview","معاينة البث")
            text(title,previewX,itemTop+previewH+8,previewW,58,30f)
            open=button(local("Fullscreen","ملء الشاشة"),previewX,itemTop+previewH+76,210,64){if(playback.entry!=null)fullscreen()}
            fav=button(local("Favorite","المفضّلة"),previewX+230,itemTop+previewH+76,210,64){selected?.let{if(!favorites.add(identity(it)))favorites.remove(identity(it));saveState();toast("Favorites updated")}}
            open.tag="cine-fullscreen";fav.tag="cine-favorite"
            cards.forEach{it.nextFocusRightId=open.id};open.nextFocusLeftId=cards.firstOrNull()?.id?:open.id;open.nextFocusRightId=fav.id
            fav.nextFocusLeftId=open.id;fav.nextFocusUpId=open.id;open.nextFocusDownId=open.id
            bindStatus(text("",previewX,itemTop+previewH+150,previewW,42,22f))
            playback.zap={delta->zap(delta)}
        }
        val range=if(items.isEmpty())"0 / ${currentList.size}" else "${offset+1}–${offset+items.size} / ${currentList.size}"
        val footerY=if(catMode=="DOCK")900 else 1015
        text(if(moving!=null)moveHint() else "$range   ·   "+local("Hold OK for options   ·   Back","اضغط مطوّلاً على OK للخيارات   ·   رجوع"),itemLeft,footerY,1860-itemLeft,45,24f)
        focus(nextCatFocus?.let{catRows.getOrNull(it)} ?: nextCardFocus?.let{cards.getOrNull(it.coerceAtMost(cards.lastIndex))} ?: previousFocus?.let{stage!!.findViewWithTag<View>(it)} ?: cards.firstOrNull() ?: catRows.firstOrNull())
        nextCatFocus=null;if(cards.isNotEmpty())nextCardFocus=null
    }
    private fun browseAtlas(kind:String){
        val live=kind=="live"
        val samePage=stage?.parent===screen && stage?.theme==Atlas.ID && stage?.tag=="atlas-$kind"
        val previousFocus=if(samePage)screen.findFocus()?.tag as? String else null
        val priorPreview=if(samePage&&live)stage?.findViewWithTag<PlayerView>("atlas-preview") else null
        priorPreview?.let{(it.parent as? ViewGroup)?.removeView(it)}
        reset();val s=stage!!;s.tag="atlas-$kind"
        val pageTitle=when(kind){"live"->"البث المباشر";"movie"->"الأفلام";else->"المسلسلات"}
        header(pageTitle)
        val back=s.findViewWithTag<View>("universe-back")
        val cats=allCategories()
        val col=Atlas.GRID_COLUMNS
        val count=if(live)Atlas.LIVE_PAGE else Atlas.GRID_PAGE
        currentList=entries()
        catOffset=catOffset.coerceIn(0,maxOf(0,cats.size-Atlas.CAT_PAGE))
        offset=if(currentList.isEmpty())0 else offset.coerceIn(0,((currentList.size-1)/count)*count)
        val items=BrowseIndex.page(currentList,offset,count)
        val xCat=Atlas.CATEGORY_X;val xLive=Atlas.LIVE_X;val top=Atlas.TOP
        Atlas.block(s,xCat-11,top-8,Atlas.CATEGORY_W+22,765,Atlas.panel,25f,Atlas.line)
        Atlas.section(s,"الفئات",xCat,169,Atlas.CATEGORY_W)
        Atlas.section(s,if(live)"دليل القنوات" else "رف المشاهدة",if(live)xLive else 54,169,if(live)Atlas.LIVE_W else 1402)
        if(!live)Atlas.chip(s,if(kind=="movie")"CINEMA" else "SERIES",54,168,127,38)
        val sortAction=if(live)null else Atlas.row(s,sortLabel(kind),1240,169,310,42,23f){showSortOptions(kind)}.apply{tag="atlas-media-sort"}
        val searchAction=Atlas.row(s,"بحث سريع",1570,169,296,42,23f){showQuickSearch()}.apply{
            tag="atlas-quick-search";nextFocusLeftId=sortAction?.id?:back.id;nextFocusDownId=back.id
        }
        if(sortAction!=null){back.nextFocusRightId=sortAction.id;sortAction.nextFocusLeftId=back.id;sortAction.nextFocusRightId=searchAction.id}
        else back.nextFocusRightId=searchAction.id
        searchAction.nextFocusRightId=searchAction.id
        val categoryRows=BrowseIndex.page(cats,catOffset,Atlas.CAT_PAGE).mapIndexed{i,c->
            val title=when(c.id){""->"الكل";"favorites"->"المفضلة";"recent"->"المشاهدة الأخيرة";else->c.name}
            val y=top+84*i
            val h=75
            val ordinal=(catOffset+i+1).toString().padStart(2,'0')
            Atlas.row(s,title,xCat,y,Atlas.CATEGORY_W,h,29f,c.id==category){
                category=c.id;offset=0;nextCatFocus=i;browse(kind);loadOpenedCategory(c)
            }.also{v->
                v.tag="atlas-category-${c.id}"
                // Text leads on the physical left; reserve space for the trailing number
                // so long category names ellipsize without overlapping it.
                v.addOnLayoutChangeListener{row,_,t,_,b,_,ot,_,ob->
                    if(b-t!=ob-ot)row.setPadding((b-t)/4,0,((b-t)*94f/h).toInt(),0)
                }
                val number=Atlas.label(s,ordinal,xCat+21,y,64,h,21f,Atlas.muted,true,false).apply{
                    tag="atlas-cat-ordinal-${c.id}"
                    importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                v.setOnFocusChangeListener{_,focused->number.setTextColor(if(focused)Atlas.ink else Atlas.muted)}
                bindMove(v,true,c.id)
                v.setOnKeyListener{_,key,event->
                    if(event.action!=KeyEvent.ACTION_DOWN)false
                    else if(key==KeyEvent.KEYCODE_DPAD_DOWN&&i==Atlas.CAT_PAGE-1&&catOffset+Atlas.CAT_PAGE<cats.size){catOffset++;nextCatFocus=i;browse(kind);true}
                    else if(key==KeyEvent.KEYCODE_DPAD_UP&&i==0&&catOffset>0){catOffset--;nextCatFocus=0;browse(kind);true}
                    else false
                }
            }
        }
        val cards=items.mapIndexed{i,e->
            val x=if(live)xLive else 1198-(i%col)*286
            val y=if(live)top+i*76 else top+(i/col)*383
            val w=if(live)Atlas.LIVE_W else 258
            val h=if(live)68 else 356
            Atlas.row(s,if(live)e.name else "",x,y,w,h,31f,live&&playback.entry?.id==e.id){
                selected=e;recents.add(identity(e));saveState()
                when(e.kind){
                    "live"->{if(playback.entry?.id==e.id)fullscreen() else {playChecked(e);nextCardFocus=i;browse(kind)}}
                    "series"->{season=0;seasonOffset=0;episodeOffset=0;episodeList=emptyList();screen.seriesDetail()}
                    else->screen.movieDetail()
                }
            }.also{v->
                v.tag="atlas-entry-${e.id}";v.contentDescription=e.name
                if(live){
                    bindMove(v,false,e.id)
                    bindAtlasChannelLogo(e,Atlas.channelBadge(s,v,e,x,y,w,h,startInset=88))
                    // After scene mirroring, the badge/name lead the row and its number sits on the far edge.
                    val number=Atlas.label(s,(offset+i+1).toString().padStart(2,'0'),x+21,y,w/6,h,21f,Atlas.muted,true,false)
                    number.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    v.setOnFocusChangeListener{_,focused->number.setTextColor(if(focused)Atlas.ink else Atlas.muted)}
                } else {
                    val pad=9
                    Atlas.poster(s,kind,offset+i,x+pad,y+pad,w-2*pad,248)
                    artwork(e,x+pad,y+pad,w-2*pad,248)
                    Atlas.label(s,e.name,x+16,y+265,w-32,52,28f,Atlas.fg,true).apply{
                        maxLines=2;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }
                    Atlas.label(s,if(kind=="movie")"فيلم" else "مسلسل",x+16,y+318,w-32,28,19f,Atlas.muted).importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    // State-list ring avoids rebuilding a card on every D-pad movement.
                    v.background=android.graphics.drawable.StateListDrawable().apply{
                        addState(intArrayOf(android.R.attr.state_focused),Atlas.shape(0xff3b2b59.toInt(),22f,Atlas.mint,4))
                        addState(intArrayOf(android.R.attr.state_pressed),Atlas.shape(0xff3b2b59.toInt(),22f,Atlas.mint,4))
                        addState(intArrayOf(),Atlas.shape(Atlas.tile,22f,Atlas.line,2))
                    }
                }
                val step=if(live)1 else col
                v.setOnKeyListener{_,key,event->
                    if(event.action!=KeyEvent.ACTION_DOWN)false
                    else if(key==KeyEvent.KEYCODE_DPAD_DOWN&&i>=count-step&&offset+count<currentList.size){offset+=count;nextCardFocus=i%step;browse(kind);true}
                    else if(key==KeyEvent.KEYCODE_DPAD_UP&&i<step&&offset>0){offset=maxOf(0,offset-count);nextCardFocus=count-step+i;browse(kind);true}
                    else false
                }
            }
        }
        Atlas.vertical(categoryRows)
        categoryRows.forEachIndexed{i,v->v.nextFocusLeftId=cards.getOrNull(if(live)i else if(i>=4)col else 0)?.id?:cards.firstOrNull()?.id?:v.id;v.nextFocusRightId=v.id}
        cards.forEachIndexed{i,v->
            val step=if(live)1 else col
            v.nextFocusRightId=if(i%step==0)categoryRows.getOrNull(if(live)i else if(i>=col)4 else 0)?.id?:categoryRows.firstOrNull()?.id?:v.id else cards[i-1].id
            v.nextFocusLeftId=if(i%step==step-1)v.id else cards.getOrNull(i+1)?.id?:v.id
            v.nextFocusUpId=cards.getOrNull(i-step)?.id?:back.id
            v.nextFocusDownId=cards.getOrNull(i+step)?.id?:v.id
        }
        back.nextFocusDownId=(categoryRows.firstOrNull()?:cards.firstOrNull())?.id?:back.id
        searchAction.nextFocusDownId=cards.firstOrNull()?.id?:categoryRows.firstOrNull()?.id?:back.id
        sortAction?.nextFocusDownId=cards.firstOrNull()?.id?:categoryRows.firstOrNull()?.id?:back.id
        categoryRows.firstOrNull()?.nextFocusUpId=searchAction.id
        if(items.isEmpty())Atlas.label(s,if(!indexReady()||listKey() in pendingLists)"جارٍ تحميل المكتبة…" else "لا يوجد محتوى في هذه الفئة",if(live)xLive else 54,408,if(live)Atlas.LIVE_W else 1397,65,32f,Atlas.muted)
        if(live){
            Atlas.section(s,"معاينة القناة",54,169,847)
            Atlas.block(s,54,top,847,760,Atlas.panel,27f,Atlas.line)
            val target=priorPreview?:PlayerView(context).apply{useController=false;isFocusable=false;descendantFocusability=ViewGroup.FOCUS_BLOCK_DESCENDANTS;tag="atlas-preview"}
            s.put(target,75,236,805,453);playback.attach(target)
            if(playback.entry==null){
                Atlas.block(s,76,237,803,451,0xff101426.toInt(),18f,Atlas.line)
                Atlas.block(s,426,363,104,104,0xff2b2449.toInt(),52f)
                Atlas.icon(s,R.drawable.ic_live_tv,451,387,54)
                Atlas.label(s,"اختر قناة لبدء المعاينة",104,488,747,50,34f,Atlas.fg,true).gravity=Gravity.CENTER
            }
            Atlas.chip(s,if(playback.entry==null)"بانتظار الاختيار" else "قيد التشغيل",686,711,183,41)
            Atlas.label(s,playback.entry?.name ?: "لا توجد قناة قيد التشغيل",78,758,795,55,37f,Atlas.fg,true)
            val actions=mutableListOf(
                Atlas.row(s,"المفضلة",76,834,245,70,26f){selected?.takeIf{it.kind=="live"}?.let{if(!favorites.add(identity(it)))favorites.remove(identity(it));saveState();toast("تم تحديث المفضلة")}}
            )
            if(repository.login()?.m3uUrl.isNullOrBlank())actions.add(Atlas.row(s,"دليل البرامج",340,834,259,70,26f){showEpg()})
            actions.add(Atlas.row(s,"ملء الشاشة",619,834,259,70,26f){if(playback.entry!=null)fullscreen()})
            actions.forEachIndexed{i,v->v.nextFocusLeftId=actions.getOrNull(i-1)?.id?:v.id;v.nextFocusRightId=actions.getOrNull(i+1)?.id?:cards.firstOrNull()?.id?:categoryRows.firstOrNull()?.id?:v.id;v.nextFocusUpId=back.id;v.nextFocusDownId=v.id}
            cards.forEach{it.nextFocusLeftId=actions.last().id}
            bindStatus(Atlas.label(s,"",78,918,795,46,23f,Atlas.muted))
            playback.zap={delta->zap(delta)}
        }
        Atlas.label(s,if(moving!=null)"↑ ↓ انقل العنصر · OK حفظ · رجوع إلغاء" else "${if(items.isEmpty())0 else offset+1}–${offset+items.size} / ${currentList.size}",if(live)xLive else 54,997,if(live)Atlas.LIVE_W else 1397,44,25f,Atlas.muted)
        s.mirrorAtlasScene()
        s.swipe=swipe@{physicalX,_,dx,dy->
            val x=1920f-physicalX
            if(kotlin.math.abs(dy)<kotlin.math.abs(dx) || (live && x<xLive))return@swipe
            val direction=if(dy<0)1 else -1
            if(x>=xCat){
                val next=(catOffset+direction*Atlas.CAT_PAGE).coerceIn(0,maxOf(0,cats.size-Atlas.CAT_PAGE))
                if(next==catOffset)return@swipe
                catOffset=next;nextCatFocus=0
            }else{
                val next=(offset+direction*count).coerceIn(0,maxOf(0,((currentList.size-1)/count)*count))
                if(next==offset)return@swipe
                offset=next;nextCardFocus=0
            }
            browse(kind)
        }
        val preferred=nextCatFocus?.let{categoryRows.getOrNull(it)} ?: nextCardFocus?.let{cards.getOrNull(it.coerceAtMost(cards.lastIndex))}
        focus(preferred?:previousFocus?.let{s.findViewWithTag<View>(it)}?:categoryRows.firstOrNull()?:cards.firstOrNull())
        nextCatFocus=null
        if(items.isNotEmpty())nextCardFocus=null
    }
    private fun zap(delta:Int, keepControlsHidden:Boolean=false){
        if(!ensureBrowseIndex())return
        val list=if(currentList.isEmpty())browseIndex!!.select("live","",emptySet(),emptySet()) else currentList
        if(list.isEmpty())return
        val at=BrowseIndex.positionOf(list,playback.entry?.id)
        val next=if(at<0) { if(delta<0)list.lastIndex else 0 } else Math.floorMod(at+delta,list.size)
        selected=list[next]
        selected?.let{playChecked(it);recents.add(identity(it));saveState()}
        if(full){
            if(!refreshFullscreen())fullscreen()
            if(keepControlsHidden){fullscreenControls?.conceal();selected?.let{PremiumDialogs.toast(context,it.name)}}
        } else browse("live")
    }
    fun detail(series:Boolean){
        val detailToken=++detailGeneration
        val e=selected?:run{browse(if(series)"series" else "movie");return}
        playback.stop();reset();header(e.name,atlasAlreadyLeft=true)
        cineDef()?.let{d->
            when(d.layout){
                CineThemes.Layout.HERO_ROWS->stage!!.put(View(context).apply{background=android.graphics.drawable.GradientDrawable().apply{setColor(d.tile);cornerRadius=d.radius;setStroke(2,d.accent)}},40,150,1840,760)
                CineThemes.Layout.CHIP_GRID, CineThemes.Layout.SPLIT_SCREEN->stage!!.put(View(context).apply{background=android.graphics.drawable.GradientDrawable().apply{setColor(d.panel);cornerRadius=d.radius;setStroke(2,d.line)}},40,150,1840,880)
                else->{}
            }
        }
        text(e.name,if(atlas)1300 else if(harak)348 else 80,if(harak)182 else 200,if(harak)246 else 540,if(harak)368 else 630,if(harak)32f else 55f).apply{maxLines=7;gravity=Gravity.CENTER;background=surface(0x55233149)}
        artwork(e,if(atlas)1305 else if(harak)350 else 85,if(harak)184 else 205,if(harak)242 else 530,if(harak)364 else 620)
        if(!series){
            if(harak)Harak.label(stage!!,e.name,650,182,1170,90,48f,true)
            if(atlas)Atlas.label(stage!!,e.name,75,176,1130,82,52f,Atlas.fg,true,false)
            text(e.plot.ifBlank{if(atlas)"فيلم من قائمة المشاهدة المتصلة" else "Movie from your connected playlist"},if(atlas)75 else if(harak)650 else 720,if(harak)310 else if(atlas)286 else 220,1100,if(harak)280 else 400,if(harak)26f else 33f).apply{maxLines=8;gravity=Gravity.TOP or Gravity.LEFT}
            val metadata=detailsMetadata(e)
            if(metadata.isNotBlank())text(metadata,if(atlas)75 else if(harak)650 else 720,if(atlas)704 else 630,1100,44,25f)
            val point=progressStore().read()?.takeIf{it.kind=="movie" && it.id==e.id}
            val playLabel=if(point!=null)local("Resume · ${PlaybackProgressStore.formatTime(point.positionMs)}","متابعة المشاهدة · ${PlaybackProgressStore.formatTime(point.positionMs)}") else local("Play Movie","شاهد الآن")
            val play=button(playLabel,if(atlas)75 else if(harak)650 else 720,if(harak)670 else 800,if(point!=null&&atlas)470 else 480,90){playChecked(e,point?.positionMs?:0L);fullscreen()}
            if(harak)play.background=Harak.gold()
            val start=if(point!=null&&atlas)button("ابدأ من البداية",560,800,335,90){playChecked(e,0L);fullscreen()} else null
            val fav=button(if(harak||atlas){if(identity(e) in favorites)"إزالة من المفضلة" else "إضافة إلى المفضلة"}else if(identity(e) in favorites)"Remove Favorite" else "Add Favorite",if(atlas&&point!=null)920 else if(atlas)585 else if(harak)1160 else 1230,if(harak)670 else 800,if(atlas&&point!=null)450 else 570,90){if(!favorites.add(identity(e)))favorites.remove(identity(e));saveState();detail(false)}
            play.nextFocusRightId=start?.id?:fav.id;start?.nextFocusLeftId=play.id;start?.nextFocusRightId=fav.id;fav.nextFocusLeftId=start?.id?:play.id;focus(play)
        } else {
            val loading=text(local("Loading seasons and episodes…","جارٍ تحميل المواسم والحلقات…"),if(atlas)75 else 720,220,1100,100,36f)
            fun showFailure(){
                loading.text=local("Couldn't load episodes","تعذّر تحميل الحلقات")
                focus(button(local("Try again","حاول مجدداً"),if(atlas)75 else 720,340,520,80){detail(true)})
            }
            val id=e.id
            val selectedRepository=repository
            val load=runCatching{selectedRepository.prepareEpisodes(e)}.getOrElse{showFailure();return}
            worker.execute{
                if(closed || detailToken!=detailGeneration)return@execute
                val cached=runCatching{
                    if (selectedRepository.login()?.m3uUrl?.isNotBlank() == true) emptyList() else selectedRepository.cachedEpisodes(e)
                }.getOrDefault(emptyList())
                if(cached.isNotEmpty())main.post{if(!closed&&detailToken==detailGeneration&&selected?.id==id&&screen.page=="series-detail"){episodeList=cached;if(!full)renderEpisodes()}}
                val result=runCatching{load()}
                main.post{if(!closed&&detailToken==detailGeneration&&selected?.id==id&&screen.page=="series-detail"){
                    result.onSuccess{episodeList=it;season=it.firstOrNull()?.season?:0;seasonOffset=0;episodeOffset=0;if(!full)renderEpisodes()}
                    result.onFailure{if(cached.isEmpty()&&!full)showFailure()}
                }}
            }
        }
    }
    private fun renderEpisodes(){
        if(full)return
        reset();header(selected?.name.orEmpty(),atlasAlreadyLeft=true)
        if(harak){
            val entry=selected
            Harak.label(stage!!,entry?.name.orEmpty(),624,172,1200,80,48f,true)
            Harak.label(stage!!,entry?.plot?.ifBlank{"اختر الموسم والحلقة لبدء المشاهدة"}.orEmpty(),624,270,1200,85,24f,false,Harak.MUTED).maxLines=2
            entry?.let{artwork(it,348,182,246,368)}
        }
        val seriesEntry=selected
        if(atlas && seriesEntry!=null){
            val summary=seriesEntry.plot.ifBlank{"مسلسل من قائمة المشاهدة المتصلة"}
            Atlas.label(stage!!,summary,130,169,1040,39,23f,Atlas.muted,right=false)
            val metadata=detailsMetadata(seriesEntry)
            if(metadata.isNotBlank())Atlas.label(stage!!,metadata,130,208,1040,34,21f,Atlas.mint,right=false)
        }
        val resumePoint=progressStore().read()?.takeIf{point->point.kind=="episode" && episodeList.any{it.id==point.id && it.season==point.season}}
        var topAction:View?=null
        if(atlas){
            val auto=Atlas.row(stage!!,"التشغيل التلقائي للحلقة التالية: ${if(autoPlayNextEnabled())"مفعّل" else "متوقف"}",1190,105,390,48,22f,autoPlayNextEnabled()){toggleAutoPlayNext()}.apply{tag="atlas-autoplay-next"}
            val resume=resumePoint?.let{point->
                val episode=episodeList.first{it.id==point.id&&it.season==point.season}
                Atlas.row(stage!!,"استكمال · ${PlaybackProgressStore.formatTime(point.positionMs)}",1590,105,276,48,22f,action={recents.add(identity(episode));saveState();playChecked(episode,point.positionMs);fullscreen()}).apply{tag="atlas-resume-episode"}
            }
            auto.nextFocusRightId=resume?.id?:auto.id;resume?.nextFocusLeftId=auto.id
            topAction=auto
        }
        val seasons=episodeList.map{it.season}.distinct().sorted()
        if(season !in seasons)season=seasons.firstOrNull()?:0
        if(seasons.isEmpty()){text(local("No episodes returned by this provider","لا توجد حلقات في هذا المصدر"),if(harak)624 else 100,380,if(harak)1200 else 1700,100,38f);focus(stage!!.findViewWithTag("universe-back"));return}
        val seasonPage=if(harak)5 else 10
        val episodePage=if(harak)6 else 10
        seasonOffset=seasonOffset.coerceIn(0,maxOf(0,seasons.size-seasonPage))
        val rows=seasons.drop(seasonOffset).take(seasonPage).mapIndexed{i,n->
            button(if(n<0) { if(harak||atlas)"بلا موسم محدّد" else "Unspecified season" } else if(harak||atlas)"الموسم $n" else "Season $n",if(harak)348+i*304 else 80,if(harak)568 else if(atlas)252+i*76 else 180+i*76,if(harak)286 else 470,70){season=n;episodeOffset=0;if(atlas)nextEpisodeFocus=0;renderEpisodes()}.also{v->
                v.setOnKeyListener{_,key,event->if(event.action!=0)false
                else if(key==(if(harak)22 else 20)&&i==seasonPage-1&&seasonOffset+seasonPage<seasons.size){seasonOffset++;nextSeasonFocus=seasonPage-1;renderEpisodes();true}
                else if(key==(if(harak)21 else 19)&&i==0&&seasonOffset>0){seasonOffset--;nextSeasonFocus=0;renderEpisodes();true}else false}
            }
        }
        val all=episodeList.filter{it.season==season}
        episodeOffset=episodeOffset.coerceIn(0,maxOf(0,all.size-1))
        val eps=all.drop(episodeOffset).take(episodePage).mapIndexed{i,e->
            button(e.name,if(harak)348+(i%2)*778 else 620,if(harak)656+(i/2)*112 else if(atlas)252+i*76 else 180+i*76,if(harak)750 else 1210,if(harak)100 else 70){recents.add(identity(e));saveState();playChecked(e);fullscreen()}.also{v->
                v.setOnKeyListener{_,key,event->if(event.action!=0)false
                else if(key==20&&i>=episodePage-(if(harak)2 else 1)&&episodeOffset+episodePage<all.size){episodeOffset+=episodePage;nextEpisodeFocus=0;renderEpisodes();true}
                else if(key==19&&i<(if(harak)2 else 1)&&episodeOffset>0){episodeOffset=maxOf(0,episodeOffset-episodePage);nextEpisodeFocus=episodePage-1;renderEpisodes();true}else false}
            }
        }
        stage!!.swipe={x,y,dx,dy->
            val step=if(if(kotlin.math.abs(dy)>=kotlin.math.abs(dx))dy<0 else dx<0)1 else -1
            if(if(harak)y<650 else x<600)seasonOffset=(seasonOffset+step*seasonPage).coerceIn(0,maxOf(0,seasons.size-seasonPage))
            else episodeOffset=(episodeOffset+step*episodePage).coerceIn(0,maxOf(0,all.size-episodePage))
            renderEpisodes()
        }
        if(harak){
            rows.forEachIndexed{i,v->
                v.nextFocusLeftId=rows.getOrNull(i-1)?.id?:v.id;v.nextFocusRightId=rows.getOrNull(i+1)?.id?:v.id
                v.nextFocusDownId=eps.firstOrNull()?.id?:v.id
                v.nextFocusUpId=stage!!.findViewWithTag<View>("universe-back").id
            }
            eps.forEachIndexed{i,v->
                v.nextFocusLeftId=if(i%2==1)eps[i-1].id else rows.firstOrNull()?.id?:v.id
                v.nextFocusRightId=if(i%2==0)eps.getOrNull(i+1)?.id?:v.id else v.id
                v.nextFocusUpId=eps.getOrNull(i-2)?.id?:rows.firstOrNull()?.id?:v.id
                v.nextFocusDownId=eps.getOrNull(i+2)?.id?:v.id
            }
        }else{
            rows.forEach{it.nextFocusRightId=eps.firstOrNull()?.id?:it.id}
            eps.forEach{it.nextFocusLeftId=rows.firstOrNull()?.id?:it.id}
        }
        if(atlas){topAction?.let{action->action.nextFocusDownId=rows.firstOrNull()?.id?:eps.firstOrNull()?.id?:action.id;rows.firstOrNull()?.nextFocusUpId=action.id}}
        text(if(atlas)"${all.size} حلقة   ·   ↑ ↓ المزيد من الحلقات" else "${all.size} episodes   ·   ↑ ↓ More episodes",620,985,1200,60,25f)
        focus(if(nextSeasonFocus!=null)rows.getOrNull(nextSeasonFocus!!) else if(atlas&&nextEpisodeFocus==null)rows.firstOrNull()?:eps.firstOrNull() else eps.getOrNull((nextEpisodeFocus?:0).coerceAtMost(eps.lastIndex.coerceAtLeast(0)))?:rows.firstOrNull());nextSeasonFocus=null;nextEpisodeFocus=null
    }
    private fun fullscreenSubtitle(item:MediaEntry):String{
        val parent=selected?.takeIf{it.kind=="series" && item.kind=="episode"}
        val categoryName=snapshot?.categories?.firstOrNull{it.kind==item.kind && it.id==item.categoryId}?.name.orEmpty()
        val episodeIndex=if(item.kind=="episode") episodeList.asSequence().filter{it.season==item.season}.indexOfFirst{it.id==item.id} else -1
        return when(item.kind){
            "live"->categoryName.ifBlank{if(atlas)"بث مباشر" else "Live TV"}
            "episode"->listOfNotNull(parent?.name, "S${item.season}"+if(episodeIndex>=0)"E${episodeIndex+1}" else "", if(atlas)"حلقة" else "Episode").joinToString(" · ")
            else->categoryName.ifBlank{if(atlas)"فيلم" else "Movie"}
        }
    }
    /** Fast channel/episode switch: keep PlayerView surface and controls alive; false if a rebuild is needed. */
    private fun refreshFullscreen():Boolean{
        val controls=fullscreenControls?:return false
        val item=playback.entry?:return false
        if(controls.item.kind!=item.kind)return false
        val favoriteItem=selected?.takeIf{it.kind=="series" && item.kind=="episode"}?:item
        fullscreenFavoriteItem=favoriteItem
        controls.artwork={image->
            playback.entry?.let{current->
                if(atlas && current.kind=="live") bindAtlasChannelLogo(current,image,0xff614c27.toInt(),112) else {
                    val art=current.icon.ifBlank{selected?.takeIf{it.kind=="series"}?.icon.orEmpty()}
                    val uri=runCatching{ProviderRepository.validatedUrl(art,imageHttpAllowed)}.getOrNull()
                    if(uri!=null && (testMode || repository.isVisible(current))){
                        pictures.add(image)
                        com.bumptech.glide.Glide.with(context).asBitmap().load(uri.toASCIIString())
                            .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.RESOURCE).skipMemoryCache(false)
                            .override(96,96).timeout(15000).into(image)
                    }
                }
            }
        }
        controls.showChannel(item,fullscreenSubtitle(item),identity(favoriteItem) in favorites)
        return true
    }
    private fun fullscreen(){
        val item=playback.entry?:return
        if(playback.player==null)return
        full=true;reset()
        val target=PlayerView(context).apply{useController=false;isFocusable=false}
        stage!!.put(target,0,0,1920,1080);playback.attach(target)
        val subtitle=fullscreenSubtitle(item)
        val favoriteItem=selected?.takeIf{it.kind=="series" && item.kind=="episode"}?:item
        fullscreenFavoriteItem=favoriteItem
        val controls=FullscreenControls(context,playback,item,accent,subtitle,identity(favoriteItem) in favorites,
            leave={screen.back()},previous={skipFullscreen(-1)},next={skipFullscreen(1)},
            toggleFavorite={
                val target=fullscreenFavoriteItem?:favoriteItem
                if(!favorites.add(identity(target)))favorites.remove(identity(target))
                saveState();identity(target) in favorites
            },artwork={image->
                playback.entry?.let{current->
                    if(atlas && current.kind=="live") bindAtlasChannelLogo(current,image,0xff614c27.toInt(),112) else {
                        val art=current.icon.ifBlank{selected?.takeIf{it.kind=="series"}?.icon.orEmpty()}
                        val uri=runCatching{ProviderRepository.validatedUrl(art,imageHttpAllowed)}.getOrNull()
                        if(uri!=null && (testMode || repository.isVisible(current))){
                            pictures.add(image)
                            com.bumptech.glide.Glide.with(context).asBitmap().load(uri.toASCIIString())
                                .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.RESOURCE).skipMemoryCache(false)
                                .override(96,96).timeout(15000).into(image)
                        }
                    }
                }
            })
        if(PhoneInput.enabled(context)){
            // Video receives taps even when the overlay has auto-hidden.
            stage!!.setOnTouchListener{_,event->
                if(event.actionMasked==MotionEvent.ACTION_UP){controls.reveal();true}else true
            }
            target.setOnTouchListener{_,event->
                if(event.actionMasked==MotionEvent.ACTION_UP)controls.reveal()
                true
            }
        }
        controls.openChannels={openChannelList()}
        fullscreenControls=controls
        stage!!.put(controls,0,0,1920,1080)
        val playbackMessage=TextView(context).apply{
            tag="fullscreen-playback-status";setTextColor(Color.WHITE);gravity=Gravity.CENTER
            textDirection=View.TEXT_DIRECTION_FIRST_STRONG;maxLines=2
            accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
            background=surface(0xe6111722.toInt(),accent)
        }
        stage!!.put(playbackMessage,735,670,870,90,26f)
        bindStatus(playbackMessage)
        controls.initialFocus()
    }
    private fun openChannelList(){
        if(playback.entry?.kind!="live"||channelOverlay!=null)return
        if(!ensureBrowseIndex())return
        val channels=if(currentList.isEmpty())browseIndex!!.select("live","",emptySet(),emptySet()) else currentList
        if(channels.isEmpty())return
        if(atlas)fullscreenControls?.setAtlasDrawerOpen(true) else fullscreenControls?.conceal()
        val overlay=ChannelOverlay(context,channels,playback.entry?.id.orEmpty(),accent,{entry->
            closeChannelList();selected=entry;playChecked(entry);recents.add(identity(entry));saveState()
            if(!refreshFullscreen())fullscreen();fullscreenControls?.conceal()
        },{closeChannelList()},atlasLogo=if(atlas) { e,image -> bindAtlasChannelLogo(e,image,0xffe9bd70.toInt(),80) } else null,
            roomy=atlas&&DrawerAppearance.roomy(context),cineTheme=if(cine)screen.theme else null)
        channelOverlay=overlay
        stage!!.put(overlay,0,0,1920,1080)
    }
    private fun closeChannelList(){
        channelOverlay?.let{
            stage?.removeView(it)
            if(atlas)fullscreenControls?.setAtlasDrawerOpen(false)
        };channelOverlay=null
        stage?.apply{isFocusable=true;isFocusableInTouchMode=true;requestFocus()}
    }
    private fun skipFullscreen(delta:Int){
        val item=playback.entry?:return
        if(item.kind=="live"){zap(delta);return}
        if(item.kind=="episode"){
            val at=episodeList.indexOfFirst{it.id==item.id}
            val next=episodeList.getOrNull(at+delta)
            if(next!=null){playChecked(next);recents.add(identity(next));saveState();if(!refreshFullscreen())fullscreen()}
        }else{
            if(delta<0)playback.player?.seekTo(0) else playback.player?.let{if(it.duration>0)it.seekTo(it.duration)}
        }
    }
    private val hiddenRemoteKeys=mutableSetOf<Int>()
    private val zapDigits=StringBuilder()
    private val zapFire=Runnable{
        val n=zapDigits.toString().toIntOrNull();zapDigits.clear()
        if(n!=null&&n>0&&!full&&mode=="live"&&currentList.isNotEmpty()){
            val idx=(n-1).coerceIn(0,currentList.lastIndex)
            val count=if(currentList.size>0)12 else 12
            offset=(idx/count)*count;nextCardFocus=idx-offset
            val e=currentList[idx];selected=e;recents.add(identity(e));saveState();playChecked(e);browse("live")
        }
    }
    private var fullscreenClick:View?=null
    private var channelOverlay:ChannelOverlay?=null
    /** Activity-level routing works even when no descendant currently owns focus. */
    fun fullscreenKey(event:KeyEvent):Boolean {
        if(!full)return false
        val key=event.keyCode
        if(event.action==KeyEvent.ACTION_UP&&hiddenRemoteKeys.remove(key))return true
        channelOverlay?.let{return it.key(event)}
        val ok=key==KeyEvent.KEYCODE_DPAD_CENTER || key==KeyEvent.KEYCODE_ENTER || key==KeyEvent.KEYCODE_NUMPAD_ENTER
        if(event.action==KeyEvent.ACTION_UP){
            if(hiddenRemoteKeys.remove(key))return true
            if(ok && fullscreenClick!=null){
                val click=fullscreenClick;fullscreenClick=null
                if(!event.isCanceled && click?.hasFocus()==true)click.performClick()
                return true
            }
            return false
        }
        if(event.action!=KeyEvent.ACTION_DOWN)return false
        val dpad=key in listOf(KeyEvent.KEYCODE_DPAD_UP,KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent.KEYCODE_DPAD_RIGHT,KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_NUMPAD_ENTER)
        if(!dpad)return false
        if(panelSelected && !panel.tick())return true
        val controls=fullscreenControls?:return false
        if(controls.visibility!=View.VISIBLE){
            hiddenRemoteKeys.add(key)
            if(controls.live && (key==KeyEvent.KEYCODE_DPAD_UP || key==KeyEvent.KEYCODE_DPAD_DOWN))
                zap(if(key==KeyEvent.KEYCODE_DPAD_UP)-1 else 1,keepControlsHidden=true)
            else if(controls.live&&ok)openChannelList()
            else controls.reveal()
            hiddenRemoteKeys.add(key)
            return true
        }
        // A wake-up OK must not click Pause on release, including held-key repeats.
        if(key in hiddenRemoteKeys)return true
        controls.reveal() // Also repairs visible-but-unfocused controls.
        if(ok){
            if(event.repeatCount==0)fullscreenClick=controls.findFocus()
            return true
        }
        return false
    }
    fun key(event:KeyEvent):Boolean {
        if(fullscreenKey(event))return true
        if(panelSelected && !panel.tick())return true
        val key=event.keyCode
        val ok=key==KeyEvent.KEYCODE_DPAD_CENTER||key==KeyEvent.KEYCODE_ENTER||key==KeyEvent.KEYCODE_NUMPAD_ENTER
        if(ok){
            if(event.action==KeyEvent.ACTION_UP && heldOk==key){
                val click=pendingClick
                val save=pendingSave && !event.isCanceled
                val activate=!longStarted && moving==null && !event.isCanceled && click?.hasFocus()==true
                clearMoveInput()
                if(save)finishMove(true)
                if(activate)click?.performClick()
                return true
            }
            if(event.action==KeyEvent.ACTION_DOWN){
                if(heldOk!=null){
                    if(!longStarted && event.isLongPress){main.removeCallbacks(longOk);longOk.run()}
                    return true
                }
                if(moving!=null){
                    heldOk=key;longStarted=true
                    pendingSave=event.repeatCount==0
                    return true
                }
                val view=screen.findFocus()
                val target=moveRows[view]
                if(target!=null){
                    // A repeat without the initial down must not become a fresh click.
                    heldOk=key;longStarted=event.repeatCount>0
                    if(event.repeatCount==0){pendingMove=target;pendingClick=view;main.postDelayed(longOk,ViewConfiguration.getLongPressTimeout().toLong())}
                    return true
                }
            }
        }
        if(moving!=null){
            if(key==KeyEvent.KEYCODE_BACK){
                if(event.action==KeyEvent.ACTION_UP && !event.isCanceled)finishMove(false)
                return true
            }
            if(event.action==KeyEvent.ACTION_DOWN && (key==KeyEvent.KEYCODE_DPAD_UP||key==KeyEvent.KEYCODE_DPAD_DOWN)){
                moving?.move(if(key==KeyEvent.KEYCODE_DPAD_DOWN)1 else -1,moveIds(movingCategories));renderMove()
            }
            return true
        }
        if(cineDef()!=null && !full && mode=="live" && event.action==KeyEvent.ACTION_DOWN && key in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9){
            zapDigits.append((key-KeyEvent.KEYCODE_0).toString())
            if(zapDigits.length>6)zapDigits.clear()
            if(zapDigits.isNotEmpty()){main.removeCallbacks(zapFire);main.postDelayed(zapFire,700)}
            return true
        }
        if(full && event.action==KeyEvent.ACTION_DOWN){
            val dpad=key in listOf(KeyEvent.KEYCODE_DPAD_UP,KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent.KEYCODE_DPAD_RIGHT,KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_NUMPAD_ENTER)
            if(dpad)return false
            val handled=playback.key(event)
            if(handled){fullscreenControls?.show();fullscreenControls?.update()}
            return handled
        }
        return false
    }
    fun back():Boolean{
        if(channelOverlay!=null){closeChannelList();return true}
        if(moving!=null){clearMoveInput();finishMove(false);return true}
        if(full){full=false;if(mode=="live")browse(mode) else {playback.stop();if(mode=="series")renderEpisodes() else detail(false)};return true}
        return false
    }
    private fun playChecked(entry:MediaEntry,resumePositionMs:Long=0L) {
        if(panelSelected && !panel.tick())return
        endedPlaybackKey=""
        playback.play(entry,resumePositionMs)
    }
    fun stop(){moving=null;clearMoveInput();foreground=false;updatePanelProgress(null);main.removeCallbacks(panelTick);main.removeCallbacks(panelPoll);detailGeneration++;playback.stop();if(full){full=false;screen.home()}}
    fun close(){moving=null;clearMoveInput();closed=true;connectDialog?.dismiss();updatePanelProgress(null);if(!testMode)panel.close();panelNetwork.shutdownNow();panelLoads.shutdownNow();main.removeCallbacks(panelTick);main.removeCallbacks(panelPoll);generation++;playback.stop();pictures.forEach{com.bumptech.glide.Glide.with(context).clear(it)};pictures.clear();worker.shutdownNow()}
}
