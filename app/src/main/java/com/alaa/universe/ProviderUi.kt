package com.alaa.universe

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.*
import android.widget.*
import androidx.media3.ui.PlayerView
import java.util.concurrent.Executors

/** Real-provider routes. Lists are paged so a 50,000 item account never creates 50,000 Views. */
/** Tag key holding each channel's own logo URL, set on its badge ImageView. */
object ChannelLogo { const val KEY_URL: Int = 0x43484c4f }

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
    private var indexFailed=false
    private var indexSerial=0
    private var stateRevision=0L
    private var orderRevision=0L
    private var moveAvailable=emptyList<String>()
    private data class ListKey(val kind:String,val category:String,val state:Long,val order:Long,val draft:List<String>?)
    private val browseLists=object:LinkedHashMap<ListKey,List<MediaEntry>>(8,0.75f,true){
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<ListKey,List<MediaEntry>>?)=size>8
    }
    private val pendingLists=mutableSetOf<ListKey>()
    private val autoLoadKeys=mutableSetOf<Pair<String,String>>()
    private fun invalidateBrowseIndex(){
        indexSerial++;indexPending=false;browseIndex=null;indexedSnapshot=null;indexedRepository=null
        browseLists.clear();pendingLists.clear();currentList=emptyList()
    }
    private fun indexReady():Boolean = indexedSnapshot===snapshot && indexedRepository===repository &&
        indexedRevision==repository.visibilityRevision && browseIndex!=null
    private fun ensureBrowseIndex():Boolean {
        if(indexReady())return true
        if(indexPending)return false
        browseLists.clear();pendingLists.clear();currentList=emptyList()
        val source=snapshot?:return false
        val target=repository
        val serial=++indexSerial
        indexPending=true;indexFailed=false
        val work={
            val visibility=runCatching{target.visibility()}.getOrNull()
            val built=BrowseIndex(source,{visibility?.allows(it)!=false},
                {visibility?.allowsCategory(it.kind,it.id)!=false})
            Triple(built,visibility?.revision?:0L,serial)
        }
        val install:(Triple<BrowseIndex,Long,Int>)->Unit={ (built,revision,ticket)->
            if(ticket==indexSerial){
                indexPending=false;indexFailed=false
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
            main.post{result.onSuccess(install).onFailure{if(serial==indexSerial){indexPending=false;indexFailed=true;toast(local("Catalogue unavailable. Please retry.","المكتبة غير متاحة. حاول مرة أخرى."));if(!closed&&!testMode)redrawBrowsePage()}}}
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
    private fun sortLabel(kind:String)=when(sortMode(kind)){"year"->local("Year: newest first","السنة: الأحدث");"newest"->local("Newest first","الإضافات الأحدث");"popular"->local("Most watched","الأكثر مشاهدة");else->local("Default order","ترتيب افتراضي")}
    private fun sortMedia(values:List<MediaEntry>,kind:String):List<MediaEntry> = MediaSort.sort(values,kind,sortMode(kind))
    private fun showSortOptions(kind:String){
        if(kind=="live")return
        val choices=arrayOf(local("Default order","ترتيب افتراضي"),local("Release year · newest first","سنة الإصدار · الأحدث أولاً"),local("Newest additions first","الإضافات الأحدث أولاً"),local("Most watched","الأكثر مشاهدة"))
        PremiumDialogs.builder(context).setTitle(local("Sort ${if(kind=="movie")"movies" else "series"}","ترتيب ${if(kind=="movie")"الأفلام" else "المسلسلات"}")).setItems(choices){_,which->
            val value=listOf("default","year","newest","popular")[which]
            if(value=="popular" && browseIndex?.hasSortData(kind,"popular") != true){
                toast(local("The source provides no view data; popularity order is not reliable.","المصدر ما بيوفر بيانات المشاهدات؛ ما في ترتيب شعبية موثوق."));return@setItems
            }
            if(value=="year" && browseIndex?.hasSortData(kind,"year") != true){
                toast(local("The source provides no release years; year order is not reliable.","المصدر ما بيوفر سنة إصدار للمحتوى؛ ما في ترتيب سنة موثوق."));return@setItems
            }
            if(value=="newest" && browseIndex?.hasSortData(kind,"newest") != true){
                toast(local("The source provides no add dates; newest order is not reliable.","المصدر ما بيوفر تاريخ الإضافة؛ ما في ترتيب أحدث موثوق."));return@setItems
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
    private fun allCategories()=ordered(listOf(MediaCategory("",local("All","الكل"),mode),MediaCategory("favorites",local("Favorites","المفضلة"),mode),MediaCategory("recent",local("Recently viewed","المشاهدة الأخيرة"),mode))+kindCategories(),true){it.id}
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
        val isRealCategory = target.categoryRow && target.id.isNotBlank() && target.id!="favorites" && target.id!="recent"
        val labels=mutableListOf(local("Move","نقل"))
        if(entry!=null)labels.add(if(identity(entry) in favorites)local("Remove from favorites","احذف من المفضلة") else local("Add to favorites","أضف إلى المفضلة"))
        if(isRealCategory)labels.add(local("Hide","إخفاء"))
        val menu=PremiumDialogs.builder(context).setTitle(local("Item options","خيارات العنصر")).setItems(labels.toTypedArray()){_,which->
            clearMoveInput()
            if(scope!=orderScope(target.categoryRow))return@setItems
            if(which==0)beginMove(target)
            else if(entry!=null){
                if(!favorites.add(identity(entry)))favorites.remove(identity(entry))
                saveState();browse(mode,categoryOnlyView)
            } else if(which==1 && isRealCategory){
                val name=snapshot?.categories?.firstOrNull{it.kind==mode && it.id==target.id}?.name
                    ?: kindCategories().firstOrNull{it.id==target.id}?.name ?: target.id
                hideCategoryFromUi(mode, target.id, name)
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
            toast(local("Could not save order. Try again.","ما قدرنا نحفظ الترتيب. حاول مرة أخرى."));return
        }
        moving=null
        orderRevision++;browseLists.clear()
        val at=moveIds(categories).indexOf(focusId)
        if(categories && at>=0){catOffset=catOffset.coerceIn(maxOf(0,at-(if(atlas)Atlas.CAT_PAGE-1 else 9)),at);nextCatFocus=at-catOffset}
        else if(at>=0){offset=if(atlas)(at/Atlas.LIVE_PAGE)*Atlas.LIVE_PAGE else offset.coerceIn(maxOf(0,at-11),at);nextCardFocus=at-offset}
        browse(mode,categoryOnlyView)
    }
    private fun clearMoveInput(){main.removeCallbacks(longOk);pendingMove=null;pendingClick=null;heldOk=null;longStarted=false;pendingSave=false}
    fun hiddenCount(): Int = repository.hiddenLocalSnapshot().values.sumOf { it.size }
    fun hideCategoryFromUi(kind: String, id: String, name: String) {
        val ok = runCatching { repository.hideCategory(kind, id, name) }.getOrDefault(false)
        if (!ok) { toast(local("Could not hide this category","ما قدرنا نخفي هالفئة")); return }
        orderRevision++; browseLists.clear(); pendingLists.clear(); invalidateBrowseIndex()
        // If the hidden category was selected, fall back to All so the grid is not empty.
        if (category == id && mode == kind) { category = ""; offset = 0; catOffset = 0 }
        toast(local("Category hidden — find it in Settings","تم إخفاء الفئة — تجدها في الإعدادات"))
        redrawBrowsePage()
    }
    fun unhideCategoryFromUi(kind: String, id: String) {
        val ok = runCatching { repository.unhideCategory(kind, id) }.getOrDefault(false)
        if (!ok) { toast(local("Could not restore this category","ما قدرنا نرجع هالفئة")); return }
        orderRevision++; browseLists.clear(); pendingLists.clear(); invalidateBrowseIndex()
        toast(local("Category restored, updating the list…","تمت إعادة الفئة، عم حدّث القائمة…"))
        // Refresh category metadata on a worker, then redraw (entries load on open).
        if (testMode) { redrawBrowsePage(); return }
        val target = repository
        val token = generation
        worker.execute {
            val result = runCatching { target.refreshCategories() }
            main.post {
                if (!closed && token == generation) {
                    result.onSuccess { snapshot = it; orderRevision++; browseLists.clear(); redrawBrowsePage() }
                    result.onFailure { redrawBrowsePage() }
                }
            }
        }
    }
    fun showHiddenCategories() {
        val grouped = repository.hiddenCategoriesForSettings()
        val typeLabel = mapOf("live" to "القنوات", "vod" to "الأفلام", "series" to "المسلسلات")
        val rows = mutableListOf<Pair<String, String>>() // (kind, id)
        val labels = mutableListOf<String>()
        for (t in listOf("live", "vod", "series")) {
            val list = grouped[t].orEmpty()
            if (list.isNotEmpty()) {
                labels.add("— " + typeLabel[t] + " —")
                for ((id, name) in list) { rows.add(t to id); labels.add(name + " · إظهار") }
            }
        }
        if (labels.isEmpty()) {
            PremiumDialogs.builder(context).setTitle("الفئات المخفية")
                .setMessage("لا توجد فئات مخفية حالياً. اضغط مطوّلاً على فئة واختر إخفاء.")
                .setPositiveButton("OK") { d, _ -> d.dismiss() }.show()
            return
        }
        val titles = mutableListOf<String>()
        // Items exclude section headers; headers are informational only.
        val dialog = PremiumDialogs.builder(context).setTitle("الفئات المخفية")
        // Use a clickable list of only unhide rows, with section context inside the label.
        val itemLabels = mutableListOf<String>()
        val itemKeys = mutableListOf<Pair<String, String>>()
        for (t in listOf("live", "vod", "series")) {
            for ((id, name) in grouped[t].orEmpty()) {
                itemKeys.add(t to id)
                itemLabels.add((typeLabel[t] ?: t) + ": " + name + " · إظهار")
            }
        }
        dialog.setItems(itemLabels.toTypedArray()) { _, which ->
            val (kind, id) = itemKeys[which]
            unhideCategoryFromUi(kind, id)
        }.setNegativeButton("إغلاق") { d, _ -> d.dismiss() }.show()
    }
    private var selected:MediaEntry?=null
    private var episodeList=emptyList<MediaEntry>()
    private var season=0
    private var seasonOffset=0
    private var nextSeasonFocus:Int?=null
    private var nextEpisodeFocus:Int?=null
    internal var harakNavRows:List<View> = emptyList()
    private var detailGeneration=0
    private var episodeOffset=0
    private var full=false
    private var fullscreenControls:FullscreenControls?=null
    private var fullscreenFavoriteItem:MediaEntry?=null
    private var statusView:TextView?=null
    private fun statusCopy(message:String)=when{
        message.startsWith("Loading ")||message.startsWith("Reading playlist")||message.startsWith("Saving ")||message.startsWith("Connecting ")||message.startsWith("Fetching ")||message.startsWith("Downloading ")->local(message,"جارٍ تحميل القنوات…")
        message=="Loading stream…"||message=="Buffering…"->local("Loading stream…","جارٍ تحميل البث…")
        message=="Playback ended"->local(message,"انتهى البث")
        message=="Unable to play this stream. Check connection or choose another item."->local(message,"تعذّر تشغيل البث. تحقّق من الاتصال أو اختر محتوى آخر.")
        message=="Stream unavailable. Check playlist settings."->local(message,"البث غير متاح. تحقّق من إعدادات القائمة.")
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
        seriesScope={selected?.takeIf{it.kind=="series"}?.id},
        arabic={harak||atlas||screen.arabic||screen.homeTheme=="prayer"})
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
        val copy=statusCopy(message)
        if(view.text.toString()!=copy)view.text=copy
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
            val result=runCatching{
                if (target===panelRepository) target.refresh(loadAllCategories=false, fullCatalogue=true) else target.refresh()
            }
            main.post {
                busy=false
                if(!closed&&token==generation){
                    result.onSuccess{snapshot=it;redrawBrowsePage();if(notify)toast(local("Playlist updated","تم تحديث القائمة"))}
                    result.onFailure { error ->
                        if(notify) toast(if(error is ProviderFailure) error.message.orEmpty() else local("Refresh failed. Saved playlist remains available.","فشل التحديث. القائمة المحفوظة ما زالت متاحة."))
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
        if(busy){toast(local("Playlist is updating","قائمة القنوات عم تتحدّث"));return}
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
                background=PremiumDialogs.focus(context)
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
            xTab.setTextColor(if(m)Color.WHITE else 0xff090e17.toInt());mTab.setTextColor(if(m)0xff090e17.toInt() else Color.WHITE)
            xTab.background=PremiumDialogs.focus(context,!m);mTab.background=PremiumDialogs.focus(context,m)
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
                val more=ImageView(context).apply{setImageResource(R.drawable.ic_more_vert);imageTintList=android.content.res.ColorStateList.valueOf(accent);contentDescription=L("More options","خيارات إضافية");isClickable=true;isFocusable=true;setOnClickListener{v->android.widget.PopupMenu(context,v).apply{menu.add(L("Remove saved playlist","إزالة القائمة المحفوظة"));setOnMenuItemClickListener{confirmRemove();true}}.show()}}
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
            PremiumDialogs.style(dialog)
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
        val ar=harak||atlas||screen.arabic||screen.homeTheme=="prayer";fun L(en:String,arb:String)=if(ar)arb else en
        PremiumDialogs.builder(context).dangerButton(-1).setTitle(L("Remove this playlist?","إزالة هذه القائمة؟"))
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
    private fun local(en:String, ar:String)=if(harak||atlas||screen.arabic||screen.homeTheme=="prayer")ar else en
    private val accent get()=when(screen.theme){Atlas.ID->Atlas.mint;"graphite"->0xff7fe7ff.toInt();"aurora"->0xffd3b5ff.toInt();"harak"->Harak.GOLD;else->0xff518df4.toInt()}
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
        val v=TextView(context).apply{text=s;setTextColor(Color.WHITE);gravity=Gravity.LEFT or Gravity.CENTER_VERTICAL;textAlignment=View.TEXT_ALIGNMENT_VIEW_START;maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END;includeFontPadding=false;layoutDirection=View.LAYOUT_DIRECTION_LTR;textDirection=View.TEXT_DIRECTION_FIRST_STRONG}
        if(harak){v.typeface=Harak.font(context);v.setTextColor(Harak.FG);v.gravity=Gravity.LEFT or Gravity.CENTER_VERTICAL}
        stage!!.put(v,x,y,w,h,size);return v
    }
    private fun posterPlaceholder(e:MediaEntry):android.graphics.drawable.Drawable {
        val h=Math.abs(e.name.hashCode())
        val tops=intArrayOf(0xff38306b.toInt(),0xff1a4862.toInt(),0xff5a2a52.toInt(),0xff393368.toInt(),0xff21454c.toInt())
        val bots=intArrayOf(0xffad7fd2.toInt(),0xff88d3eb.toInt(),0xffef9ebe.toInt(),0xffd3b7ff.toInt(),0xff9ceacb.toInt())
        val bitmap=android.graphics.Bitmap.createBitmap(240,360,android.graphics.Bitmap.Config.ARGB_8888)
        val canvas=android.graphics.Canvas(bitmap)
        val gradient=android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(tops[h%tops.size],bots[h%bots.size])
        ).apply{cornerRadius=16f;setBounds(0,0,240,360)}
        gradient.draw(canvas)
        val initial=if(e.name.isEmpty())"?" else String(Character.toChars(e.name.codePointAt(0)))
        val paint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{
            color=android.graphics.Color.WHITE;typeface=android.graphics.Typeface.create("sans-serif-medium",android.graphics.Typeface.NORMAL)
            textSize=110f;textAlign=android.graphics.Paint.Align.CENTER
        }
        canvas.drawText(initial,120f,180f-(paint.descent()+paint.ascent())/2f,paint)
        return android.graphics.drawable.BitmapDrawable(context.resources,bitmap)
    }
    private fun artwork(e:MediaEntry,x:Int,y:Int,w:Int,h:Int){
        if(!testMode && !repository.isVisible(e))return
        val uri=runCatching{ProviderRepository.validatedUrl(e.icon,imageHttpAllowed)}.getOrNull()?:return
        val image=ImageView(context).apply{scaleType=ImageView.ScaleType.FIT_CENTER;isFocusable=false;tag="poster-artwork-"+e.id}
        stage!!.put(image,x,y,w,h);pictures.add(image)
        val fallback=posterPlaceholder(e)
        image.setImageDrawable(fallback)
        com.bumptech.glide.Glide.with(context).asBitmap().load(uri.toASCIIString()).placeholder(fallback).error(fallback).diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.RESOURCE).skipMemoryCache(false).fitCenter().override(w,h).timeout(15000).addListener(object:com.bumptech.glide.request.RequestListener<android.graphics.Bitmap>{
            override fun onLoadFailed(error:com.bumptech.glide.load.engine.GlideException?,model:Any?,target:com.bumptech.glide.request.target.Target<android.graphics.Bitmap>,isFirstResource:Boolean)=false
            override fun onResourceReady(resource:android.graphics.Bitmap,model:Any,target:com.bumptech.glide.request.target.Target<android.graphics.Bitmap>,dataSource:com.bumptech.glide.load.DataSource,isFirstResource:Boolean):Boolean{
                stage?.findViewWithTag<View>("atlas-poster-placeholder-"+e.id)?.let{it.visibility=View.GONE}
                return false
            }
        }).into(image)
    }
    private fun bindChannelLogo(e:MediaEntry,image:ImageView) = bindChannelLogo(e,image,accent,64)
    private fun bindChannelLogo(e:MediaEntry,image:ImageView,placeholderTint:Int,decodeSize:Int) {
        image.setTag(ChannelLogo.KEY_URL, e.icon.trim())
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
    private fun bindAtlasChannelLogo(e:MediaEntry,image:ImageView) = bindChannelLogo(e,image,Atlas.mint,64)
    private fun bindAtlasChannelLogo(e:MediaEntry,image:ImageView,placeholderTint:Int,decodeSize:Int) = bindChannelLogo(e,image,placeholderTint,decodeSize)
    private fun detailsMetadata(e:MediaEntry):String = listOfNotNull(
        e.releaseYear?.toString(),e.durationSeconds?.let{PlaybackProgressStore.formatTime(it*1000)},
        e.rating?.takeIf{it>0}?.let{"★ ${"%.1f".format(java.util.Locale.ROOT,it)}"}
    ).joinToString("  ·  ")
    private fun showEpg(){
        val channel=playback.entry?.takeIf{it.kind=="live"}?:selected?.takeIf{it.kind=="live"}?:run{toast(local("Choose a live channel first","اختار قناة مباشرة أولاً"));return}
        val operation=runCatching{repository.prepareEpg(channel)}.getOrElse{toast(local("EPG is not available for this source","دليل البرامج غير متاح لهذا المصدر"));return}
        toast(local("Loading EPG…","عم حمّل دليل البرامج…"))
        worker.execute{
            val result=runCatching{operation()}
            main.post{
                if(closed)return@post
                result.onSuccess{programs->
                    if(programs.isEmpty()){toast(local("No EPG data for this channel","ما في بيانات دليل برامج لهالقناة"));return@onSuccess}
                    val lines=programs.map{program->
                        val times=listOfNotNull(program.startTimestamp?.let{java.text.SimpleDateFormat("HH:mm",java.util.Locale.getDefault()).format(java.util.Date(it*1000))},program.endTimestamp?.let{java.text.SimpleDateFormat("HH:mm",java.util.Locale.getDefault()).format(java.util.Date(it*1000))}).joinToString("–")
                        listOf(times,program.title,program.description).filter{it.isNotBlank()}.joinToString("\n")
                    }
                    PremiumDialogs.builder(context).setTitle("دليل البرامج · ${channel.name}").setItems(lines.toTypedArray()){_,_->}.show()
                }.onFailure{toast(local("Could not load EPG from the source","ما قدرنا نحمّل دليل البرامج من المصدر"))}
            }
        }
    }
    private fun button(s:String,x:Int,y:Int,w:Int,h:Int,action:()->Unit):TextView=
        if(atlas) Atlas.row(stage!!,s,x,y,w,h,action=action).apply{gravity=Gravity.LEFT or Gravity.CENTER_VERTICAL} else text(s,x,y,w,h).apply{
            id=View.generateViewId();isFocusable=true;isFocusableInTouchMode=true;isClickable=true
            fun rowSurface(focused:Boolean)=when{harak->Harak.box(focus=focused);screen.modern->screen.modernSurface(focused);else->surface(if(focused)accent else 0x44182438)}
            background=rowSurface(false);if(harak||screen.modern)setPadding(18,0,18,0)
            setOnFocusChangeListener{_,f->background=rowSurface(f)}
            setOnClickListener{action()};contentDescription=s
        }
    private fun focus(v:View?){v?.requestFocus()}
    private fun styledHeader(){BackButton.add(stage!!,accent){screen.back()}}
    private fun header(title:String,atlasAlreadyLeft:Boolean=false){
        BackButton.add(stage!!,accent){screen.back()}
        if(atlas){Atlas.heading(stage!!,title,"أطلس  /  مكتبة المشاهدة",leftFirst=atlasAlreadyLeft);return}
        if(harak){harakNavRows=Harak.chrome(stage!!,screen,title,when(mode){"live"->1;"movie"->2;else->3});return}
        text("universe-Alaa",120,30,550,75,42f).setTextColor(accent)
        text(title,800,30,1072,75,43f)
    }
    fun homeEntries():List<MediaEntry> = if(ensureBrowseIndex())browseIndex!!.home else emptyList()
    fun homeCount(kind:String):Int = if(ensureBrowseIndex())browseIndex!!.count(kind) else 0
    fun openSaved(saved:String) {
        if(!requireConnection())return
        mode="live";category=saved;offset=0;catOffset=0;screen.live()
    }
    fun openHomeEntry(e:MediaEntry) {
        if(!testMode&&!repository.isVisible(e))return
        selected=e
        screen.detailOrigin="home"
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
        image.scaleType=ImageView.ScaleType.FIT_CENTER;image.tag="poster-artwork-"+e.id
        val request={
            if(image.isAttachedToWindow && (testMode||repository.isVisible(e)))
                com.bumptech.glide.Glide.with(context).asBitmap().load(uri.toASCIIString())
                    .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.RESOURCE).skipMemoryCache(false).fitCenter()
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
        val scope=orderScope(false)
        val fav=if(category=="favorites")favorites.toSet() else emptySet()
        val recent=if(category=="recent")recents.toSet() else emptySet()
        // Synchronous: the heavy index was already built on the worker. Computing the
        // select+order inline here (and caching it) removes the async round-trip whose
        // dropped result used to strand the page on "جارٍ تحميل المكتبة…" forever.
        val values=index.select(key.kind,key.category,fav,recent)
        val orderedValues=
        if(BrowseIndex.isPacked(values))BrowseIndex.orderedPacked(values,key.draft?:mediaOrder.saved(scope))
        else if(key.kind!="live" && sortMode(key.kind)!="default")sortMedia(values,key.kind)
        else {
            val available=values.map{it.id}
            val ids=key.draft?.let{MediaOrder.merge(it,available)}?:mediaOrder.ids(scope,available)
            BrowseIndex.ordered(values,ids)
        }
        val list=if(key.kind=="live")BrowseIndex.indexLive(orderedValues) else orderedValues
        browseLists[key]=list
        return list
    }
    fun categories(){
        playback.stop();full=false;mode="live";category="";offset=0
        browse("live",!atlas&&!screen.modern)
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
                    result.onFailure{toast(local("Category unavailable. Try again.","الفئة غير متاحة. حاول مرة أخرى."))}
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
        if(kind!="live" && !categoryOnly && VodBrowseStyles.isStyled(VodBrowseStyles.current(context))){
            browseVodStyle(kind);return
        }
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
            val selectedRowIdx=BrowseIndex.page(cats,catOffset,categoryPage).indexOfFirst{c->c.id==category}
            focus(nextCatFocus?.let{catRows.getOrNull(it)}?:previousFocus?.let{stage!!.findViewWithTag<View>(it)}?:catRows.getOrNull(if(selectedRowIdx>=0)selectedRowIdx else 0)?:catRows.firstOrNull());nextCatFocus=null;return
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
                    "series"->{season=0;seasonOffset=0;episodeOffset=0;episodeList=emptyList();screen.detailOrigin=null;nextCardFocus=i;screen.seriesDetail()}
                    else->{screen.detailOrigin=null;nextCardFocus=i;screen.movieDetail()}
                }
            }.also{v->
                v.tag="provider-entry-${e.id}"
                if(live){
                    bindMove(v,false,e.id)
                    val badgeSize=44
                    val badge=ImageView(context).apply{
                        tag="channel-logo-${e.id}"
                        scaleType=ImageView.ScaleType.FIT_CENTER
                        isFocusable=false;isClickable=false
                        background=surface(0x22ffffff.toInt())
                        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }
                    stage!!.put(badge,x+14,y+(h-badgeSize)/2,badgeSize,badgeSize)
                    bindChannelLogo(e,badge,accent,64)
                    v.addOnLayoutChangeListener{row,_,t0,_,b0,_,ot0,_,ob0->
                        if(b0-t0!=ob0-ot0){val scale=(b0-t0).toFloat()/h; row.setPadding((74*scale).toInt(),0,(18*scale).toInt(),0)}
                    }
                }
                if(!live){
                    text(e.name.take(1),x+14,y+28,w-28,if(harak)220 else 265,60f).apply{gravity=Gravity.CENTER;setTextColor(accent)}
                    // Portrait 2:3, centered — full artwork, never cropped.
                    if(harak) artwork(e,x+23,y+5,160,240) else artwork(e,x+28,y+5,197,295)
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
        val selectedCatRowId=BrowseIndex.page(cats,catOffset,categoryPage).indexOfFirst{c->c.id==category}.let{idx->catRows.getOrNull(if(idx>=0)idx else 0)?.id?:catRows.firstOrNull()?.id}
        cards.forEachIndexed{i,v->
            v.nextFocusLeftId=if(live||i%5==0)selectedCatRowId?:v.id else cards[i-1].id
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
        if(items.isEmpty())text(if(indexFailed)local("Unavailable","غير متاحة. حاول مرة أخرى.") else if(!indexReady()||listKey() in pendingLists)local("Loading…","جارٍ التحميل…") else local("No items in this category","لا يوجد محتوى في هذه الفئة"),if(harak)738 else 520,380,if(live)500 else 1000,100,34f)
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
            val fav=button(local("Favorite","المفضّلة"),previewX,if(harak)718 else 890,if(harak)588 else 360,64){selected?.let{if(!favorites.add(identity(it)))favorites.remove(identity(it));saveState();toast(local("Favorites updated","تم تحديث المفضلة"))}}
            open.tag="provider-fullscreen";fav.tag="provider-favorite"
            cards.forEach{it.nextFocusRightId=open.id};open.nextFocusLeftId=cards.firstOrNull()?.id?:open.id
            fav.nextFocusLeftId=open.nextFocusLeftId;fav.nextFocusUpId=open.id
            bindStatus(text("",previewX,if(harak)820 else 968,previewWidth,46,23f))
            playback.zap={delta->zap(delta)}
            open.nextFocusDownId=fav.id
        }
        if(currentList.isNotEmpty()||moving!=null){val range="${offset+1}–${offset+items.size} / ${currentList.size}"
        text(if(moving!=null)moveHint() else "$range   ·   "+local("Hold OK for options   ·   Back","اضغط مطوّلاً على OK للخيارات   ·   رجوع"),if(harak)738 else 490,1015,if(harak)1138 else 1380,45,24f)}
        focus(nextCatFocus?.let{catRows.getOrNull(it)} ?: nextCardFocus?.let{cards.getOrNull(it.coerceAtMost(cards.lastIndex))} ?: previousFocus?.let{stage!!.findViewWithTag<View>(it)} ?: cards.firstOrNull() ?: catRows.firstOrNull())
        nextCatFocus=null;if(cards.isNotEmpty())nextCardFocus=null
    }
    // ── VOD browse styles (Cinematic / Poster wall / Tiles / Gold) ─────────
    // Separate from themes; one persisted setting for Movies + Series, all 6 themes.
    private fun vodCountFor(c: MediaCategory, kind: String): Int {
        val snap = snapshot ?: return 0
        if (c.id == "") return snap.entries.count { it.kind == kind }
        if (c.id == "favorites") return snap.entries.count { it.kind == kind && identity(it) in favorites }
        if (c.id == "recent") return snap.entries.count { it.kind == kind && identity(it) in recents }
        return snap.entries.count { it.kind == kind && (it.categoryId == c.id || c.id in it.categoryIds) }
    }
    private fun vodCatTitle(c: MediaCategory): String = when (c.id) {
        "" -> "الكل"
        "favorites" -> "المفضلة"
        "recent" -> "المشاهدة الأخيرة"
        else -> VodBrowseStyles.lri(c.name)
    }
    private fun vodOpen(e: MediaEntry) {
        selected = e; recents.add(identity(e)); saveState()
        when (e.kind) {
            "series" -> { season = 0; seasonOffset = 0; episodeOffset = 0; episodeList = emptyList(); screen.seriesDetail() }
            else -> screen.movieDetail()
        }
    }
    private fun browseVodStyle(kind: String) {
        val style = VodBrowseStyles.current(context)
        when (style) {
            "cinematic" -> vodCinematic(kind)
            "posterwall" -> vodPosterWall(kind)
            "tiles" -> vodTiles(kind)
            "gold" -> vodGold(kind)
            else -> browseAtlas(kind)
        }
        // remember focus position when returning
        stage?.let { s ->
            s.swipe = { x, y, dx, dy ->
                val forward = if (kotlin.math.abs(dy) >= kotlin.math.abs(dx)) dy < 0 else dx < 0
                if (forward) offset += 10 else offset -= 10
                val total = currentList.size
                offset = offset.coerceIn(0, maxOf(0, ((total - 1) / 10) * 10))
                browse(kind)
            }
        }
    }
    private fun vodFocusAnim(v: View) {
        v.setOnFocusChangeListener { view, f ->
            view.animate().scaleX(if (f) 1.05f else 1f).scaleY(if (f) 1.05f else 1f).setDuration(120).start()
        }
    }
    private var vodPreviousFocus: String? = null
    /** Shared vector icon (Material Symbols Rounded 400) tinted + sized for compound drawables. */
    private fun vecIcon(res: Int, tint: Int, sizeDp: Int): android.graphics.drawable.Drawable? {
        val d = androidx.core.content.ContextCompat.getDrawable(context, res)?.mutate() ?: return null
        d.setTint(tint)
        val px = (sizeDp * context.resources.displayMetrics.density).toInt()
        d.setBounds(0, 0, px, px)
        return d
    }

    private fun vodStageSetup(tag: String, kind: String): Boolean {
        val samePage = stage?.parent === screen && stage?.tag == tag
        if (samePage) vodPreviousFocus = screen.findFocus()?.tag as? String
        reset()
        stage!!.tag = tag
        stage!!.layoutDirection = View.LAYOUT_DIRECTION_LTR
        return samePage
    }
    private fun vodLabel(value: String, x: Int, y: Int, w: Int, h: Int, size: Float, color: Int, bold: Boolean = false, center: Boolean = false, right: Boolean = true): TextView {
        val v = TextView(context).apply {
            text = value; textSize = size; setTextColor(color)
            includeFontPadding = false
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            gravity = if (center) Gravity.CENTER else (Gravity.CENTER_VERTICAL or if (right) Gravity.RIGHT else Gravity.LEFT)
            if (bold) typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        stage!!.put(v, x, y, w, h, size)
        return v
    }
    private fun vodCard(entry: MediaEntry, x: Int, y: Int, w: Int, h: Int, action: () -> Unit, maxLines: Int = 2, showBadge: Boolean = true, badgeColor: Int = 0xFF8B6CFF.toInt(), showText: Boolean = true): TextView {
        val v = TextView(context).apply {
            id = View.generateViewId(); isFocusable = true; isFocusableInTouchMode = true; isClickable = true
            tag = "vod-card-${entry.id}"
            contentDescription = VodBrowseStyles.displayTitle(entry)
            text = if (showText) VodBrowseStyles.displayTitle(entry) else ""
            textSize = 16f; setTextColor(Color.WHITE)
            includeFontPadding = false; this.maxLines = maxLines
            ellipsize = android.text.TextUtils.TruncateAt.END
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            gravity = Gravity.CENTER or Gravity.BOTTOM
            setPadding(8, 0, 8, 8)
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 18f; setStroke(2, 0xFF2A2A3A.toInt())
            }
            setOnClickListener { action() }
        }
        stage!!.put(v, x, y, w, h)
        // image
        if (entry.icon.isNotBlank()) {
            artwork(entry, x + 4, y + 4, w - 8, h - 48)
        } else {
            vodLabel(VodBrowseStyles.displayTitle(entry).take(1), x + 16, y + 60, w - 32, 120, 56f, 0xFF8B6CFF.toInt(), true, true)
        }
        if (showBadge) {
            val badge = VodBrowseStyles.badgeFor(entry)
            if (badge != null) {
                val b = vodLabel(VodBrowseStyles.lri(badge), x + 8, y + 8, 56, 28, 13f, Color.WHITE, true, true)
                b.background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 10f; setColor(badgeColor) }
                b.setPadding(4, 0, 4, 0)
                b.tag = "vod-badge-${entry.id}"
            }
        }
        // focus ring via background swap
        val normalBg = v.background
        v.setOnFocusChangeListener { view, f ->
            if (f) {
                (view.background as? android.graphics.drawable.GradientDrawable)?.setStroke(3, Color.WHITE)
                view.animate().scaleX(1.05f).scaleY(1.05f).setDuration(120).start()
            } else {
                (view.background as? android.graphics.drawable.GradientDrawable)?.setStroke(2, 0xFF2A2A3A.toInt())
                view.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }
        }
        return v
    }
    private fun vodTopBar(sectionTitle: String, kind: String) {
        // One header row, x>=130 so Back (24..98) never covers text; nav on its own row.
        vodLabel("UNIVERSE", 130, 28, 220, 44, 26f, Color.WHITE, true, false, false)
        val badge = vodLabel("ATLAS", 360, 32, 110, 36, 18f, Color.WHITE, true, true)
        badge.background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 14f; setColor(0xFF8B6CFF.toInt()) }
        vodLabel(sectionTitle, 490, 30, 560, 48, 32f, Color.WHITE, true, false, false)
        val nav = listOf("مباشر" to "live", "أفلام" to "movie", "مسلسلات" to "series", "بحث" to "search")
        val navViews = nav.mapIndexed { i, (label, target) ->
            val v = TextView(context).apply {
                text = label; textSize = 20f; gravity = Gravity.CENTER; setTextColor(if (target == kind) Color.WHITE else 0xFFB9BDD5.toInt())
                id = View.generateViewId(); isFocusable = true; isFocusableInTouchMode = true; isClickable = true
                tag = "vod-nav-$target"
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 18f; setColor(if (target == kind) 0xFF8B6CFF.toInt() else 0xFF1B1F33.toInt()) }
                setOnClickListener {
                    when (target) {
                        "live" -> screen.live()
                        "movie" -> screen.catalogue(false)
                        "series" -> screen.catalogue(true)
                        else -> showQuickSearch()
                    }
                }
            }
            stage!!.put(v, 130 + i * 150, 110, 140, 44, 20f)
            v
        }
        navViews.forEachIndexed { i, v ->
            v.nextFocusLeftId = navViews.getOrNull(i - 1)?.id ?: v.id
            v.nextFocusRightId = navViews.getOrNull(i + 1)?.id ?: v.id
        }
    }
    private fun vodCinematic(kind: String) {
        vodStageSetup("vod-cinematic-$kind", kind)
        val s = stage!!
        // hero backdrop (focused item poster, dimmed with gradient, no blur)
        currentList = entries()
        offset = offset.coerceIn(0, maxOf(0, currentList.size - 1))
        val items = BrowseIndex.page(currentList, offset, 10)
        // backdrop
        val backdrop = View(context).apply {
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xFF3B2A6B.toInt(), 0xFF07070C.toInt())
            )
            tag = "vod-cinematic-backdrop"
        }
        s.put(backdrop, 0, 0, 1920, 620)
        var heroTitle: TextView? = null
        var heroMeta: TextView? = null
        var heroLabel: TextView? = null
        var heroEntry: MediaEntry? = null
        fun setHero(e: MediaEntry?) {
            heroEntry = e
            val title = e?.let { VodBrowseStyles.displayTitle(it) } ?: if (kind == "movie") "الأفلام" else "المسلسلات"
            val catName = allCategories().firstOrNull { it.id == category }?.let { vodCatTitle(it) } ?: "الكل"
            val section = if (kind == "movie") "أفلام" else "مسلسلات"
            heroLabel?.text = section + " · " + catName
            heroTitle?.text = VodBrowseStyles.lri(title)
            val badge = e?.let { VodBrowseStyles.badgeFor(it) } ?: ""
            val year = e?.releaseYear?.let { VodBrowseStyles.arDigits(it) } ?: ""
            heroMeta?.text = listOfNotNull(badge, year).filter { it.isNotBlank() }.joinToString(" · ")
        }
        vodTopBar(if (kind == "movie") "الأفلام" else "المسلسلات", kind)
        // hero text right side
        heroLabel = vodLabel("", 1120, 110, 700, 32, 20f, 0xFFB9BDD5.toInt(), false, false, true)
        heroTitle = vodLabel("", 920, 140, 900, 84, 52f, Color.WHITE, true, false, true).apply { tag = "vod-hero-title"; maxLines = 1 }
        heroMeta = vodLabel("", 1120, 235, 700, 36, 22f, 0xFFE9E3FF.toInt(), false, false, true)
        // hero buttons
        val focused0 = items.firstOrNull()
        val heroPlay = TextView(context).apply {
            text = "تشغيل"; textSize = 22f; gravity = Gravity.CENTER; setTextColor(0xFF111629.toInt())
            setCompoundDrawables(vecIcon(R.drawable.ic_play_arrow, 0xFF111629.toInt(), 24), null, null, null); compoundDrawablePadding = (8 * context.resources.displayMetrics.density).toInt()
            id = View.generateViewId(); isFocusable = true; isFocusableInTouchMode = true; isClickable = true
            tag = "vod-hero-play"
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 28f; setColor(Color.WHITE) }
            setOnClickListener { heroEntry?.let { vodOpen(it) } }
        }
        s.put(heroPlay, 1480, 300, 220, 56)
        val heroFav = TextView(context).apply {
            text = "للمفضلة"; textSize = 20f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            setCompoundDrawables(vecIcon(R.drawable.ic_favorite_border, Color.WHITE, 24), null, null, null); compoundDrawablePadding = (8 * context.resources.displayMetrics.density).toInt()
            id = View.generateViewId(); isFocusable = true; isFocusableInTouchMode = true; isClickable = true
            tag = "vod-hero-fav"
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 28f; setColor(0x33FFFFFF.toInt()) }
            setOnClickListener { heroEntry?.let { if(!favorites.add(identity(it)))favorites.remove(identity(it)); saveState(); this@apply.setCompoundDrawables(vecIcon(if(identity(it) in favorites) R.drawable.ic_favorite else R.drawable.ic_favorite_border, Color.WHITE, 24), null, null, null) } }
        }
        s.put(heroFav, 1300, 300, 180, 56)
        val heroDetails = TextView(context).apply {
            text = "التفاصيل"; textSize = 20f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            id = View.generateViewId(); isFocusable = true; isFocusableInTouchMode = true; isClickable = true
            tag = "vod-hero-details"
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 28f; setColor(0x33FFFFFF.toInt()) }
            setOnClickListener { heroEntry?.let { vodOpen(it) } }
        }
        s.put(heroDetails, 1120, 300, 180, 56)
        heroPlay.nextFocusLeftId = heroFav.id
        heroPlay.nextFocusRightId = heroPlay.id
        heroFav.nextFocusLeftId = heroDetails.id
        heroFav.nextFocusRightId = heroPlay.id
        heroDetails.nextFocusLeftId = heroDetails.id
        heroDetails.nextFocusRightId = heroFav.id
        setHero(focused0)
        // category chips
        val cats = allCategories()
        catOffset = catOffset.coerceIn(0, maxOf(0, cats.size - 10))
        val chipPage = BrowseIndex.page(cats, catOffset, 10)
        val chips = chipPage.mapIndexed { i, c ->
            val isSel = c.id == category
            val v = TextView(context).apply {
                text = vodCatTitle(c); textSize = 20f; gravity = Gravity.CENTER; setTextColor(if (isSel) Color.WHITE else 0xFFB9BDD5.toInt())
                id = View.generateViewId(); isFocusable = true; isFocusableInTouchMode = true; isClickable = true
                tag = "vod-cat-${c.id}"
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 20f; if (isSel) setColor(0xFF8B6CFF.toInt()) else setColor(0xFF1B1F33.toInt()) }
                setOnClickListener { category = c.id; offset = 0; catOffset = catOffset.coerceIn(0, maxOf(0, cats.size - 10)); nextCatFocus = i; browse(kind); loadOpenedCategory(c) }
            }
            val x = 54 + i * 182
            s.put(v, x, 650, 170, 48)
            v.setOnFocusChangeListener { view, f -> view.animate().scaleX(if (f) 1.05f else 1f).scaleY(if (f) 1.05f else 1f).setDuration(120).start() }
            v.setOnKeyListener { _, key, event ->
                if (event.action != KeyEvent.ACTION_DOWN) false
                else if (key == KeyEvent.KEYCODE_DPAD_RIGHT && i == chipPage.lastIndex && catOffset + 10 < cats.size) { catOffset++; nextCatFocus = i; browse(kind); true }
                else if (key == KeyEvent.KEYCODE_DPAD_LEFT && i == 0 && catOffset > 0) { catOffset--; nextCatFocus = 0; browse(kind); true }
                else false
            }
            v
        }
        // poster row
        val cards = items.mapIndexed { i, e ->
            val x = 54 + i * 186
            val v = vodCard(e, x, 730, 186, 310, { nextCardFocus = i; vodOpen(e) }, maxLines = 1)
            v.setOnFocusChangeListener { view, f ->
                if (f) {
                    (view.background as? android.graphics.drawable.GradientDrawable)?.setStroke(3, Color.WHITE)
                    view.animate().scaleX(1.05f).scaleY(1.05f).setDuration(120).start()
                    setHero(e)
                } else {
                    (view.background as? android.graphics.drawable.GradientDrawable)?.setStroke(2, 0xFF2A2A3A.toInt())
                    view.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                }
            }
            v.setOnKeyListener { _, key, event ->
                if (event.action != KeyEvent.ACTION_DOWN) false
                else if (key == KeyEvent.KEYCODE_DPAD_DOWN && offset + 10 < currentList.size) { offset += 10; nextCardFocus = i; browse(kind); true }
                else if (key == KeyEvent.KEYCODE_DPAD_UP && offset > 0) { offset -= 10; nextCardFocus = i; browse(kind); true }
                else false
            }
            v
        }
        // wiring
        chips.forEachIndexed { i, v -> v.nextFocusDownId = cards.firstOrNull()?.id ?: v.id; v.nextFocusUpId = heroPlay.id; v.nextFocusLeftId = chips.getOrNull(i - 1)?.id ?: v.id; v.nextFocusRightId = chips.getOrNull(i + 1)?.id ?: v.id }
        cards.forEachIndexed { i, v -> v.nextFocusUpId = chips.firstOrNull()?.id ?: v.id; v.nextFocusDownId = v.id; v.nextFocusLeftId = cards.getOrNull(i - 1)?.id ?: v.id; v.nextFocusRightId = cards.getOrNull(i + 1)?.id ?: v.id }
        if (items.isEmpty()) vodLabel(if (!indexReady()) "جارٍ التحميل…" else "لا يوجد محتوى في هذه الفئة", 54, 790, 1200, 60, 30f, Color.WHITE)
        BackButton.add(s, accent) { screen.back() }
        focus(nextCardFocus?.let { cards.getOrNull(it) } ?: nextCatFocus?.let { chips.getOrNull(it) } ?: vodPreviousFocus?.let { s.findViewWithTag<View>(it) } ?: cards.firstOrNull() ?: chips.firstOrNull() ?: heroPlay)
        vodPreviousFocus = null; nextCardFocus = null; nextCatFocus = null
    }
    private fun vodPosterWall(kind: String) {
        vodStageSetup("vod-posterwall-$kind", kind)
        val s = stage!!
        vodTopBar(if (kind == "movie") "الأفلام" else "المسلسلات", kind)
        val cats = allCategories()
        currentList = entries()
        val total = currentList.size
        // Right rail 400dp
        val railX = 96; val railW = 400
        val title = if (kind == "movie") "الأفلام" else "المسلسلات"
        vodLabel(title, railX, 100, railW, 64, 48f, Color.WHITE, true, false, true).tag = "vod-rail-title"
        vodLabel("أطلس / مكتبة المشاهدة", railX, 170, railW, 32, 20f, 0xFFB9BDD5.toInt(), false, false, true)
        // search field
        val search = TextView(context).apply {
            text = "بحث سريع"; textSize = 20f; setTextColor(0xFFB9BDD5.toInt()); gravity = Gravity.CENTER
            setCompoundDrawables(vecIcon(R.drawable.ic_search, 0xFFB9BDD5.toInt(), 24), null, null, null); compoundDrawablePadding = (8 * context.resources.displayMetrics.density).toInt()
            id = View.generateViewId(); isFocusable = true; isFocusableInTouchMode = true; isClickable = true
            tag = "vod-posterwall-search"
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 12f; setColor(0xFF1B1F33.toInt()) }
            setOnClickListener { showQuickSearch() }
        }
        s.put(search, railX, 220, railW, 52)
        // vertical category list with counts
        catOffset = catOffset.coerceIn(0, maxOf(0, cats.size - 9))
        val catPage = BrowseIndex.page(cats, catOffset, 9)
        val catViews = catPage.mapIndexed { i, c ->
            val isSel = c.id == category
            val count = vodCountFor(c, kind)
            val v = TextView(context).apply {
                text = vodCatTitle(c) + "  ·  " + VodBrowseStyles.arDigits(count)
                textSize = 24f; setTextColor(if (isSel) 0xFF111629.toInt() else Color.WHITE)
                gravity = Gravity.CENTER_VERTICAL or Gravity.RIGHT
                setPadding(20, 0, 20, 0)
                id = View.generateViewId(); isFocusable = true; isFocusableInTouchMode = true; isClickable = true
                tag = "vod-cat-${c.id}"
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = 14f
                    if (isSel) setColor(0xFFE9E3FF.toInt()) else setColor(Color.TRANSPARENT)
                }
                if (isSel) typeface = android.graphics.Typeface.DEFAULT_BOLD
                setOnClickListener { category = c.id; offset = 0; nextCatFocus = i; browse(kind); loadOpenedCategory(c) }
                setOnKeyListener { _, key, event ->
                    if (event.action != KeyEvent.ACTION_DOWN) false
                    else if (key == KeyEvent.KEYCODE_DPAD_DOWN && i == catPage.lastIndex && catOffset + 9 < cats.size) { catOffset++; nextCatFocus = i; browse(kind); true }
                    else if (key == KeyEvent.KEYCODE_DPAD_UP && i == 0 && catOffset > 0) { catOffset--; nextCatFocus = 0; browse(kind); true }
                    else false
                }
            }
            s.put(v, railX, 300 + i * 84, railW, 76)
            v.setOnFocusChangeListener { view, f -> view.animate().scaleX(if (f) 1.05f else 1f).scaleY(if (f) 1.05f else 1f).setDuration(120).start() }
            v
        }
        s.put(View(context).apply { setBackgroundColor(0xFF303554.toInt()) }, railX, 260, railW, 2)
        // main header
        val catName = allCategories().firstOrNull { it.id == category }?.let { vodCatTitle(it) } ?: "الكل"
        val noun = if (kind == "movie") "فيلم" else "مسلسل"
        vodLabel(catName + " · " + VodBrowseStyles.arCount(total, noun), 966, 100, 900, 44, 30f, Color.WHITE, true, false, true).tag = "vod-posterwall-count"
        val sort = TextView(context).apply {
            text = sortLabel(kind); textSize = 20f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            id = View.generateViewId(); isFocusable = true; isFocusableInTouchMode = true; isClickable = true
            tag = "vod-posterwall-sort"
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 20f; setColor(0xFF1B1F33.toInt()) }
            setOnClickListener { showSortOptions(kind) }
        }
        s.put(sort, 1050, 100, 320, 44)
        // grid 5 columns
        offset = offset.coerceIn(0, maxOf(0, total - 1))
        val items = BrowseIndex.page(currentList, offset, 10)
        val cards = items.mapIndexed { i, e ->
            val col = i % 5; val row = i / 5
            val x = 520 + col * 288; val y = 180 + row * 420
            val v = vodCard(e, x, y, 268, 400, { nextCardFocus = i; vodOpen(e) }, maxLines = 2, showText = false)
            // title below poster
            val titleView = vodLabel(VodBrowseStyles.lri(VodBrowseStyles.displayTitle(e)), x, y + 348, 268, 44, 20f, Color.WHITE, false, true)
            titleView.maxLines = 2; titleView.ellipsize = android.text.TextUtils.TruncateAt.END
            titleView.tag = "vod-title-${e.id}"
            val year = e.releaseYear?.let { VodBrowseStyles.arDigits(it) } ?: ""
            if (year.isNotBlank()) vodLabel(VodBrowseStyles.lri(year), x, y + 392, 268, 30, 18f, 0xFFB9BDD5.toInt(), false, true).tag = "vod-year-${e.id}"
            v.setOnKeyListener { _, key, event ->
                if (event.action != KeyEvent.ACTION_DOWN) false
                else if (key == KeyEvent.KEYCODE_DPAD_DOWN && row == 1 && offset + 10 < total) { offset += 10; nextCardFocus = i - 5; browse(kind); true }
                else if (key == KeyEvent.KEYCODE_DPAD_UP && row == 0 && offset > 0) { offset -= 10; nextCardFocus = i + 5; browse(kind); true }
                else false
            }
            v
        }
        cards.forEachIndexed { i, v ->
            v.nextFocusLeftId = cards.getOrNull(i - 1)?.id ?: v.id
            v.nextFocusRightId = cards.getOrNull(i + 1)?.id ?: v.id
            v.nextFocusUpId = cards.getOrNull(i - 5)?.id ?: sort.id
            v.nextFocusDownId = cards.getOrNull(i + 5)?.id ?: v.id
        }
        catViews.forEachIndexed { i, v ->
            v.nextFocusDownId = catViews.getOrNull(i + 1)?.id ?: v.id
            v.nextFocusUpId = catViews.getOrNull(i - 1)?.id ?: v.id
            v.nextFocusLeftId = cards.firstOrNull()?.id ?: v.id
        }
        if (items.isEmpty()) vodLabel(if (!indexReady()) "جارٍ التحميل…" else "لا يوجد محتوى في هذه الفئة", 54, 300, 1200, 60, 30f, Color.WHITE)
        BackButton.add(s, accent) { screen.back() }
        focus(nextCardFocus?.let { cards.getOrNull(it) } ?: nextCatFocus?.let { catViews.getOrNull(it) } ?: vodPreviousFocus?.let { s.findViewWithTag<View>(it) } ?: cards.firstOrNull() ?: catViews.firstOrNull() ?: search)
        vodPreviousFocus = null; nextCardFocus = null; nextCatFocus = null
    }
    private fun vodTiles(kind: String) {
        vodStageSetup("vod-tiles-$kind", kind)
        val s = stage!!
        val bg = View(context).apply {
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(android.graphics.Color.parseColor("#0D1B3D"), android.graphics.Color.parseColor("#05070F"))
            )
        }
        s.put(bg, 0, 0, 1920, 1080)
        val title = if (kind == "movie") "الأفلام" else "المسلسلات"
        vodLabel(title, 54, 30, 600, 64, 48f, Color.WHITE, true, false, true).tag = "vod-tiles-title"
        vodTopBar(title, kind)
        val cats = allCategories()
        currentList = entries()
        // search + sort
        val search = TextView(context).apply {
            text = "بحث"; textSize = 20f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            setCompoundDrawables(vecIcon(R.drawable.ic_search, Color.WHITE, 24), null, null, null); compoundDrawablePadding = (8 * context.resources.displayMetrics.density).toInt()
            id = View.generateViewId(); isFocusable = true; isFocusableInTouchMode = true; isClickable = true
            tag = "vod-tiles-search"
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 20f; setColor(0xFF2F6BFF.toInt()) }
            setOnClickListener { showQuickSearch() }
        }
        s.put(search, 1000, 30, 200, 44)
        val sort = TextView(context).apply {
            text = sortLabel(kind); textSize = 20f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            id = View.generateViewId(); isFocusable = true; isFocusableInTouchMode = true; isClickable = true
            tag = "vod-tiles-sort"
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 20f; setColor(0xFF1B2A4A.toInt()) }
            setOnClickListener { showSortOptions(kind) }
        }
        s.put(sort, 1220, 30, 320, 44)
        // category tiles row
        catOffset = catOffset.coerceIn(0, maxOf(0, cats.size - 10))
        val catPage = BrowseIndex.page(cats, catOffset, 10)
        val catViews = catPage.mapIndexed { i, c ->
            val isSel = c.id == category
            val v = TextView(context).apply {
                text = vodCatTitle(c) + "\n" + VodBrowseStyles.arDigits(vodCountFor(c, kind))
                textSize = 20f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
                maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
                id = View.generateViewId(); isFocusable = true; isFocusableInTouchMode = true; isClickable = true
                tag = "vod-cat-${c.id}"
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = 16f; setColor(if (isSel) 0xFF2F6BFF.toInt() else 0xFF1B2A4A.toInt())
                }
                setOnClickListener { category = c.id; offset = 0; nextCatFocus = i; browse(kind); loadOpenedCategory(c) }
            }
            val x = 54 + i * 182
            s.put(v, x, 160, 170, 110)
            // horizontal focus handled by nextFocusLeft/Right wiring below; last/first chip pages categories
            v.setOnFocusChangeListener { view, f -> view.animate().scaleX(if (f) 1.05f else 1f).scaleY(if (f) 1.05f else 1f).setDuration(120).start() }
            v.setOnKeyListener { _, key, event ->
                if (event.action != KeyEvent.ACTION_DOWN) false
                else if (key == KeyEvent.KEYCODE_DPAD_RIGHT && i == catPage.lastIndex && catOffset + 10 < cats.size) { catOffset++; nextCatFocus = i; browse(kind); true }
                else if (key == KeyEvent.KEYCODE_DPAD_LEFT && i == 0 && catOffset > 0) { catOffset--; nextCatFocus = 0; browse(kind); true }
                else false
            }
            v
        }
        // grid
        val total = currentList.size
        offset = offset.coerceIn(0, maxOf(0, total - 1))
        val items = BrowseIndex.page(currentList, offset, 10)
        val cards = items.mapIndexed { i, e ->
            val col = i % 5; val row = i / 5
            val x = 54 + col * 372; val y = 300 + row * 370
            val v = TextView(context).apply {
                text = VodBrowseStyles.displayTitle(e); textSize = 20f; setTextColor(Color.WHITE)
                gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
                setPadding(12, 0, 12, 44)
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                textDirection = View.TEXT_DIRECTION_FIRST_STRONG
                id = View.generateViewId(); isFocusable = true; isFocusableInTouchMode = true; isClickable = true
                tag = "vod-card-${e.id}"
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 20f; setColor(0xFF16213A.toInt()); setStroke(2, 0xFF2A4A7A.toInt()) }
                setOnClickListener { nextCardFocus = i; vodOpen(e) }
                setOnKeyListener { _, key, event ->
                    if (event.action != KeyEvent.ACTION_DOWN) false
                    else if (key == KeyEvent.KEYCODE_DPAD_DOWN && row == 1 && offset + 10 < total) { offset += 10; nextCardFocus = i - 5; browse(kind); true }
                    else if (key == KeyEvent.KEYCODE_DPAD_UP && row == 0 && offset > 0) { offset -= 10; nextCardFocus = i + 5; browse(kind); true }
                    else false
                }
            }
            s.put(v, x, y, 360, 350)
            if (e.icon.isNotBlank()) artwork(e, x + 6, y + 6, 348, 280)
            val badge = VodBrowseStyles.badgeFor(e)
            if (badge != null) {
                val b = vodLabel(VodBrowseStyles.lri(badge), x + 12, y + 12, 70, 32, 16f, Color.WHITE, true, true)
                b.background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 12f; setColor(0xFFC2410C.toInt()) }
                b.tag = "vod-badge-${e.id}"
            }
            val year = e.releaseYear?.let { VodBrowseStyles.arDigits(it) } ?: ""
            if (year.isNotBlank()) vodLabel(VodBrowseStyles.lri(year), x + 12, y + 308, 336, 32, 18f, 0xFFB9BDD5.toInt(), false, true)
            v.setOnFocusChangeListener { view, f ->
                if (f) {
                    view.background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 20f; setColor(0xFFC2410C.toInt()); setStroke(4, Color.WHITE) }
                    view.animate().scaleX(1.06f).scaleY(1.06f).setDuration(120).start()
                } else {
                    view.background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 20f; setColor(0xFF16213A.toInt()); setStroke(2, 0xFF2A4A7A.toInt()) }
                    view.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                }
            }
            v
        }
        cards.forEachIndexed { i, v ->
            v.nextFocusUpId = cards.getOrNull(i - 5)?.id ?: catViews.firstOrNull()?.id ?: v.id
            v.nextFocusDownId = cards.getOrNull(i + 5)?.id ?: v.id
            v.nextFocusLeftId = cards.getOrNull(i - 1)?.id ?: v.id
            v.nextFocusRightId = cards.getOrNull(i + 1)?.id ?: v.id
        }
        catViews.forEachIndexed { i, v ->
            v.nextFocusDownId = cards.firstOrNull()?.id ?: v.id
            v.nextFocusUpId = search.id
            v.nextFocusLeftId = catViews.getOrNull(i - 1)?.id ?: v.id
            v.nextFocusRightId = catViews.getOrNull(i + 1)?.id ?: v.id
        }
        if (items.isEmpty()) vodLabel(if (!indexReady()) "جارٍ التحميل…" else "لا يوجد محتوى في هذه الفئة", 54, 420, 1200, 60, 30f, Color.WHITE)
        BackButton.add(s, accent) { screen.back() }
        focus(nextCardFocus?.let { cards.getOrNull(it) } ?: nextCatFocus?.let { catViews.getOrNull(it) } ?: vodPreviousFocus?.let { s.findViewWithTag<View>(it) } ?: cards.firstOrNull() ?: catViews.firstOrNull() ?: search)
        vodPreviousFocus = null; nextCardFocus = null; nextCatFocus = null
    }
    private fun vodGold(kind: String) {
        vodStageSetup("vod-gold-$kind", kind)
        val s = stage!!
        // soft gold glow top-right (gradient only, no blur)
        val glow = View(context).apply {
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TR_BL,
                intArrayOf(0x44D4A64A.toInt(), 0x000C0A07.toInt())
            )
        }
        s.put(glow, 0, 0, 1920, 420)
        val title = if (kind == "movie") "الأفلام" else "المسلسلات"
        val gt = vodLabel(title, 54, 30, 700, 80, 58f, 0xFFF7E3A1.toInt(), true, false, true)
        gt.tag = "vod-gold-title"
        vodTopBar(title, kind)
        val cats = allCategories()
        currentList = entries()
        val total = currentList.size
        val catName = allCategories().firstOrNull { it.id == category }?.let { vodCatTitle(it) } ?: "الكل"
        val noun = if (kind == "movie") "فيلم" else "مسلسل"
        vodLabel(catName + " · " + VodBrowseStyles.arCount(total, noun), 54, 120, 900, 40, 24f, 0xFFE9D9A8.toInt(), false, false, true).tag = "vod-gold-count"
        // search + sort outline pills
        val searchPill = TextView(context).apply {
            text = "بحث"; textSize = 20f; gravity = Gravity.CENTER; setTextColor(0xFFF7E3A1.toInt())
            id = View.generateViewId(); isFocusable = true; isFocusableInTouchMode = true; isClickable = true
            tag = "vod-gold-search"
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 20f; setStroke(2, 0xFFD4A64A.toInt()); setColor(Color.TRANSPARENT) }
            setOnClickListener { showQuickSearch() }
        }
        s.put(searchPill, 1400, 120, 180, 48)
        val sortPill = TextView(context).apply {
            text = sortLabel(kind); textSize = 20f; gravity = Gravity.CENTER; setTextColor(0xFFF7E3A1.toInt())
            id = View.generateViewId(); isFocusable = true; isFocusableInTouchMode = true; isClickable = true
            tag = "vod-gold-sort"
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 20f; setStroke(2, 0xFFD4A64A.toInt()); setColor(Color.TRANSPARENT) }
            setOnClickListener { showSortOptions(kind) }
        }
        s.put(sortPill, 1100, 120, 300, 48)
        // category tabs text with gold underline
        catOffset = catOffset.coerceIn(0, maxOf(0, cats.size - 10))
        val catPage = BrowseIndex.page(cats, catOffset, 10)
        val underline = View(context).apply {
            background = android.graphics.drawable.GradientDrawable().apply { setColor(0xFFD4A64A.toInt()); cornerRadius = 2f }
        }
        val catViews = catPage.mapIndexed { i, c ->
            val isSel = c.id == category
            val v = TextView(context).apply {
                text = vodCatTitle(c); textSize = 22f; gravity = Gravity.CENTER
                setTextColor(if (isSel) 0xFFF7E3A1.toInt() else 0xFF8A7A5A.toInt())
                if (isSel) typeface = android.graphics.Typeface.DEFAULT_BOLD
                id = View.generateViewId(); isFocusable = true; isFocusableInTouchMode = true; isClickable = true
                tag = "vod-cat-${c.id}"
                setOnClickListener { category = c.id; offset = 0; nextCatFocus = i; browse(kind); loadOpenedCategory(c) }
            }
            val x = 54 + i * 182
            s.put(v, x, 190, 170, 44)
            if (isSel) {
                val u = View(context).apply { background = android.graphics.drawable.GradientDrawable().apply { setColor(0xFFD4A64A.toInt()); cornerRadius = 2f } }
                s.put(u, x + 10, 236, 150, 4)
            }
            v.setOnFocusChangeListener { view, f -> view.animate().scaleX(if (f) 1.04f else 1f).scaleY(if (f) 1.04f else 1f).setDuration(120).start() }
            v.setOnKeyListener { _, key, event ->
                if (event.action != KeyEvent.ACTION_DOWN) false
                else if (key == KeyEvent.KEYCODE_DPAD_RIGHT && i == catPage.lastIndex && catOffset + 10 < cats.size) { catOffset++; nextCatFocus = i; browse(kind); true }
                else if (key == KeyEvent.KEYCODE_DPAD_LEFT && i == 0 && catOffset > 0) { catOffset--; nextCatFocus = 0; browse(kind); true }
                else false
            }
            v
        }
        // grid 5-col horizontal cards: poster right, title, year, badge
        offset = offset.coerceIn(0, maxOf(0, total - 1))
        val items = BrowseIndex.page(currentList, offset, 10)
        val cards = items.mapIndexed { i, e ->
            val col = i % 5; val row = i / 5
            val x = 54 + col * 372; val y = 300 + row * 380
            val v = TextView(context).apply {
                text = ""; textSize = 20f
                id = View.generateViewId(); isFocusable = true; isFocusableInTouchMode = true; isClickable = true
                tag = "vod-card-${e.id}"
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 20f; setColor(0xFF1A140B.toInt()); setStroke(2, 0xFF3D2F1A.toInt()) }
                setOnClickListener { nextCardFocus = i; vodOpen(e) }
                setOnKeyListener { _, key, event ->
                    if (event.action != KeyEvent.ACTION_DOWN) false
                    else if (key == KeyEvent.KEYCODE_DPAD_DOWN && row == 1 && offset + 10 < total) { offset += 10; nextCardFocus = i - 5; browse(kind); true }
                    else if (key == KeyEvent.KEYCODE_DPAD_UP && row == 0 && offset > 0) { offset -= 10; nextCardFocus = i + 5; browse(kind); true }
                    else false
                }
            }
            s.put(v, x, y, 360, 360)
            // poster on right side of card
            if (e.icon.isNotBlank()) artwork(e, x + 224, y + 10, 126, 180)
            val titleView = vodLabel(VodBrowseStyles.lri(VodBrowseStyles.displayTitle(e)), x + 12, y + 12, 210, 110, 20f, 0xFFF7E3A1.toInt(), false, false, false)
            titleView.maxLines = 3; titleView.ellipsize = android.text.TextUtils.TruncateAt.END
            titleView.tag = "vod-title-${e.id}"
            titleView.gravity = Gravity.TOP or Gravity.LEFT
            val year = e.releaseYear?.let { VodBrowseStyles.arDigits(it) } ?: ""
            if (year.isNotBlank()) vodLabel(VodBrowseStyles.lri(year), x + 12, y + 124, 210, 28, 18f, 0xFFC9B78A.toInt(), false, false, false).tag = "vod-year-${e.id}"
            val badge = VodBrowseStyles.badgeFor(e)
            if (badge != null) {
                val b = vodLabel(VodBrowseStyles.lri(badge) + " ULTRA HD", x + 12, y + 156, 210, 34, 14f, 0xFFF7E3A1.toInt(), true, false, false)
                b.background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 10f; setStroke(1, 0xFFD4A64A.toInt()) }
                b.tag = "vod-badge-${e.id}"
            }
            v.setOnFocusChangeListener { view, f ->
                if (f) {
                    view.background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 20f; setColor(0xFF2A1F0D.toInt()); setStroke(3, 0xFFD4A64A.toInt()) }
                    view.animate().scaleX(1.04f).scaleY(1.04f).setDuration(120).start()
                } else {
                    view.background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 20f; setColor(0xFF1A140B.toInt()); setStroke(2, 0xFF3D2F1A.toInt()) }
                    view.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                }
            }
            v
        }
        cards.forEachIndexed { i, v ->
            v.nextFocusUpId = cards.getOrNull(i - 5)?.id ?: catViews.firstOrNull()?.id ?: v.id
            v.nextFocusDownId = cards.getOrNull(i + 5)?.id ?: v.id
            v.nextFocusLeftId = cards.getOrNull(i - 1)?.id ?: v.id
            v.nextFocusRightId = cards.getOrNull(i + 1)?.id ?: v.id
        }
        catViews.forEachIndexed { i, v ->
            v.nextFocusDownId = cards.firstOrNull()?.id ?: v.id
            v.nextFocusUpId = searchPill.id
            v.nextFocusLeftId = catViews.getOrNull(i - 1)?.id ?: v.id
            v.nextFocusRightId = catViews.getOrNull(i + 1)?.id ?: v.id
        }
        if (items.isEmpty()) vodLabel(if (!indexReady()) "جارٍ التحميل…" else "لا يوجد محتوى في هذه الفئة", 54, 420, 1200, 60, 30f, 0xFFF7E3A1.toInt())
        BackButton.add(s, accent) { screen.back() }
        focus(nextCardFocus?.let { cards.getOrNull(it) } ?: nextCatFocus?.let { catViews.getOrNull(it) } ?: vodPreviousFocus?.let { s.findViewWithTag<View>(it) } ?: cards.firstOrNull() ?: catViews.firstOrNull() ?: searchPill)
        vodPreviousFocus = null; nextCardFocus = null; nextCatFocus = null
    }

    private fun moveHint()=local("↑ ↓ Move   OK Save   BACK Cancel","↑ ↓ انقل العنصر   ·   OK حفظ   ·   رجوع إلغاء")
    fun showQuickSearch(){
        if(!ensureBrowseIndex()){toast(local("The library is still loading","المكتبة لسا عم تتحمّل"));return}
        val all=browseIndex?.all.orEmpty()
        val edit=EditText(context).apply{
            hint=local("Search a channel, movie or series","ابحث عن قناة أو فيلم أو مسلسل")
            inputType=InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            setPadding(PremiumDialogs.dp(context,18),PremiumDialogs.dp(context,12),PremiumDialogs.dp(context,18),PremiumDialogs.dp(context,12))
        }
        val list=ListView(context).apply{isFocusable=true;isFocusableInTouchMode=true;dividerHeight=1}
        val box=LinearLayout(context).apply{orientation=LinearLayout.VERTICAL;setPadding(PremiumDialogs.dp(context,18),0,PremiumDialogs.dp(context,18),PremiumDialogs.dp(context,8));addView(edit,LinearLayout.LayoutParams(-1,PremiumDialogs.dp(context,60)));addView(list,LinearLayout.LayoutParams(-1,PremiumDialogs.dp(context,440)))}
        val dialog=PremiumDialogs.builder(context).setTitle(local("Quick search","بحث سريع")).setView(box).setNegativeButton(local("Close","إغلاق"),null).create()
        var matches=emptyList<MediaEntry>()
        fun showResults(values:List<MediaEntry>){
            matches=values
            val labels=values.map{e->"${when(e.kind){"live"->local("Channel","قناة");"movie"->local("Movie","فيلم");else->local("Series","مسلسل")}}  ·  ${e.name}"}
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
            PremiumDialogs.style(dialog)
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
        if(currentList.isEmpty() && indexReady() && !testMode && snapshot!=null && repository.login()?.m3uUrl.isNullOrBlank() && category!="favorites" && category!="recent"){
            val target=if(category.isEmpty())cats.firstOrNull{it.id.isNotEmpty() && it.kind==mode} else cats.firstOrNull{it.id==category}
            if(target!=null && autoLoadKeys.add(mode to target.id))loadOpenedCategory(target)
        }
        catOffset=catOffset.coerceIn(0,maxOf(0,cats.size-Atlas.CAT_PAGE))
        offset=if(currentList.isEmpty())0 else offset.coerceIn(0,((currentList.size-1)/count)*count)
        val items=BrowseIndex.page(currentList,offset,count)
        val xCat=Atlas.CATEGORY_X;val xLive=Atlas.LIVE_X;val top=Atlas.TOP
        Atlas.block(s,xCat-11,top-8,Atlas.CATEGORY_W+22,765,Atlas.panel,25f,Atlas.line)
        Atlas.section(s,"الفئات",xCat,169,Atlas.CATEGORY_W)
        Atlas.section(s,if(live)"دليل القنوات" else "رف المشاهدة",if(live)xLive else 464,169,if(live)Atlas.LIVE_W else 560)
        if(!live)Atlas.chip(s,if(kind=="movie")"CINEMA" else "SERIES",1040,174,127,38)
        val sortAction=if(live)null else Atlas.row(s,sortLabel(kind),1424,169,310,42,23f){showSortOptions(kind)}.apply{tag="atlas-media-sort"}
        val searchAction=Atlas.row(s,"بحث سريع",1184,169,220,42,23f){showQuickSearch()}.apply{tag="atlas-quick-search"}
        if(live){ back.nextFocusRightId=searchAction.id; searchAction.nextFocusLeftId=back.id }
        else if(sortAction!=null){ back.nextFocusRightId=sortAction.id; sortAction.nextFocusLeftId=back.id; sortAction.nextFocusRightId=searchAction.id; searchAction.nextFocusLeftId=sortAction.id }
        else { back.nextFocusRightId=searchAction.id; searchAction.nextFocusLeftId=back.id }
        searchAction.nextFocusRightId=searchAction.id
        val categoryRows=BrowseIndex.page(cats,catOffset,Atlas.CAT_PAGE).mapIndexed{i,c->
            val title=when(c.id){""->"الكل";"favorites"->"المفضلة";"recent"->"المشاهدة الأخيرة";else->c.name}
            val y=top+84*i
            val h=75
            val ordinal=(catOffset+i+1).toString().padStart(2,'0')
            val catSize=when{title.length>26->19f;title.length>20->22f;title.length>14->25f;else->29f}
            Atlas.row(s,title,xCat,y,Atlas.CATEGORY_W,h,catSize,c.id==category,leftText=true){
                category=c.id;offset=0;nextCatFocus=i;browse(kind);loadOpenedCategory(c)
            }.also{v->
                v.tag="atlas-category-${c.id}"
                // Text leads on the physical left; reserve space for the trailing number
                // so long category names ellipsize without overlapping it.
                v.addOnLayoutChangeListener{row,_,t,_,b,_,ot,_,ob->
                    if(b-t!=ob-ot)row.setPadding((b-t)/4,0,((b-t)*94f/h).toInt(),0)
                }
                val number=Atlas.label(s,ordinal,xCat+Atlas.CATEGORY_W-85,y,64,h,21f,Atlas.muted,true,true).apply{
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
            val x=if(live)xLive else 464+(i%col)*286
            val y=if(live)top+i*76 else top+(i/col)*383
            val w=if(live)Atlas.LIVE_W else 258
            val h=if(live)68 else 356
            Atlas.row(s,if(live)e.name else "",x,y,w,h,31f,live&&playback.entry?.id==e.id,leftText=true){
                selected=e;recents.add(identity(e));saveState()
                when(e.kind){
                    "live"->{if(playback.entry?.id==e.id)fullscreen() else {playChecked(e);nextCardFocus=i;browse(kind)}}
                    "series"->{season=0;seasonOffset=0;episodeOffset=0;episodeList=emptyList();screen.detailOrigin=null;nextCardFocus=i;screen.seriesDetail()}
                    else->{screen.detailOrigin=null;nextCardFocus=i;screen.movieDetail()}
                }
            }.also{v->
                v.tag="atlas-entry-${e.id}";v.contentDescription=e.name
                if(live){
                    bindMove(v,false,e.id)
                    bindAtlasChannelLogo(e,Atlas.channelBadge(s,v,e,x,y,w,h,startInset=88))
                    // Badge and name lead the row; the number sits on the far edge.
                    val number=Atlas.label(s,(offset+i+1).toString().padStart(2,'0'),x+w-108,y,87,h,21f,Atlas.muted,true,true)
                    number.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    v.setOnFocusChangeListener{_,focused->number.setTextColor(if(focused)Atlas.ink else Atlas.muted)}
                } else {
                    val pad=9
                    // Portrait 2:3 (160x240), centered — posters fully visible.
                    Atlas.poster(s,kind,offset+i,x+49,y+pad,160,240).apply{tag="atlas-poster-placeholder-"+e.id}
                    artwork(e,x+49,y+pad,160,240)
                    Atlas.label(s,VodBrowseStyles.displayTitle(e),x+16,y+265,w-32,52,28f,Atlas.fg,true,right=false).apply{
                        maxLines=2;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }
                    Atlas.label(s,if(kind=="movie")"فيلم" else "مسلسل",x+16,y+318,w-32,28,19f,Atlas.muted,right=false).importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    VodBrowseStyles.badgeFor(e)?.let{badge->
                        val bw=(badge.length*15+24).coerceIn(64,170)
                        Atlas.chip(s,badge,x+10,y+10,bw,36)
                    }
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
        categoryRows.forEachIndexed{i,v->v.nextFocusRightId=cards.getOrNull(if(live)i else if(i>=4)col else 0)?.id?:cards.firstOrNull()?.id?:v.id;v.nextFocusLeftId=v.id}
        cards.forEachIndexed{i,v->
            val step=if(live)1 else col
            v.nextFocusLeftId=if(i%step==0)categoryRows.getOrNull(if(live)i else if(i>=col)4 else 0)?.id?:categoryRows.firstOrNull()?.id?:v.id else cards[i-1].id
            v.nextFocusRightId=if(i%step==step-1)v.id else cards.getOrNull(i+1)?.id?:v.id
            v.nextFocusUpId=cards.getOrNull(i-step)?.id?:back.id
            v.nextFocusDownId=cards.getOrNull(i+step)?.id?:v.id
        }
        back.nextFocusDownId=(categoryRows.firstOrNull()?:cards.firstOrNull())?.id?:back.id
        searchAction.nextFocusDownId=cards.firstOrNull()?.id?:categoryRows.firstOrNull()?.id?:back.id
        sortAction?.nextFocusDownId=cards.firstOrNull()?.id?:categoryRows.firstOrNull()?.id?:back.id
        categoryRows.firstOrNull()?.nextFocusUpId=searchAction.id
        if(items.isEmpty())Atlas.label(s,if(indexFailed)"المكتبة غير متاحة. حاول مرة أخرى." else if(!indexReady()||listKey() in pendingLists)"جارٍ تحميل المكتبة…" else "لا يوجد محتوى في هذه الفئة",if(live)xLive else 54,408,if(live)Atlas.LIVE_W else 1397,65,32f,Atlas.muted)
        if(live){
            Atlas.section(s,"معاينة القناة",1019,169,847)
            Atlas.block(s,1019,top,847,760,Atlas.panel,27f,Atlas.line)
            val target=priorPreview?:PlayerView(context).apply{useController=false;isFocusable=false;descendantFocusability=ViewGroup.FOCUS_BLOCK_DESCENDANTS;tag="atlas-preview"}
            s.put(target,1040,236,805,453);playback.attach(target)
            if(playback.entry==null){
                Atlas.block(s,1041,237,803,451,0xff101426.toInt(),18f,Atlas.line)
                Atlas.block(s,1150,363,104,104,0xff2b2449.toInt(),52f)
                Atlas.icon(s,R.drawable.ic_live_tv,1175,387,54)
                Atlas.label(s,"اختر قناة لبدء المعاينة",1069,488,747,50,34f,Atlas.fg,true).gravity=Gravity.CENTER
            }
            Atlas.chip(s,if(playback.entry==null)"بانتظار الاختيار" else "قيد التشغيل",1051,711,183,41)
            Atlas.label(s,playback.entry?.name ?: "لا توجد قناة قيد التشغيل",1042,758,795,55,37f,Atlas.fg,true,right=false)
            val actions=mutableListOf(
                Atlas.row(s,"ملء الشاشة",1038,834,259,70,26f,leftText=true){if(playback.entry!=null)fullscreen()}
            )
            if(repository.login()?.m3uUrl.isNullOrBlank())actions.add(Atlas.row(s,"دليل البرامج",1317,834,259,70,26f,leftText=true){showEpg()})
            actions.add(Atlas.row(s,"المفضلة",1599,834,245,70,26f,leftText=true){selected?.takeIf{it.kind=="live"}?.let{if(!favorites.add(identity(it)))favorites.remove(identity(it));saveState();toast(local("Favorites updated","تم تحديث المفضلة"))}})
            actions.forEachIndexed{i,v->v.nextFocusLeftId=actions.getOrNull(i-1)?.id?:cards.lastOrNull()?.id?:v.id;v.nextFocusRightId=actions.getOrNull(i+1)?.id?:v.id;v.nextFocusUpId=back.id;v.nextFocusDownId=v.id}
            actions.firstOrNull()?.nextFocusLeftId=cards.lastOrNull()?.id?:actions.first().id
            bindStatus(Atlas.label(s,"",1042,918,795,46,23f,Atlas.muted,right=false))
            playback.zap={delta->zap(delta)}
        }
        if(currentList.isNotEmpty()||moving!=null)Atlas.label(s,if(moving!=null)"↑ ↓ انقل العنصر · OK حفظ · رجوع إلغاء" else "${offset+1}–${offset+items.size} / ${currentList.size}",if(live)xLive else 464,997,if(live)Atlas.LIVE_W else 1397,44,25f,Atlas.muted,right=false)

        s.swipe=swipe@{physicalX,_,dx,dy->
            if(kotlin.math.abs(dy)<kotlin.math.abs(dx) || (live && physicalX>985))return@swipe
            val direction=if(dy<0)1 else -1
            if(physicalX<=480){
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
        text(e.name,if(atlas)1300 else if(harak)348 else 80,if(harak)182 else 200,if(harak)246 else 540,if(harak)368 else 630,if(harak)32f else 55f).apply{maxLines=7;gravity=Gravity.CENTER;background=surface(0x55233149)}
        if(harak) artwork(e,350,184,242,364) else artwork(e,(if(atlas)1305 else 85)+58,205,413,620)
        if(!series){
            if(harak)Harak.label(stage!!,e.name,650,182,1170,90,48f,true)
            if(atlas)Atlas.label(stage!!,e.name,75,176,1130,82,52f,Atlas.fg,true,false)
            text(e.plot.ifBlank{if(atlas)"فيلم من قائمة المشاهدة المتصلة" else "Movie from your connected playlist"},if(atlas)75 else if(harak)650 else 720,if(harak)310 else if(atlas)286 else 220,1100,if(harak)280 else 400,if(harak)26f else 33f).apply{maxLines=8;gravity=Gravity.TOP or Gravity.LEFT}
            val metadata=detailsMetadata(e)
            if(metadata.isNotBlank())text(metadata,if(atlas)75 else if(harak)650 else 720,if(atlas)704 else 630,1100,44,25f)
            val point=progressStore().read()?.takeIf{it.kind=="movie" && it.id==e.id}
            val playLabel=if(point!=null)local("Resume · ${PlaybackProgressStore.formatTime(point.positionMs)}","متابعة المشاهدة · ${PlaybackProgressStore.formatTime(point.positionMs)}") else local("Play Movie","شاهد الآن")
            val play=if(harak) Harak.button(stage!!,playLabel,650,670,480,90,26f,primary=true){playChecked(e,point?.positionMs?:0L);fullscreen()}
                  else button(playLabel,if(atlas)75 else 720,800,if(point!=null&&atlas)470 else 480,90){playChecked(e,point?.positionMs?:0L);fullscreen()}
            val start=if(point!=null&&atlas)button("ابدأ من البداية",560,800,335,90){playChecked(e,0L);fullscreen()} else null
            val fav=button(if(harak||atlas||screen.arabic||screen.homeTheme=="prayer"){if(identity(e) in favorites)"إزالة من المفضلة" else "إضافة إلى المفضلة"}else if(identity(e) in favorites)"Remove Favorite" else "Add Favorite",if(atlas&&point!=null)920 else if(atlas)585 else if(harak)1160 else 1230,if(harak)670 else 800,if(atlas&&point!=null)450 else 570,90){if(!favorites.add(identity(e)))favorites.remove(identity(e));saveState();detail(false)}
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
        if(SeriesPageStyles.current(context)!="default"){renderEpisodesStyled();return}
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
            val auto=Atlas.row(stage!!,"التشغيل التلقائي للحلقة التالية: ${if(autoPlayNextEnabled())"مفعّل" else "متوقف"}",340,105,390,48,22f,autoPlayNextEnabled(),leftText=true){toggleAutoPlayNext()}.apply{tag="atlas-autoplay-next"}
            val resume=resumePoint?.let{point->
                val episode=episodeList.first{it.id==point.id&&it.season==point.season}
                Atlas.row(stage!!,"استكمال · ${PlaybackProgressStore.formatTime(point.positionMs)}",54,105,276,48,22f,leftText=true,action={recents.add(identity(episode));saveState();playChecked(episode,point.positionMs);fullscreen()}).apply{tag="atlas-resume-episode"}
            }
            resume?.nextFocusRightId=auto.id;auto.nextFocusLeftId=resume?.id?:auto.id
            topAction=auto
        }
        val seasons=episodeList.map{it.season}.distinct().sorted()
        if(season !in seasons)season=seasons.firstOrNull()?:0
        if(seasons.isEmpty()){text(local("No episodes returned by this provider","لا توجد حلقات في هذا المصدر"),if(harak)624 else 100,380,if(harak)1200 else 1700,100,38f);focus(stage!!.findViewWithTag("universe-back"));return}
        val seasonPage=if(harak)5 else 10
        val episodePage=if(harak)6 else if(atlas)9 else 10
        seasonOffset=seasonOffset.coerceIn(0,maxOf(0,seasons.size-seasonPage))
        val rows=seasons.drop(seasonOffset).take(seasonPage).mapIndexed{i,n->
            button(if(n<0) { if(harak||atlas)"بلا موسم محدّد" else "Unspecified season" } else if(harak||atlas)"الموسم $n" else "Season $n",if(harak)348+i*304 else if(atlas)1370 else 80,if(harak)568 else if(atlas)252+i*76 else 180+i*76,if(harak)286 else 470,70){season=n;episodeOffset=0;if(atlas)nextEpisodeFocus=0;renderEpisodes()}.also{v->
                v.setOnKeyListener{_,key,event->if(event.action!=0)false
                else if(key==(if(harak)22 else 20)&&i==seasonPage-1&&seasonOffset+seasonPage<seasons.size){seasonOffset++;nextSeasonFocus=seasonPage-1;renderEpisodes();true}
                else if(key==(if(harak)21 else 19)&&i==0&&seasonOffset>0){seasonOffset--;nextSeasonFocus=0;renderEpisodes();true}else false}
            }
        }
        val all=episodeList.filter{it.season==season}
        episodeOffset=episodeOffset.coerceIn(0,maxOf(0,all.size-1))
        val eps=all.drop(episodeOffset).take(episodePage).mapIndexed{i,e->
            button(e.name,if(harak)348+(i%2)*778 else if(atlas)90 else 620,if(harak)656+(i/2)*112 else if(atlas)252+i*76 else 180+i*76,if(harak)750 else 1210,if(harak)100 else 70){nextEpisodeFocus=i;recents.add(identity(e));saveState();playChecked(e);fullscreen()}.also{v->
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
        val selRowIdx=(seasons.indexOf(season)-seasonOffset).coerceIn(0,rows.lastIndex.coerceAtLeast(0))
        val selRow=rows.getOrNull(selRowIdx)
        val selRowId=selRow?.id
        if(harak){
            rows.forEachIndexed{i,v->
                v.nextFocusLeftId=if(i==0)harakNavRows.firstOrNull()?.id?:v.id else rows.getOrNull(i-1)?.id?:v.id
                v.nextFocusRightId=rows.getOrNull(i+1)?.id?:v.id
                v.nextFocusDownId=eps.firstOrNull()?.id?:v.id
                v.nextFocusUpId=stage!!.findViewWithTag<View>("universe-back").id
            }
            eps.forEachIndexed{i,v->
                v.nextFocusLeftId=if(i%2==1)eps[i-1].id else selRowId?:v.id
                v.nextFocusRightId=if(i%2==0)eps.getOrNull(i+1)?.id?:v.id else v.id
                v.nextFocusUpId=eps.getOrNull(i-2)?.id?:selRowId?:v.id
                v.nextFocusDownId=eps.getOrNull(i+2)?.id?:v.id
            }
        }else if(atlas){
            rows.forEachIndexed{i,v->
                v.nextFocusLeftId=eps.firstOrNull()?.id?:v.id
                v.nextFocusUpId=rows.getOrNull(i-1)?.id?:v.id
                v.nextFocusDownId=rows.getOrNull(i+1)?.id?:v.id
            }
            eps.forEach{it.nextFocusRightId=selRowId?:it.id}
        }else{
            rows.forEach{it.nextFocusRightId=eps.firstOrNull()?.id?:it.id}
            eps.forEach{it.nextFocusLeftId=selRowId?:it.id}
        }
        if(atlas){topAction?.let{action->action.nextFocusDownId=rows.firstOrNull()?.id?:eps.firstOrNull()?.id?:action.id;rows.firstOrNull()?.nextFocusUpId=action.id}}
        text(if(atlas)"${all.size} حلقة   ·   ↑ ↓ المزيد من الحلقات" else "${all.size} episodes   ·   ↑ ↓ More episodes",if(atlas)90 else 620,if(atlas)1000 else 985,1200,44,25f)
        focus(if(nextSeasonFocus!=null)rows.getOrNull(nextSeasonFocus!!) else if(atlas&&nextEpisodeFocus==null)rows.firstOrNull()?:eps.firstOrNull() else eps.getOrNull((nextEpisodeFocus?:0).coerceAtMost(eps.lastIndex.coerceAtLeast(0)))?:rows.firstOrNull());nextSeasonFocus=null;nextEpisodeFocus=null
    }
    // -------------------------------------------------------------------------
    // Series page styles (Settings > Series page style). Default = "current
    // layout" reproduces the original renderEpisodes(); the four styled
    // variants share the same loading, resume and autoplay state.
    // -------------------------------------------------------------------------
    private data class StyledSeries(
        val entry: MediaEntry,
        val seasons: List<Int>,
        val all: List<MediaEntry>,
        val resumeEpisode: MediaEntry?,
        val resumePoint: ResumePoint?
    )

    private var styledFocusTag: String? = null

    private fun styledData(): StyledSeries? {
        val entry = selected ?: return null
        val resumePoint = progressStore().read()
            ?.takeIf { it.kind == "episode" && episodeList.any { e -> e.id == it.id && e.season == it.season } }
        val seasons = episodeList.map { it.season }.distinct().sorted()
        if (season !in seasons) season = seasons.firstOrNull() ?: 0
        val all = episodeList.filter { it.season == season }
        val resumeEpisode = resumePoint?.let { pt -> episodeList.firstOrNull { it.id == pt.id && it.season == pt.season } }
        return StyledSeries(entry, seasons, all, resumeEpisode, resumePoint)
    }

    private fun styledSeasonLabel(n: Int) =
        if (n <= 0) "بلا موسم محدد" else SeriesPageStyles.arWord("الموسم", n)

    private fun styledMeta(entry: MediaEntry, season: Int, count: Int): String {
        val parts = mutableListOf<String>().apply{ VodBrowseStyles.badgeFor(entry)?.let{add(SeriesPageStyles.lri(it))} }
        entry.releaseYear?.let { parts += SeriesPageStyles.arDigits(it) }
        parts += styledSeasonLabel(season)
        parts += SeriesPageStyles.arDigits(count) + " حلقة"
        return parts.joinToString(" · ")
    }

    private fun styledEpisodeNumber(e: MediaEntry, all: List<MediaEntry>): Int {
        val idx = all.indexOf(e)
        return (e.episodeNumber ?: (if (idx >= 0) idx + 1 else 1)).coerceAtLeast(1)
    }

    private fun styledEpisodeTitle(e: MediaEntry, number: Int): String =
        e.name.ifBlank { SeriesPageStyles.arWord("الحلقة", number) }

    private fun styledProgressFraction(e: MediaEntry, data: StyledSeries): Float {
        val pt = data.resumePoint ?: return 0f
        if (pt.id != e.id || pt.durationMs <= 0) return 0f
        return (pt.positionMs.toFloat() / pt.durationMs.toFloat()).coerceIn(0f, 1f)
    }

    private fun styledWatched(e: MediaEntry) = identity(e) in recents

    private fun styledPlay(e: MediaEntry, positionMs: Long = 0L) {
        recents.add(identity(e)); saveState(); playChecked(e, positionMs); fullscreen()
    }

    private fun styledBg(top: Int, bottom: Int) {
        val bg = View(context).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top, bottom))
            isFocusable = false
        }
        stage!!.put(bg, 0, 0, 1920, 1080)
        stage!!.findViewWithTag<View>("universe-back")?.bringToFront()
    }

    private fun styledBox(bg: Int, stroke: Int?, radius: Float): GradientDrawable =
        GradientDrawable().apply {
            setColor(bg)
            if (stroke != null) setStroke(if (radius > 0f) 5 else 2, stroke)
            cornerRadius = radius
        }

    // Focusable styled button: focus = 120ms scale (1.0 -> target) + new background.
    private fun sButton(
        label: String, x: Int, y: Int, w: Int, h: Int, size: Float,
        bgN: Int, bgF: Int, stroke: Int, txt: Int,
        corner: Float = 16f, scaleT: Float = 1.05f, strokeN: Int? = null, action: () -> Unit
    ): TextView {
        val v = text(label, x, y, w, h, size)
        v.setTextColor(txt)
        v.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        v.gravity = Gravity.CENTER
        v.id = View.generateViewId()
        v.isFocusable = true; v.isFocusableInTouchMode = true; v.isClickable = true
        v.setPadding(20, 0, 20, 0)
        v.setOnClickListener { action() }
        v.setOnFocusChangeListener { view, focused ->
            val s = if (focused) scaleT else 1f
            view.animate().scaleX(s).scaleY(s).setDuration(120).start()
            view.background = styledBox(if (focused) bgF else bgN, if (focused) stroke else (strokeN ?: stroke), corner)
        }
        v.background = styledBox(bgN, strokeN ?: stroke, corner)
        return v
    }

    private fun sText(
        s: String, x: Int, y: Int, w: Int, h: Int, size: Float,
        color: Int = Color.WHITE, lines: Int = 1, right: Boolean = false,
        bold: Boolean = false, gradient: Pair<Int, Int>? = null
    ): TextView {
        val v = text(s, x, y, w, h, size)
        v.setTextColor(color)
        v.maxLines = lines
        v.ellipsize = android.text.TextUtils.TruncateAt.END
        v.gravity = (if (right) Gravity.RIGHT else Gravity.CENTER_VERTICAL) or Gravity.CENTER_VERTICAL
        if (bold) v.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        if (gradient != null) {
            v.post {
                v.paint.shader = LinearGradient(
                    0f, 0f, v.width.toFloat(), 0f,
                    gradient.first, gradient.second, Shader.TileMode.CLAMP
                )
            }
        }
        return v
    }

    private fun sLabel(s: String, x: Int, y: Int, w: Int, h: Int, size: Float, color: Int): TextView {
        val v = sText(s, x, y, w, h, size, color, 1, right = false)
        v.gravity = Gravity.CENTER_VERTICAL
        v.background = styledBox(color, null, h / 2f)
        v.setTextColor(Color.BLACK)
        return v
    }

    private fun sDivider(x: Int, y: Int, w: Int, color: Int) {
        stage!!.put(View(context).apply { setBackgroundColor(color); isFocusable = false }, x, y, w, 2)
    }

    private fun styledAutoplayLabel() =
        "التشغيل التلقائي: " + if (autoPlayNextEnabled()) "مفعّل" else "مقفل"

    private fun styledAutoplayToggle(tag: String = "series-autoplay"): (Int, Int, Int, Int, Float, Int, Int, Int, Int, Float, Float) -> TextView =
        { x, y, w, h, size, bgN, bgF, stroke, txt, corner, scaleT ->
            sButton(styledAutoplayLabel(), x, y, w, h, size, bgN, bgF, stroke, txt, corner, scaleT) {
                styledFocusTag = tag; toggleAutoPlayNext(); renderEpisodes()
            }.apply { this.tag = tag }
        }

    private fun sProgressBar(x: Int, y: Int, w: Int, fraction: Float, track: Int, fill: Int, h: Int = 8) {
        val t = View(context).apply { background = styledBox(track, null, h / 2f); isFocusable = false }
        stage!!.put(t, x, y, w, h)
        val fw = (w * fraction).toInt().coerceAtLeast(0)
        if (fw > 0) {
            val f = View(context).apply { background = styledBox(fill, null, h / 2f); isFocusable = false }
            stage!!.put(f, x, y, fw, h)
        }
    }

    private fun sResumeButton(
        data: StyledSeries, x: Int, y: Int, w: Int, h: Int, size: Float,
        bgN: Int, bgF: Int, stroke: Int, txt: Int, corner: Float, scaleT: Float = 1.05f
    ): TextView? {
        val ep = data.resumeEpisode ?: return null
        val pt = data.resumePoint ?: return null
        val n = styledEpisodeNumber(ep, data.all)
        val label = SeriesPageStyles.arWord("استكمال الحلقة", n) + " · " + SeriesPageStyles.arDigits(PlaybackProgressStore.formatTime(pt.positionMs))
        val b = sButton(label, x, y, w, h, size, bgN, bgF, stroke, txt, corner, scaleT) {
            styledPlay(ep, pt.positionMs)
        }.apply { tag = "series-resume" }
        if (pt.durationMs > 0) sProgressBar(x + 24, y + h - 22, w - 48, pt.positionMs.toFloat() / pt.durationMs, 0x44FFFFFF, stroke, 6)
        return b
    }

    private fun styledInitialFocus(
        data: StyledSeries, resume: TextView?, episodes: List<TextView>, seasons: List<TextView>
    ) {
        val target = styledFocusTag?.let { stage!!.findViewWithTag<View>(it) }
        styledFocusTag = null
        when {
            target != null -> focus(target)
            nextSeasonFocus != null -> { focus(seasons.getOrNull((nextSeasonFocus ?: 0).coerceIn(0, maxOf(0, seasons.lastIndex))) ?: seasons.firstOrNull()); nextSeasonFocus = null }
            resume != null -> focus(resume)
            nextEpisodeFocus != null -> {
                val i = (nextEpisodeFocus ?: 0).coerceIn(0, maxOf(0, episodes.lastIndex))
                focus(episodes.getOrNull(i) ?: seasons.firstOrNull())
                nextEpisodeFocus = null
            }
            episodes.isNotEmpty() -> focus(episodes.first())
            else -> focus(seasons.firstOrNull())
        }
    }

    private fun renderEpisodesStyled() {
        if (full) return
        reset()
        val data = styledData()
        val name = selected?.name.orEmpty()
        when (SeriesPageStyles.current(context)) {
            "cinematic" -> renderStyledCinematic(data, name)
            "tiles" -> renderStyledTiles(data, name)
            "siderail" -> renderStyledSideRail(data, name)
            "gold" -> renderStyledGold(data, name)
            else -> renderEpisodes() // unreachable; default keeps original path
        }
    }

    // ---- shared season chips ---------------------------------------------------
    private fun sSeasonChips(
        data: StyledSeries, x: Int, y: Int, chipW: Int, chipH: Int, gap: Int,
        size: Float, selBg: Int, selTxt: Int, bg: Int, txt: Int, stroke: Int, page: Int = 6
    ): List<TextView> {
        seasonOffset = seasonOffset.coerceIn(0, maxOf(0, data.seasons.size - page))
        return data.seasons.drop(seasonOffset).take(page).mapIndexed { i, n ->
            val selected = n == season
            sButton(
                styledSeasonLabel(n), x + i * (chipW + gap), y, chipW, chipH, size,
                if (selected) selBg else bg, bg, if (selected) selTxt else stroke,
                if (selected) selTxt else txt, chipH / 2f
            ) {
                season = n; episodeOffset = 0; renderEpisodes()
            }.also { v ->
                v.tag = "series-season-$i"
                v.setOnKeyListener { _, key, event ->
                    if (event.action != 0) false
                    else if (key == 22 && i == page - 1 && seasonOffset + page < data.seasons.size) {
                        seasonOffset++; nextSeasonFocus = page - 1; renderEpisodes(); true
                    } else if (key == 21 && i == 0 && seasonOffset > 0) {
                        seasonOffset--; nextSeasonFocus = 0; renderEpisodes(); true
                    } else false
                }
            }
        }
    }

    // ---- 1) Cinematic ----------------------------------------------------------
    // Outlined meta pills laid out left-to-right ending at xRight.
    private fun sPills(items: List<String>, xRight: Int, y: Int, h: Int, size: Float, outline: Int, txt: Int) {
        val widths = items.map { (30 + it.length * 15).coerceAtLeast(96) }
        val total = widths.sum() + (if (widths.isNotEmpty()) (widths.size - 1) * 14 else 0)
        var x = xRight - total
        for (i in items.indices) {
            val w = widths[i]
            val v = text(items[i], x, y, w, h, size)
            v.setTextColor(txt)
            v.gravity = Gravity.CENTER
            v.background = styledBox(0x14FFFFFF.toInt(), outline, h / 2f)
            x += w + 14
        }
    }

    private fun styledPoster(entry: MediaEntry, x: Int, y: Int, w: Int, h: Int, top: Int, bottom: Int) {
        if (entry.icon.isNotBlank()) { artwork(entry, x, y, w, h); return }
        val bg = View(context).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top, bottom)).apply { cornerRadius = 24f }
            isFocusable = false
        }
        stage!!.put(bg, x, y, w, h)
        val tri = sText("△", x, y + h / 3, w, h / 2, 120f, 0x88FFFFFF.toInt())
        tri.gravity = Gravity.CENTER
        val t = sText(entry.name, x + 16, y + h - 84, w - 32, 64, 34f, Color.WHITE, right = true, bold = true)
        t.gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL
    }

    private fun styledDurationMin(e: MediaEntry): String =
        e.durationSeconds?.let { SeriesPageStyles.arDigits(((it + 59) / 60).toInt()) + " د" } ?: ""

    // ---- 1) Cinematic ----------------------------------------------------------
    private fun renderStyledCinematic(data: StyledSeries?, name: String) {
        styledBg(0xff3B2A6B.toInt(), 0xff07070C.toInt())
        styledHeader()
        if (data == null || data.seasons.isEmpty()) {
            sText("لا توجد حلقات في هذا المصدر", 100, 380, 1700, 100, 38f)
            focus(stage!!.findViewWithTag<View>("universe-back")); return
        }
        val violet = 0xff8B6CFF.toInt()
        // Right half: label, huge title, meta pills, description, buttons.
        sText("مسلسل · " + styledSeasonLabel(season), 960, 150, 900, 48, 28f, violet, right = true)
        sText(name, 960, 200, 900, 130, 84f, Color.WHITE, lines = 1, right = true, bold = true)
        val pillItems = mutableListOf<String>().apply{ VodBrowseStyles.badgeFor(data.entry)?.let{add(SeriesPageStyles.lri(it))} }
        data.entry.releaseYear?.let { pillItems += SeriesPageStyles.arDigits(it) }
        pillItems += SeriesPageStyles.arDigits(data.all.size) + " حلقة"
        sPills(pillItems, 1860, 345, 46, 24f, violet, 0xFFe8e2ff.toInt())
        sText(data.entry.plot.ifBlank { "مسلسل من قائمة المشاهدة المتصلة" }, 960, 410, 900, 96, 26f, 0xffb9b3d6.toInt(), lines = 3, right = true)
        val autoplay = styledAutoplayToggle().invoke(960, 535, 390, 84, 26f, 0x26FFFFFF.toInt(), 0x44FFFFFF.toInt(), 0x66FFFFFF.toInt(), Color.WHITE, 24f, 1.05f)
        val restart = sButton("↻ من البداية", 1370, 535, 240, 84, 26f, 0x26FFFFFF.toInt(), 0x44FFFFFF.toInt(), 0x66FFFFFF.toInt(), Color.WHITE, 24f) {
            data.resumeEpisode?.let { styledPlay(it, 0L) }
        }.apply {
            tag = "series-restart"; isEnabled = data.resumeEpisode != null; alpha = if (data.resumeEpisode != null) 1f else 0.45f
            isFocusable = data.resumeEpisode != null; isFocusableInTouchMode = data.resumeEpisode != null
        }
        val resume = sResumeButton(data, 1630, 535, 230, 84, 24f, Color.WHITE, 0xffe9e3ff.toInt(), violet, 0xff3B2A6B.toInt(), 24f)
        // Left half: season chips (right-aligned to the list) + episode rows.
        val chipCount = data.seasons.drop(seasonOffset).take(minOf(4, data.seasons.size - seasonOffset)).size
        val chipStart = maxOf(96, 920 - (chipCount * 176 + (chipCount - 1) * 12).coerceAtLeast(176))
        val chips = sSeasonChips(data, chipStart, 150, 176, 64, 12, 26f, violet, Color.WHITE, 0x26FFFFFF.toInt(), Color.WHITE, violet, 4)
        episodeOffset = episodeOffset.coerceIn(0, maxOf(0, data.all.size - 1))
        val page = 10
        val eps = data.all.drop(episodeOffset).take(page).mapIndexed { i, e ->
            val number = styledEpisodeNumber(e, data.all)
            val y = 240 + i * 76
            val row = sButton("", 60, y, 860, 68, 26f, 0x1AFFFFFF.toInt(), 0x33FFFFFF.toInt(), violet, Color.WHITE, 14f) {
                styledPlay(e)
            }.apply { tag = "series-ep-$i"; contentDescription = styledEpisodeTitle(e, number) }
            sText("%02d".format(number), 800, y, 100, 68, 34f, violet, right = true, bold = true)
            sText(styledEpisodeTitle(e, number), 180, y + 4, 600, 60, 26f, Color.WHITE, lines = 1, right = true)
            sText(styledDurationMin(e), 76, y, 120, 68, 22f, 0xffb9b3d6.toInt()).apply {
                textDirection = View.TEXT_DIRECTION_LTR; gravity = Gravity.LEFT or Gravity.CENTER_VERTICAL
            }
            val frac = if (styledWatched(e)) 1f else styledProgressFraction(e, data)
            if (frac > 0f) sProgressBar(200, y + 32, 180, frac, 0x33FFFFFF.toInt(), violet, 4)
            row.also { v ->
                v.setOnKeyListener { _, key, event ->
                    if (event.action != 0) false
                    else if (key == 20 && i >= page - 1 && episodeOffset + page < data.all.size) {
                        episodeOffset += page; nextEpisodeFocus = 0; renderEpisodes(); true
                    } else if (key == 19 && i == 0 && episodeOffset > 0) {
                        episodeOffset = maxOf(0, episodeOffset - page); nextEpisodeFocus = page - 1; renderEpisodes(); true
                    } else false
                }
            }
        }
        chips.forEachIndexed { i, v ->
            v.nextFocusDownId = eps.firstOrNull()?.id ?: v.id
            v.nextFocusUpId = stage!!.findViewWithTag<View>("universe-back")?.id ?: v.id
            v.nextFocusLeftId = chips.getOrNull(i - 1)?.id ?: v.id
            v.nextFocusRightId = chips.getOrNull(i + 1)?.id ?: v.id
        }
        eps.forEach { it.nextFocusUpId = chips.firstOrNull()?.id ?: it.id }
        val restartOn = data.resumeEpisode != null
        resume?.nextFocusDownId = autoplay.id
        resume?.nextFocusLeftId = if(restartOn)restart.id else autoplay.id; resume?.nextFocusRightId = resume.id
        restart.nextFocusLeftId = autoplay.id; restart.nextFocusRightId = resume?.id ?: restart.id
        restart.nextFocusDownId = autoplay.id
        autoplay.nextFocusRightId = if(restartOn)restart.id else (resume?.id ?: autoplay.id); autoplay.nextFocusLeftId = autoplay.id
        autoplay.nextFocusDownId = chips.firstOrNull()?.id ?: eps.firstOrNull()?.id ?: autoplay.id
        sText("OK للتشغيل، الأسهم للتنقل بين الأزرار والحلقات", 1100, 1005, 760, 40, 22f, 0xffb9b3d6.toInt(), right = true)
        styledInitialFocus(data, resume, eps, chips)
    }

    // ---- 2) Tiles --------------------------------------------------------------
    private fun renderStyledTiles(data: StyledSeries?, name: String) {
        styledBg(0xff0D1B3D.toInt(), 0xff05070F.toInt())
        styledHeader()
        if (data == null || data.seasons.isEmpty()) {
            sText("لا توجد حلقات في هذا المصدر", 100, 380, 1700, 100, 38f)
            focus(stage!!.findViewWithTag<View>("universe-back")); return
        }
        val blue = 0xff518DF4.toInt()
        styledPoster(data.entry, 1620, 88, 250, 342, 0xff2E62C9.toInt(), 0xff12264F.toInt())
        sText(name, 1060, 60, 540, 100, 60f, Color.WHITE, lines = 1, right = true, bold = true)
        val pillItems = mutableListOf<String>().apply{ VodBrowseStyles.badgeFor(data.entry)?.let{add(SeriesPageStyles.lri(it))} }
        data.entry.releaseYear?.let { pillItems += SeriesPageStyles.arDigits(it) }
        pillItems += SeriesPageStyles.arDigits(data.all.size) + " حلقة"
        sPills(pillItems, 1590, 195, 48, 24f, 0x88518DF4.toInt(), 0xffcfe4ff.toInt())
        sText(data.entry.plot.ifBlank { "مسلسل من قائمة المشاهدة المتصلة" }, 900, 260, 690, 96, 25f, 0xffa9bfd9.toInt(), lines = 3, right = true)
        val resume = sResumeButton(data, 1230, 390, 360, 76, 26f, 0xffFFB636.toInt(), 0xffC2410C.toInt(), Color.WHITE, 0xFF1A1206.toInt(), 20f)
        val autoplay = styledAutoplayToggle().invoke(870, 390, 350, 76, 24f, 0x26FFFFFF.toInt(), 0x44FFFFFF.toInt(), blue, Color.WHITE, 20f, 1.05f)
        sText("الحلقات", 1640, 520, 220, 56, 36f, Color.WHITE, right = true, bold = true)
        val chips = sSeasonChips(data, 60, 520, 170, 56, 12, 25f, blue, Color.WHITE, 0x26FFFFFF.toInt(), Color.WHITE, blue, 6)
        episodeOffset = episodeOffset.coerceIn(0, maxOf(0, data.all.size - 1))
        val page = 10
        val eps = data.all.drop(episodeOffset).take(page).mapIndexed { i, e ->
            val number = styledEpisodeNumber(e, data.all)
            val col = i % 5; val rowIdx = i / 5
            val x = 96 + col * 348; val y = 610 + rowIdx * 184
            val tile = sButton("", x, y, 340, 170, 24f, 0xff152244.toInt(), 0xffC2410C.toInt(), Color.WHITE, Color.WHITE, 18f, 1.07f) {
                styledPlay(e)
            }.apply { tag = "series-ep-$i"; contentDescription = styledEpisodeTitle(e, number) }
            sText(SeriesPageStyles.arWord("الحلقة", number), x + 24, y + 16, 292, 36, 22f, 0xff9fc0f5.toInt(), right = true)
            sText(styledEpisodeTitle(e, number), x + 24, y + 56, 292, 40, 24f, Color.WHITE, lines = 1, right = true)
            sText("%02d".format(number), x + 24, y + 96, 130, 64, 56f, 0x33FFFFFF.toInt(), bold = true)
            if (styledWatched(e)) {
                val dot = View(context).apply { background = styledBox(blue, null, 22f); isFocusable = false }
                stage!!.put(dot, x + 16, y + 16, 44, 44)
                val check = ImageView(context).apply { setImageResource(R.drawable.ic_check_circle); imageTintList = android.content.res.ColorStateList.valueOf(Color.WHITE); isFocusable = false }
                stage!!.put(check, x + 24, y + 24, 28, 28)
            }
            val frac = styledProgressFraction(e, data)
            if (frac > 0f) sProgressBar(x + 24, y + 152, 292, frac, 0x33FFFFFF.toInt(), blue, 5)
            tile.also { v ->
                v.setOnKeyListener { _, key, event ->
                    if (event.action != 0) false
                    else if (key == 20 && rowIdx == 1 && episodeOffset + page < data.all.size) {
                        episodeOffset += page; nextEpisodeFocus = 0; renderEpisodes(); true
                    } else if (key == 19 && rowIdx == 0 && episodeOffset > 0) {
                        episodeOffset = maxOf(0, episodeOffset - page); nextEpisodeFocus = page - 1; renderEpisodes(); true
                    } else false
                }
            }
        }
        eps.forEachIndexed { i, v ->
            v.nextFocusUpId = if (i < 5) (chips.firstOrNull()?.id ?: v.id) else eps[i - 5].id
            v.nextFocusDownId = eps.getOrNull(i + 5)?.id ?: v.id
            v.nextFocusRightId = eps.getOrNull(i + 1)?.id ?: v.id
            v.nextFocusLeftId = eps.getOrNull(i - 1)?.id ?: v.id
        }
        chips.forEachIndexed { i, v ->
            v.nextFocusDownId = eps.getOrNull(i)?.id ?: eps.firstOrNull()?.id ?: v.id
            v.nextFocusLeftId = chips.getOrNull(i - 1)?.id ?: v.id
            v.nextFocusRightId = chips.getOrNull(i + 1)?.id ?: v.id
        }
        if (resume != null) { resume.nextFocusDownId = autoplay.id; resume.nextFocusLeftId = autoplay.id; resume.nextFocusRightId = autoplay.id }
        autoplay.nextFocusDownId = chips.firstOrNull()?.id ?: autoplay.id
        sText("${data.all.size} حلقة", 60, 1018, 400, 30, 22f, 0xffa9bfd9.toInt())
        styledInitialFocus(data, resume, eps, chips)
    }

    // ---- 3) Side rail ----------------------------------------------------------
    private fun renderStyledSideRail(data: StyledSeries?, name: String) {
        styledBg(0xff141419.toInt(), 0xff0A0A0D.toInt())
        styledHeader()
        if (data == null || data.seasons.isEmpty()) {
            sText("لا توجد حلقات في هذا المصدر", 100, 380, 1700, 100, 38f)
            focus(stage!!.findViewWithTag<View>("universe-back")); return
        }
        val lavender = 0xffE9E3FF.toInt()
        // Right rail (520dp): poster, title, meta, description, season pill.
        styledPoster(data.entry, 1420, 60, 440, 560, 0xff5B48D6.toInt(), 0xff23203A.toInt())
        sText(name, 1420, 640, 440, 90, 44f, Color.WHITE, lines = 1, right = true, bold = true)
        sText(styledMeta(data.entry, season, data.all.size), 1420, 740, 440, 40, 23f, 0xFFc9c4d6.toInt(), right = true)
        sText(data.entry.plot.ifBlank { "مسلسل من قائمة المشاهدة المتصلة" }, 1420, 790, 440, 84, 24f, 0xFFa9a3b8.toInt(), lines = 3, right = true)
        seasonOffset = seasonOffset.coerceIn(0, maxOf(0, data.seasons.size - 3))
        val railSeasons = data.seasons.drop(seasonOffset).take(3).mapIndexed { i, n ->
            val sel = n == season
            sButton(styledSeasonLabel(n), 1420, 900 + i * 56, 440, 48, 24f,
                if (sel) lavender else 0x22FFFFFF.toInt(), 0x33FFFFFF.toInt(), lavender,
                if (sel) 0xFF23203A.toInt() else Color.WHITE, 10f) {
                season = n; episodeOffset = 0; renderEpisodes()
            }.apply { tag = "series-season-$i"; gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL
                setOnKeyListener { _, key, event ->
                    if (event.action != 0) false
                    else if (key == 20 && i == 2 && seasonOffset + 3 < data.seasons.size) { seasonOffset++; nextSeasonFocus = 2; renderEpisodes(); true }
                    else if (key == 19 && i == 0 && seasonOffset > 0) { seasonOffset--; nextSeasonFocus = 0; renderEpisodes(); true }
                    else false
                }
            }
        }
        // Left area: actions row then the episode table.
        sText("الحلقات", 1100, 55, 240, 64, 34f, Color.WHITE, right = true, bold = true)
        val resume = sResumeButton(data, 60, 55, 320, 64, 25f, 0xFF3B2A6B.toInt(), 0xFF4B3A8B.toInt(), lavender, Color.WHITE, 20f)
        val autoplay = styledAutoplayToggle().invoke(400, 55, 380, 64, 24f, 0x22FFFFFF.toInt(), 0x33FFFFFF.toInt(), lavender, Color.WHITE, 20f, 1.05f)
        episodeOffset = episodeOffset.coerceIn(0, maxOf(0, data.all.size - 1))
        val page = 11
        val eps = data.all.drop(episodeOffset).take(page).mapIndexed { i, e ->
            val number = styledEpisodeNumber(e, data.all)
            val y = 150 + i * 74
            val row = sButton("", 60, y, 1300, 64, 25f, 0x00FFFFFF.toInt(), 0xFF3B3170.toInt(), lavender, Color.WHITE, 10f, strokeN = null) {
                styledPlay(e)
            }.apply { tag = "series-ep-$i"; contentDescription = styledEpisodeTitle(e, number) }
            val circle = View(context).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xff2A2F4A.toInt()) }
                isFocusable = false; visibility = View.GONE
            }
            stage!!.put(circle, 1300, y + 10, 44, 44)
            val play = sText("تشغيل", 1300, y + 12, 116, 40, 20f, Color.WHITE)
            play.gravity = Gravity.CENTER
            play.visibility = View.GONE
            val rowFocus = row.onFocusChangeListener
            row.setOnFocusChangeListener { v, f ->
                rowFocus?.onFocusChange(v, f)
                circle.visibility = if (f) View.VISIBLE else View.GONE
                play.visibility = if (f) View.VISIBLE else View.GONE
            }
            sText("%02d".format(number), 1230, y, 60, 64, 26f, 0xFFc9c4d6.toInt(), right = true, bold = true)
            sText(styledEpisodeTitle(e, number), 200, y, 1010, 64, 25f, Color.WHITE, lines = 1, right = true)
            val pt = data.resumePoint
            val status = when {
                pt != null && pt.id == e.id -> {
                    val remain = ((pt.durationMs - pt.positionMs + 59999) / 60000).toInt()
                    "باقي " + SeriesPageStyles.arDigits(remain) + " د"
                }
                styledWatched(e) -> "شوهدت"
                else -> styledDurationMin(e)
            }
            if (status.isNotEmpty()) sText(status, 76, y, 220, 64, 24f,
                if (status.contains("شوهدت")) 0xFF7dffab.toInt() else 0xFFc9c4d6.toInt()).apply {
                textDirection = View.TEXT_DIRECTION_LTR; gravity = Gravity.LEFT or Gravity.CENTER_VERTICAL
            }
            sDivider(60, y + 66, 1300, 0x22FFFFFF.toInt())
            row.also { v ->
                v.setOnKeyListener { _, key, event ->
                    if (event.action != 0) false
                    else if (key == 20 && i >= page - 1 && episodeOffset + page < data.all.size) {
                        episodeOffset += page; nextEpisodeFocus = 0; renderEpisodes(); true
                    } else if (key == 19 && i == 0 && episodeOffset > 0) {
                        episodeOffset = maxOf(0, episodeOffset - page); nextEpisodeFocus = page - 1; renderEpisodes(); true
                    } else false
                }
            }
        }
        eps.forEachIndexed { i, v ->
            v.nextFocusUpId = if (i == 0) (resume?.id ?: autoplay.id) else eps[i - 1].id
            v.nextFocusDownId = eps.getOrNull(i + 1)?.id ?: v.id
            v.nextFocusLeftId = v.id
            v.nextFocusRightId = railSeasons.firstOrNull()?.id ?: v.id
        }
        railSeasons.forEachIndexed { i, v ->
            v.nextFocusDownId = railSeasons.getOrNull(i + 1)?.id ?: v.id
            v.nextFocusUpId = railSeasons.getOrNull(i - 1)?.id ?: v.id
            v.nextFocusLeftId = eps.firstOrNull()?.id ?: v.id
        }
        resume?.nextFocusDownId = eps.firstOrNull()?.id ?: resume.id
        resume?.nextFocusLeftId = autoplay.id; resume?.nextFocusRightId = autoplay.id
        autoplay.nextFocusDownId = eps.firstOrNull()?.id ?: autoplay.id
        autoplay.nextFocusLeftId = resume?.id ?: autoplay.id; autoplay.nextFocusRightId = resume?.id ?: autoplay.id
        sText("${data.all.size} حلقة", 60, 1018, 400, 30, 22f, 0xFFc9c4d6.toInt())
        styledInitialFocus(data, resume, eps, railSeasons)
    }

    // ---- 4) Gold luxury --------------------------------------------------------
    private fun renderStyledGold(data: StyledSeries?, name: String) {
        styledBg(0xff0C0A07.toInt(), 0xff0C0A07.toInt())
        styledHeader()
        if (data == null || data.seasons.isEmpty()) {
            sText("لا توجد حلقات في هذا المصدر", 100, 380, 1700, 100, 38f)
            focus(stage!!.findViewWithTag<View>("universe-back")); return
        }
        val gold = 0xffD4A64A.toInt()
        val goldLight = 0xffF7E3A1.toInt()
        val beige = 0xffe8dcc0.toInt()
        sText(name, 960, 60, 900, 110, 76f, goldLight, lines = 1, right = true, bold = true,
            gradient = goldLight to gold)
        sText(styledMeta(data.entry, season, data.all.size), 960, 180, 900, 44, 26f, beige, right = true)
        sText(data.entry.plot.ifBlank { "مسلسل من قائمة المشاهدة المتصلة" }, 960, 230, 900, 90, 24f, beige, lines = 3, right = true)
        // Continue card top-left (hidden entirely when there is no progress).
        val ep = data.resumeEpisode
        val pt = data.resumePoint
        if (ep != null) {
            text("", 60, 60, 560, 270, 26f).apply {
                background = styledBox(0x1AD4A64A.toInt(), gold, 24f); isFocusable = false
            }
            sText("تابع من حيث وقفت", 100, 84, 480, 44, 26f, goldLight, bold = true)
            val n = styledEpisodeNumber(ep, data.all)
            sText(SeriesPageStyles.arWord("الحلقة", n) + " · " + SeriesPageStyles.lri(styledEpisodeTitle(ep, n)), 100, 135, 480, 44, 26f, beige, lines = 1)
            if (pt != null && pt.durationMs > 0) {
                sProgressBar(100, 225, 480, pt.positionMs.toFloat() / pt.durationMs, 0x33D4A64A.toInt(), gold, 6)
            }
            sButton("استكمال من " + (pt?.let { SeriesPageStyles.arDigits(PlaybackProgressStore.formatTime(it.positionMs)) } ?: ""), 100, 250, 480, 64, 24f, gold, goldLight, gold, 0xFF1A1206.toInt(), 16f) {
                styledPlay(ep, pt?.positionMs ?: 0L)
            }.apply { tag = "series-resume" }
        }
        sDivider(960, 380, 900, 0x66D4A64A.toInt())
        val autoplay = styledAutoplayToggle().invoke(60, 405, 420, 66, 25f, 0x1AD4A64A.toInt(), 0x2AD4A64A.toInt(), gold, beige, 18f, 1.05f)
        val chipCount = data.seasons.drop(seasonOffset).take(minOf(6, data.seasons.size - seasonOffset)).size
        val chipStart = maxOf(500, 1860 - (chipCount * 170 + (chipCount - 1) * 12).coerceAtLeast(170))
        val chips = sSeasonChips(data, chipStart, 405, 170, 56, 12, 25f, gold, 0xFF1A1206.toInt(), 0x1AD4A64A.toInt(), goldLight, gold, 6)
        episodeOffset = episodeOffset.coerceIn(0, maxOf(0, data.all.size - 1))
        val page = 10
        val eps = data.all.drop(episodeOffset).take(page).mapIndexed { i, e ->
            val number = styledEpisodeNumber(e, data.all)
            val col = i % 5; val rowIdx = i / 5
            val x = 96 + col * 348; val y = 500 + rowIdx * 214
            val cd = sButton("", x, y, 340, 190, 24f, 0xff1A1510.toInt(), 0xff2A2114.toInt(), gold, beige, 18f, 1.05f) {
                styledPlay(e)
            }.apply { tag = "series-ep-$i"; contentDescription = styledEpisodeTitle(e, number) }
            sText(SeriesPageStyles.lri("EP") + " " + "%02d".format(number), x + 24, y + 16, 200, 36, 22f, goldLight, bold = true)
            sText(styledEpisodeTitle(e, number), x + 24, y + 56, 292, 40, 24f, beige, lines = 1, right = true)
            if (styledWatched(e)) stage!!.put(ImageView(context).apply { setImageResource(R.drawable.ic_check_circle); imageTintList = android.content.res.ColorStateList.valueOf(gold); isFocusable = false }, x + 24, y + 132, 28, 28)
            val frac = styledProgressFraction(e, data)
            if (frac > 0f) sProgressBar(x + 24, y + 168, 292, frac, 0x33D4A64A.toInt(), gold, 5)
            cd.also { v ->
                v.setOnKeyListener { _, key, event ->
                    if (event.action != 0) false
                    else if (key == 20 && rowIdx == 1 && episodeOffset + page < data.all.size) {
                        episodeOffset += page; nextEpisodeFocus = 0; renderEpisodes(); true
                    } else if (key == 19 && rowIdx == 0 && episodeOffset > 0) {
                        episodeOffset = maxOf(0, episodeOffset - page); nextEpisodeFocus = page - 1; renderEpisodes(); true
                    } else false
                }
            }
        }
        eps.forEachIndexed { i, v ->
            v.nextFocusUpId = if (i < 5) (chips.firstOrNull()?.id ?: autoplay.id) else eps[i - 5].id
            v.nextFocusDownId = eps.getOrNull(i + 5)?.id ?: v.id
            v.nextFocusRightId = eps.getOrNull(i + 1)?.id ?: v.id
            v.nextFocusLeftId = eps.getOrNull(i - 1)?.id ?: v.id
        }
        chips.forEachIndexed { i, v ->
            v.nextFocusDownId = eps.getOrNull(i)?.id ?: eps.firstOrNull()?.id ?: v.id
            v.nextFocusLeftId = chips.getOrNull(i - 1)?.id ?: v.id
            v.nextFocusRightId = chips.getOrNull(i + 1)?.id ?: v.id
            v.nextFocusUpId = autoplay.id
        }
        autoplay.nextFocusDownId = chips.firstOrNull()?.id ?: eps.firstOrNull()?.id ?: autoplay.id
        autoplay.nextFocusRightId = chips.firstOrNull()?.id ?: autoplay.id
        sText("${data.all.size} حلقة", 60, 1018, 400, 30, 22f, beige)
        // Initial focus: resume if progress, else episode 1.
        val target = styledFocusTag?.let { stage!!.findViewWithTag<View>(it) }
        styledFocusTag = null
        when {
            target != null -> focus(target)
            nextSeasonFocus != null -> { focus(chips.getOrNull((nextSeasonFocus ?: 0).coerceIn(0, maxOf(0, chips.lastIndex))) ?: chips.firstOrNull()); nextSeasonFocus = null }
            nextEpisodeFocus != null -> { focus(eps.getOrNull((nextEpisodeFocus ?: 0).coerceIn(0, maxOf(0, eps.lastIndex))) ?: chips.firstOrNull()); nextEpisodeFocus = null }
            ep != null -> focus(stage!!.findViewWithTag<View>("series-resume") ?: eps.firstOrNull())
            eps.isNotEmpty() -> focus(eps.first())
            else -> focus(chips.firstOrNull())
        }
    }


    private fun fullscreenSubtitle(item:MediaEntry):String{
        val parent=selected?.takeIf{it.kind=="series" && item.kind=="episode"}
        val categoryName=snapshot?.categories?.firstOrNull{it.kind==item.kind && it.id==item.categoryId}?.name.orEmpty()
        val episodeIndex=if(item.kind=="episode") episodeList.asSequence().filter{it.season==item.season}.indexOfFirst{it.id==item.id} else -1
        return when(item.kind){
            "live"->categoryName.ifBlank{if(harak||atlas||screen.arabic||screen.homeTheme=="prayer")"بث مباشر" else "Live TV"}
            "episode"->listOfNotNull(parent?.name, "S${item.season}"+if(episodeIndex>=0)"E${episodeIndex+1}" else "", if(harak||atlas||screen.arabic||screen.homeTheme=="prayer")"حلقة" else "Episode").joinToString(" · ")
            else->categoryName.ifBlank{if(harak||atlas||screen.arabic||screen.homeTheme=="prayer")"فيلم" else "Movie"}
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
        val target=PlayerView(context).apply{useController=false;isFocusable=false;tag="fullscreen-player"}
        stage!!.put(target,0,0,1920,1080);playback.attach(target)
        val subtitle=fullscreenSubtitle(item)
        val favoriteItem=selected?.takeIf{it.kind=="series" && item.kind=="episode"}?:item
        fullscreenFavoriteItem=favoriteItem
        val controls=FullscreenControls(context,playback,item,accent,screen.theme,subtitle,identity(favoriteItem) in favorites,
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
            roomy=atlas&&DrawerAppearance.roomy(context),bindLogo={ e,image -> bindChannelLogo(e,image,accent,64) },themeId=screen.theme)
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
        // In the floating live bar, channel up/down always zaps, including while
        // the bar is visible; left/right remain available to wake/navigate it.
        if(controls.pillStyleActive && (key==KeyEvent.KEYCODE_DPAD_UP || key==KeyEvent.KEYCODE_DPAD_DOWN)){
            val hidden=controls.visibility!=View.VISIBLE
            hiddenRemoteKeys.add(key)
            zap(if(key==KeyEvent.KEYCODE_DPAD_UP)-1 else 1,keepControlsHidden=hidden)
            if(!hidden)controls.reveal()
            return true
        }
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
        val controls=fullscreenControls
        if(full && controls!=null && controls.pillStyleActive && controls.visibility==View.VISIBLE){
            controls.conceal();return true
        }
        if(full){full=false
            if(mode=="live"){
                val at=BrowseIndex.positionOf(currentList,playback.entry?.id)
                if(at>=0){ val count=if(atlas)Atlas.LIVE_PAGE else if(harak)8 else 12; offset=(at/count)*count; nextCardFocus=at-offset }
                browse(mode)
            } else {
                val playing=playback.entry
                if(mode=="series" && playing!=null){
                    val idxAll=episodeList.indexOfFirst{it.id==playing.id}
                    if(idxAll>=0){season=episodeList[idxAll].season;val all=episodeList.filter{it.season==season};val idx=all.indexOfFirst{it.id==playing.id};if(idx>=0){val page=if(harak)6 else if(atlas)9 else 10;episodeOffset=((idx/page)*page).coerceIn(0,maxOf(0,all.size-page));nextEpisodeFocus=idx-episodeOffset}}
                } else if(playing!=null && currentList.isNotEmpty()){
                    val idx=BrowseIndex.positionOf(currentList,playing.id);if(idx>=0){offset=(idx/10)*10;nextCardFocus=idx-offset}
                }
                playback.stop();if(mode=="series")renderEpisodes() else detail(false)}
            return true}
        return false
    }
    private fun playChecked(entry:MediaEntry,resumePositionMs:Long=0L) {
        if(panelSelected && !panel.tick())return
        endedPlaybackKey=""
        // Movies: fetch the real container_extension first (fixes wrong .mp4 URLs).
        if (!testMode && entry.kind == "movie" && runCatching { repository.login()?.m3uUrl.isNullOrBlank() }.getOrDefault(false)) {
            val token = generation
            val load = runCatching { repository.prepareVodInfo(entry) }.getOrNull()
            if (load != null) {
                val target = repository
                worker.execute {
                    val enriched = runCatching { load() }.getOrNull() ?: entry
                    main.post { if(!closed && token == generation) playback.play(enriched, resumePositionMs) }
                }
                return
            }
        }
        playback.play(entry,resumePositionMs)
    }
    fun stop(){moving=null;clearMoveInput();foreground=false;updatePanelProgress(null);main.removeCallbacks(panelTick);main.removeCallbacks(panelPoll);detailGeneration++;playback.stop();if(full){full=false;screen.home()}}
    fun close(){moving=null;clearMoveInput();closed=true;connectDialog?.dismiss();updatePanelProgress(null);if(!testMode)panel.close();panelNetwork.shutdownNow();panelLoads.shutdownNow();main.removeCallbacks(panelTick);main.removeCallbacks(panelPoll);generation++;playback.stop();pictures.forEach{com.bumptech.glide.Glide.with(context).clear(it)};pictures.clear();worker.shutdownNow()}
}
