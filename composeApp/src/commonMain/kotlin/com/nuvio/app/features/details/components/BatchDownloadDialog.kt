@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
package com.nuvio.app.features.details.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.downloads.*
import com.nuvio.app.features.streams.StreamItem
import kotlinx.coroutines.*

private val mint:Color @Composable get()=MaterialTheme.colorScheme.primary
private val pine:Color @Composable get()=MaterialTheme.colorScheme.primaryContainer
private val tile:Color @Composable get()=MaterialTheme.colorScheme.surfaceVariant
private val dim:Color @Composable get()=MaterialTheme.colorScheme.onSurfaceVariant
private val curve = RoundedCornerShape(12.dp)
private val coordinator = BatchDownloadCoordinator

@Composable private fun Note(text:String, modifier:Modifier=Modifier, color:Color=dim, lines:Int=2) {
    Text(text,modifier,color=color,fontSize=13.sp,lineHeight=17.sp,maxLines=lines,overflow=TextOverflow.Ellipsis)
}
@Composable private fun Strip(content:@Composable RowScope.()->Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),Arrangement.spacedBy(6.dp),Alignment.CenterVertically,content)
}
@Composable private fun Chip(label:String, selected:Boolean=false, click:()->Unit) {
    FilterChip(selected,click,{Text(label,fontSize=13.sp)},shape=curve,
        colors=FilterChipDefaults.filterChipColors(selectedContainerColor=pine,selectedLabelColor=mint))
}
@Composable private fun Field(label:String,text:String,modifier:Modifier=Modifier,edit:(String)->Unit) {
    OutlinedTextField(text,edit,modifier,label={Text(label,maxLines=1)},singleLine=true,shape=curve)
}
private fun SourceSize?.display() = this?.let { (if (it.approximate) "~" else "") + formatBytes(it.bytes) } ?: "Unknown"
private fun StreamItem.summary() = (listOf(addonName) + attributes().filterKeys { it in setOf("Quality","Audio","Protocol") }.values.flatten()).joinToString(" · ")

@Composable
fun BatchDownloadDialog(plan: BatchDownloadPlan, isEpisodeWatched:(MetaVideo)->Boolean={false},
                        onDismissRequest:()->Unit,onConfirm:(allowPartial:Boolean)->Unit) {
    val vm = viewModel<BatchSession> { BatchSession() }
    val downloads by DownloadsRepository.uiState.collectAsState()
    val all = remember(plan.episodesBySeason) {
        plan.episodesBySeason.flatMap { (season,videos) -> videos.map { RailEpisode(season,it) } }
    }
    val rows = remember(all,plan.selectedEpisodeKeys) { all.filter { it.key in plan.selectedEpisodeKeys } }
    val existing = remember(downloads,all) { all.mapNotNull { ep ->
        findEpisodeDownload(downloads.items,plan.meta.id,ep.video,ep.season)?.let { ep.key to it.status }
    }.toMap() }
    val selecting = plan.step == BatchDialogStep.EpisodeSelection
    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("All") }
    DisposableEffect(plan.meta.id) { vm.start(plan); onDispose { vm.reset() } }
    fun back() {
        when {
            !selecting && vm.page != "Sources" -> vm.page="Sources"
            !selecting && !plan.isSingleTitle -> { vm.stop(); coordinator.goToEpisodeSelection() }
            else -> onDismissRequest()
        }
    }
    Dialog(::back,DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        MaterialTheme {
            Surface(Modifier.fillMaxSize().testTag("batch-workspace")) {
                Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal=12.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        IconButton(::back) { Icon(Icons.Rounded.ArrowBack,"Back") }
                        Text("Batch download",Modifier.weight(1f),fontWeight=FontWeight.Bold,fontSize=19.sp)
                        Note(if(selecting) "1 / 2" else "2 / 2")
                        if (!selecting) IconButton({vm.page="Preferences"}) { Icon(Icons.Rounded.Settings,"Batch settings") }
                    }
                    if (selecting) {
                        val season = plan.visibleSeason
                        val seasonRows = all.filter { it.season == season }
                        val visible = seasonRows.filter {
                            val video = it.video
                            val done = existing[it.key] == DownloadStatus.Completed
                            val selected = it.key in plan.selectedEpisodeKeys
                            listOfNotNull(video.episode?.toString(),video.title,video.overview).any { s -> s.contains(search,true) } &&
                                when(filter) {
                                    "Selected" -> selected
                                    "Unselected" -> !selected
                                    "Downloaded" -> done
                                    "Not downloaded" -> !done
                                    else -> true
                                }
                        }
                        fun select(keys:Set<String>) { vm.log("selection",keys.size); coordinator.selectKeys(keys) }
                        var range by remember { mutableStateOf(false) }
                        LazyColumn(Modifier.weight(1f).testTag("episode-selection")) {
                            item {
                                AsyncImage(plan.meta.background ?: plan.meta.poster,null,Modifier.fillMaxWidth().aspectRatio(16f/9f),contentScale=ContentScale.Crop)
                                Text(plan.meta.name,fontSize=20.sp,fontWeight=FontWeight.Bold)
                                Note("Season $season · " + seasonRows.size + " episodes")
                                Field("Search episodes",search,Modifier.fillMaxWidth()) { search=it }
                                if (plan.availableSeasons.size > 1) Strip {
                                    plan.availableSeasons.forEach { Chip("Season $it",it==season) { coordinator.showSeason(it) } }
                                }
                                Strip {
                                    Chip("Select all") { select(plan.selectedEpisodeKeys + seasonRows.filter { it.key !in existing }.map { it.key }) }
                                    Chip("Deselect all") { select(plan.selectedEpisodeKeys - seasonRows.map { it.key }.toSet()) }
                                    Chip("Range") { range=true }
                                }
                                Strip { listOf("All","Selected","Unselected","Downloaded","Not downloaded").forEach { Chip(it,it==filter){filter=it} } }
                            }
                            items(visible,key={it.key}) { row ->
                                val selected = row.key in plan.selectedEpisodeKeys
                                val video = row.video
                                Row(Modifier.fillMaxWidth().background(if(selected) pine else Color.Transparent,curve)
                                    .clickable(enabled=selected || row.key !in existing) {
                                        select(if(selected) plan.selectedEpisodeKeys-row.key else plan.selectedEpisodeKeys+row.key)
                                    }.padding(vertical=9.dp,horizontal=5.dp),verticalAlignment=Alignment.CenterVertically) {
                                    AsyncImage(video.thumbnail ?: plan.meta.background,null,Modifier.width(92.dp).aspectRatio(16f/9f),contentScale=ContentScale.Crop)
                                    Column(Modifier.weight(1f).padding(horizontal=9.dp)) {
                                        Text(row.label+"  "+video.title,maxLines=2,fontWeight=FontWeight.SemiBold,fontSize=14.sp)
                                        video.overview?.let { Note(it) }
                                        Note(listOfNotNull(video.runtime?.let { "$it min" },existing[row.key]?.name ?: "Not downloaded",
                                            "Watched".takeIf { isEpisodeWatched(video) }).joinToString(" · "),color=mint)
                                    }
                                    Checkbox(selected,null,enabled=row.key !in existing)
                                }
                            }
                        }
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text(rows.size.toString()+" / "+all.size+" selected",Modifier.weight(1f))
                            Button({coordinator.continueToSourceSelection()},enabled=rows.isNotEmpty()) { Text("Continue") }
                        }
                        if(range) {
                            var from by remember { mutableStateOf("") }
                            var to by remember { mutableStateOf("") }
                            val lo=from.toIntOrNull()
                            val hi=to.toIntOrNull()
                            AlertDialog({range=false},title={Text("Select range")},text={
                                Column { Field("From",from){from=it}; Field("Through",to){to=it} }
                            },confirmButton={ TextButton({
                                select(plan.selectedEpisodeKeys + seasonRows.filter { it.key !in existing && (it.video.episode ?: -1) in lo!!..hi!! }.map { it.key })
                                range=false
                            },enabled=lo!=null && hi!=null && lo<=hi){ Text("Select") } })
                        }
                    } else if(rows.isNotEmpty()) Workspace(plan,rows,existing,vm,onConfirm)
                    else Text("No episodes selected")
                }
            }
        }
    }
}

@Composable private fun ColumnScope.Workspace(plan:BatchDownloadPlan,rows:List<RailEpisode>,existing:Map<String,DownloadStatus>,
                                               vm:BatchSession,confirm:(Boolean)->Unit) {
    val current = rows.firstOrNull { it.key==vm.active } ?: rows.first()
    val eligible = rows.filter { it.key !in existing }
    val ready = eligible.mapNotNull { vm.picks[it.key] }
    val known = ready.mapNotNull { it.size }.filterNot { it.approximate }.sumOf { it.bytes }
    val estimated = ready.mapNotNull { it.size }.filter { it.approximate }.sumOf { it.bytes }
    val unknown = ready.count { it.size==null }
    val total = if(known+estimated==0L) "Size unknown" else SourceSize(known+estimated,estimated>0).display() +
        if(unknown>0) " + $unknown unknown" else ""
    val blocked = vm.prefs.maxMb?.let { max -> ready.any { (it.size?.bytes ?: 0) > max*1_000_000 } } == true
    var partial by remember { mutableStateOf(false) }
    fun submit() {
        val plans=rows.groupBy { it.season }.mapValues { (season,entries) ->
            PlannedSeasonEpisodes(season,entries.map {
                val pick=vm.picks[it.key]
                val status=when {
                    it.key in existing -> EpisodePlanStatus.AlreadyDownloaded
                    pick==null -> EpisodePlanStatus.NoSourceFound
                    else -> EpisodePlanStatus.Ready
                }
                PlannedEpisodeItem(it.video,status,pick?.stream,userOverridden=pick?.manual==true)
            })
        }
        coordinator.applyMappings(plans,BatchDownloadFilters(maximumSizeMb=vm.prefs.maxMb,enforceSizeDuringTransfer=true,
            subtitleLanguages=vm.subtitles.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet(),
            priority=vm.prefs.order,recoveryFields=vm.prefs.fields,flexibleFields=vm.prefs.flexible,minimumSizeMb=vm.prefs.minMb,
            saveSubtitles=vm.saveSubs,saveSkipMarkers=vm.saveSkip))
        vm.log("review-confirmed",ready.size)
        confirm(ready.size<rows.size)
    }
    Row(verticalAlignment=Alignment.CenterVertically) {
        AsyncImage(plan.meta.poster,null,Modifier.size(42.dp,58.dp),contentScale=ContentScale.Crop)
        Column(Modifier.weight(1f).padding(horizontal=10.dp)) {
            Text(plan.meta.name,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
            Note("Season "+rows.map { it.season }.distinct().joinToString()+" · "+rows.size+" episodes",lines=1)
            LinearProgressIndicator(progress={ ready.size.toFloat()/rows.size },modifier=Modifier.fillMaxWidth().padding(top=6.dp))
        }
        Note(ready.size.toString()+"/"+rows.size,color=mint)
    }
    Strip { listOf("Sources","Preferences","Review").forEach { Chip(it,vm.page==it){ vm.page=it } } }
    fun match() { if(vm.matching) vm.stop() else vm.match(plan,eligible) }
    DiscoveryWork(plan,eligible,vm,false)
    when(vm.page) {
        "Sources" -> Picker(plan,rows,current,existing,vm)
        "Preferences" -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Button(::match,Modifier.fillMaxWidth()) { Text(if(vm.matching) "Stop matching" else "Match remaining episodes") }
            DiscoveryWork(plan,eligible,vm,true)
            Note("Only unmapped episodes change. Enable fallback to allow alternatives.")
            Rules(vm.prefs,vm.results.values.flatMap { it.streams }.distinct(),true) { vm.prefs=it }
            Chip("Save subtitles",vm.saveSubs){vm.saveSubs=!vm.saveSubs}
            if(vm.saveSubs) Field("Subtitle codes (hi,en)",vm.subtitles){vm.subtitles=it}
            Chip("Save skip markers",vm.saveSkip){vm.saveSkip=!vm.saveSkip}
        }
        else -> {
            val limits by DownloadsSettingsRepository.concurrencyLimits.collectAsState()
            val storage by produceState<Long?>(null) { value=withContext(Dispatchers.Default){batchStorageBytes()} }
            val missing=eligible.filter { it.key in vm.rejected && it.key !in vm.picks }
            LazyColumn(Modifier.weight(1f).testTag("review")) {
                item {
                    Text("Review "+rows.size+" episodes",fontWeight=FontWeight.Bold)
                    Note(ready.size.toString()+" mapped · "+(rows.size-ready.size)+" unmapped · "+missing.size+" unavailable")
                    Note("Known "+formatBytes(known)+" · Estimated "+formatBytes(estimated)+" · $unknown unknown")
                    Note("Internal space "+(storage?.let(::formatBytes) ?: "unknown")+" · Parallel "+limits[DownloadConcurrencyLimit.TotalDownloads])
                    Note("Subtitles "+(if(vm.saveSubs) vm.subtitles.ifBlank { "player default" } else "off")+" · Skip markers "+if(vm.saveSkip) "check on download" else "off")
                    Strip {
                        Chip(if(vm.matching) "Stop matching" else "Resolve remaining") { match() }
                        if(missing.isNotEmpty() && missing.size<rows.size) Chip("Remove unavailable") {
                            coordinator.selectKeys(plan.selectedEpisodeKeys-missing.map { it.key }.toSet())
                        }
                    }
                }
                items(rows,key={it.key}) { ep ->
                    val pick=vm.picks[ep.key]
                    Column(Modifier.fillMaxWidth().clickable { vm.active=ep.key; vm.page="Sources" }.padding(vertical=10.dp)) {
                        Text(ep.label+"  "+ep.video.title,fontWeight=FontWeight.SemiBold)
                        Note(existing[ep.key]?.name ?: pick?.stream?.summary() ?: vm.rejected[ep.key] ?: "No source selected")
                        if(pick!=null) Note(pick.size.display()+if(pick.manual) " · Manual" else " · Matched",color=mint)
                    }
                }
            }
        }
    }
    if(blocked) Note("Over size limit. Change source or limit.",color=MaterialTheme.colorScheme.error)
    Row(Modifier.fillMaxWidth().padding(vertical=5.dp),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(ready.size.toString()+"/"+rows.size+" ready",fontWeight=FontWeight.Bold)
            Note(total,color=mint,lines=3)
        }
        TextButton({vm.page=if(vm.page=="Review") "Sources" else "Review"}) { Text(if(vm.page=="Review") "Sources" else "Review") }
        Button({
            if(vm.page!="Review") vm.page="Review" else if(ready.size<rows.size) partial=true else submit()
        },enabled=ready.isNotEmpty() && !vm.matching && !blocked){ Text("Start") }
    }
    if(partial) AlertDialog({partial=false},title={Text("Download mapped episodes only?")},
        text={Text((rows.size-ready.size).toString()+" episodes will be skipped.")},
        confirmButton={TextButton({partial=false;submit()}){Text("Start "+ready.size)}},
        dismissButton={TextButton({partial=false}){Text("Cancel")}})
}

@Composable private fun Rules(value:Criteria, options:List<StreamItem>, preferences:Boolean, change:(Criteria)->Unit) {
    val values by produceState<Map<String,List<String>>>(emptyMap(),options) {
        this.value=withContext(Dispatchers.Default) {
            options.flatMap { it.attributes().entries }.groupBy({it.key},{it.value}).mapValues { it.value.flatten().distinct() }
        }
    }
    Text(if(preferences) "Matching priority" else "Sort by",fontWeight=FontWeight.Bold)
    Strip { listOf("Default","Highest quality","Lowest quality","Smallest size","Largest size","Balanced").forEach {
        Chip(it,value.order==it){change(value.copy(order=it))}
    } }
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Field("Min MB",value.minMb?.toString().orEmpty(),Modifier.weight(1f)) { v ->
            if(v.isEmpty() || (v.toLongOrNull() ?: -1L) in 1L..999999L) change(value.copy(minMb=v.toLongOrNull()))
        }
        Field("Max MB",value.maxMb?.toString().orEmpty(),Modifier.weight(1f)) { v ->
            if(v.isEmpty() || (v.toLongOrNull() ?: -1L) in 1L..999999L) change(value.copy(maxMb=v.toLongOrNull()))
        }
    }
    if(preferences) Note("Maximum applies to each download, including manual picks.")
    (values.keys+value.fields.keys).forEach { key ->
        val choices = (values[key].orEmpty()+value.options(key)).distinct()
        if (choices.isNotEmpty()) {
            Text(key,Modifier.padding(top=8.dp),fontWeight=FontWeight.SemiBold)
            Strip {
                Chip("Any",key !in value.fields) { change(value.set(key,null)) }
                choices.forEach { option ->
                    val label=if(key=="Extension") options.find { it.addonId==option }?.addonName ?: "Selected" else option
                    Chip(label,option in value.options(key)){change(value.toggle(key,option))}
                }
            }
            if(preferences && key in value.fields) Chip("Allow fallback",key in value.flexible) {
                change(value.copy(flexible=if(key in value.flexible) value.flexible-key else value.flexible+key))
            }
        }
    }
    TextButton({change(Criteria())}) { Text("Reset") }
}

@Composable private fun ColumnScope.Picker(plan:BatchDownloadPlan,rows:List<RailEpisode>,current:RailEpisode,
                                          existing:Map<String,DownloadStatus>,vm:BatchSession) {
    val key=current.key
    val state=vm.results[key]
    val pick=vm.picks[key]
    val scope=rememberCoroutineScope()
    var railFilter by remember { mutableStateOf("All") }
    var menu by remember { mutableStateOf(false) }
    var grouped by remember {mutableStateOf(false)}
    var collapsed by remember(key){mutableStateOf(emptySet<String>())}
    var sorting by remember {mutableStateOf(false)}
    var rescan by remember {mutableStateOf(false)}
    var sheet by remember { mutableStateOf(false) }
    var details by remember(key) { mutableStateOf<StreamItem?>(null) }
    val visible=rows.filter { ep ->
        ep.key==key || when(railFilter) {
            "Mapped" -> ep.key in vm.picks
            "Unmapped" -> ep.key !in vm.picks
            "Searching" -> vm.results[ep.key]?.loading==true
            "Unavailable" -> ep.key in vm.rejected
            else -> true
        }
    }
    val scroll=rememberLazyListState()
    LaunchedEffect(key,visible.indexOf(current)) { scroll.scrollToItem(visible.indexOf(current)) }
    LaunchedEffect(key,key in existing) {
        vm.active=key
        vm.log("navigation")
        if(key !in existing) { delay(220); vm.discover(plan,current) }
    }
    Row(Modifier.fillMaxWidth().weight(1f),horizontalArrangement=Arrangement.spacedBy(9.dp)) {
        Column(Modifier.width(56.dp)) {
            Box {
                TextButton({menu=true},contentPadding=PaddingValues(0.dp)) { Text("Filter",fontSize=13.sp) }
                DropdownMenu(menu,{menu=false}) {
                    listOf("All","Mapped","Unmapped","Searching","Unavailable").forEach {
                        DropdownMenuItem({Text(it)}, {railFilter=it;menu=false})
                    }
                }
            }
            LazyColumn(Modifier.testTag("episode-rail"),state=scroll,verticalArrangement=Arrangement.spacedBy(5.dp)) {
                items(visible,key={it.key}) { ep ->
                    val mapped=ep.key in vm.picks
                    val active=key==ep.key
                    Column(Modifier.fillMaxWidth().background(if(active) mint else if(mapped) pine else tile,curve)
                        .clickable { vm.active=ep.key }.padding(vertical=8.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                        val ink=if(active) MaterialTheme.colorScheme.onPrimary else if(mapped) mint else dim
                        if(plan.seasonsToSource.size>1) Note("S"+ep.season,color=ink)
                        Text((ep.video.episode ?: 1).toString().padStart(2,'0'),color=ink,fontWeight=FontWeight.Bold)
                        when {
                            ep.key in existing -> Icon(Icons.Rounded.DoneAll,existing[ep.key]?.name,Modifier.size(18.dp),ink)
                            mapped -> Icon(Icons.Rounded.Check,"Mapped",Modifier.size(18.dp),ink)
                            vm.results[ep.key]?.loading==true -> CircularProgressIndicator(Modifier.size(17.dp),color=ink,strokeWidth=2.dp)
                            ep.key in vm.rejected -> Icon(Icons.Rounded.Warning,"Unavailable",Modifier.size(18.dp),ink)
                            else -> Text("○",color=ink)
                        }
                    }
                }
            }
        }
        Column(Modifier.weight(1f)) {
            val index=rows.indexOf(current)
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(current.label+"  "+current.video.title,Modifier.weight(1f),fontWeight=FontWeight.Bold,maxLines=2,overflow=TextOverflow.Ellipsis)
                IconButton({vm.active=rows[index-1].key},enabled=index>0) {Icon(Icons.Rounded.ChevronLeft,"Previous")}
                IconButton({vm.active=rows[index+1].key},enabled=index<rows.lastIndex) {Icon(Icons.Rounded.ChevronRight,"Next")}
            }
            Row(verticalAlignment=Alignment.CenterVertically) {
                Note(existing[key]?.name ?: pick?.stream?.summary() ?: vm.rejected[key] ?: "Awaiting selection",Modifier.weight(1f),if(pick!=null) mint else dim)
                if(pick!=null) IconButton({vm.choose(key,null)}) {Icon(Icons.Rounded.Close,"Remove mapping")}
            }
            if(key !in existing) {
                val sources=state?.streams.orEmpty()
                val search=vm.query
                val rule=vm.filters
                val filtered by androidx.compose.runtime.key(key) { produceState<List<StreamItem>>(emptyList(),sources,search,rule,pick) {
                    if(search.isNotEmpty()) delay(100)
                    value=withContext(Dispatchers.Default) {
                        rule.ranked(sources.filter { it.searchable(search) }) {
                            if(it==pick?.stream) pick.size?.bytes else it.sizeHint()?.bytes
                        }
                    }
                    vm.log("filtered",value.size)
                } }
                OutlinedTextField(search,{vm.query=it},Modifier.fillMaxWidth(),singleLine=true,
                    placeholder={Text("Search sources")},leadingIcon={Icon(Icons.Rounded.Search,null)},
                    trailingIcon={if(search.isNotEmpty()) IconButton({vm.query=""}){Icon(Icons.Rounded.Close,"Clear search")}})
                Strip {
                    IconButton({sorting=true}){Icon(Icons.Rounded.Sort,"Sort")}
                    IconButton({sheet=true}){Icon(Icons.Rounded.FilterList,"Filters")}
                    if(rule.fields.isNotEmpty()) Note(rule.fields.size.toString())
                    IconButton({scope.launch {vm.discover(plan,current,true)}},enabled=state?.loading!=true){Icon(Icons.Rounded.Refresh,"Refresh episode")}
                    IconButton({rescan=true}){Icon(Icons.Rounded.Search,"Rescan scope")}
                    Chip("Groups",grouped){grouped=!grouped}
                    if(vm.matching) TextButton({vm.stop()}){Text("Cancel")}
                    if(pick!=null) TextButton({details=pick.stream}){Text("Match Across Episodes")}
                }
                if(sorting) ModalBottomSheet({sorting=false}) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                        listOf("Default","Highest quality","Lowest quality","Smallest size","Largest size",
                            "Extension","Provider","Host","Release name","Discovery order").forEach { order ->
                            TextButton({vm.filters=rule.copy(order=order);sorting=false}) {Text(order)}
                        }
                    }
                }
                if(rescan) ModalBottomSheet({rescan=false}) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Rescan sources · keep selections")
                        listOf("Current episode" to listOf(current),"Unmatched" to rows.filter {it.key !in vm.picks},
                            "Failed episodes" to rows.filter {it.key in vm.rejected},"Entire batch" to rows).forEach { (label,scopeRows) ->
                            TextButton({rescan=false;vm.match(plan,scopeRows.filter {it.key !in existing},rescan=true)},enabled=!vm.matching){Text(label)}
                        }
                    }
                }
                val groups=sources.groupBy { it.addonId }
                Strip {
                    Chip("All "+sources.size,rule.fields["Extension"]==null){vm.filters=rule.set("Extension",null)}
                    (state?.providers.orEmpty().keys+groups.keys).forEach { id ->
                        val provider=state?.providers?.get(id)
                        val group=groups[id].orEmpty()
                        val label=group.firstOrNull()?.addonName ?: provider?.name.orEmpty()
                        val suffix=provider?.status?.takeIf { it!="Ready" } ?: ""
                        Chip(label+" "+group.size+" "+suffix,rule.fields["Extension"]==id){vm.filters=rule.set("Extension",id)}
                    }
                }
                if(state?.loading!=false) LinearProgressIndicator(Modifier.fillMaxWidth())
                Note(filtered.size.toString()+" sources · "+(state?.providers?.count { it.value.status!="Searching" } ?: 0)+"/"+state?.providers.orEmpty().size+" finished")
                if(filtered.isEmpty() && state?.loading==false) Note("No matches. Refresh or change filters.")
                val sections=remember(filtered,grouped) {
                    if(grouped) filtered.groupBy { it.addonName+" · "+(it.sourceProvider() ?: "Unknown") } else mapOf("" to filtered)
                }
                LazyColumn(Modifier.weight(1f).testTag("source-results"),verticalArrangement=Arrangement.spacedBy(7.dp)) {
                    sections.forEach { (label,section) ->
                    if(grouped) item {TextButton({collapsed=if(label in collapsed) collapsed-label else collapsed+label}) {
                        Text(label+" ("+section.size+") "+if(label in collapsed)"+" else "−")
                    }}
                    if(!grouped || label !in collapsed) itemsIndexed(section,key={i,s->key+"-"+label+"-"+s.hashCode()+"-"+i}) { _,s ->
                        val selected=pick?.stream==s
                        val attrs=remember(s){s.attributes()}
                        Column(Modifier.fillMaxWidth().background(if(selected) pine else tile,curve)
                            .border(1.dp,if(selected) mint else tile,curve)
                            .combinedClickable(onClick={vm.choose(key,s)},onLongClick={details=s}).padding(10.dp)) {
                            Row {
                                Text(attrs["Quality"]?.firstOrNull() ?: "Auto",Modifier.weight(1f),fontWeight=FontWeight.Bold)
                                Note((if(selected) pick?.size else s.sizeHint()).display()+if(selected) "  ✓" else "  ○",color=mint)
                            }
                            Text(listOfNotNull(s.addonName,s.sourceName).distinct().joinToString(" · "),fontSize=14.sp,maxLines=2)
                            Note(s.title ?: s.name.orEmpty(),lines=1)
                            Row(verticalAlignment=Alignment.CenterVertically) {
                                Note(listOf("Audio","Sub/dub","Format","Protocol").flatMap { attrs[it].orEmpty() }.joinToString(" · "),Modifier.weight(1f))
                                IconButton({details=s}) {Icon(Icons.Rounded.Info,"Source details",Modifier.size(19.dp),dim)}
                            }
                        }
                    }
                }
                }
                if(sheet) ModalBottomSheet({sheet=false}) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                        var draft by remember {mutableStateOf(vm.filters)}
                        Rules(draft,sources,false) {draft=it}
                        Button({vm.filters=draft;sheet=false}) {Text("Apply filters")}
                    }
                }
                details?.let { s ->
                    val attrs=s.attributes()
                    val clipboard=LocalClipboardManager.current
                    val similar=Criteria(fields=attrs.filterKeys { it!="Subtitles" }
                        .mapNotNull { (k,v) -> v.firstOrNull()?.let { k to it } }.toMap(),flexible=emptySet())
                    ModalBottomSheet({details=null}) {
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                            Text(s.addonName,fontWeight=FontWeight.Bold)
                            Text(s.title ?: s.name.orEmpty())
                            attrs.filterKeys { it!="Extension" }.filterValues { it.isNotEmpty() }.forEach { (k,v) -> Note(k+" · "+v.joinToString()) }
                            s.behaviorHints.selectedVideoHeight?.let { Note("Selected height · $it") }
                            Note("Size · "+(if(pick?.stream==s) pick.size else s.sizeHint()).display())
                            Button({vm.choose(key,s);details=null}) {Text("Select for this episode")}
                            if(pick?.stream==s) TextButton({vm.choose(key,null);details=null}){Text("Remove mapping")}
                            TextButton({vm.prefs=similar;details=null;vm.page="Preferences"}){Text("Use as preferences")}
                            var matchRule by remember(s){mutableStateOf(similar)}
                            var replace by remember(s){mutableStateOf(false)}
                            var targets by remember(s){mutableStateOf(rows.map {it.key}.toSet()-key)}
                            Text("Match Across Episodes",style=MaterialTheme.typography.titleMedium)
                            Strip {
                                Chip("Strict",matchRule==similar){matchRule=similar}
                                Chip("Closest"){matchRule=similar.copy(flexible=similar.fields.keys)}
                                Chip("Replace picks",replace){replace=!replace}
                            }
                            Strip {rows.filter {it.key!=key && it.key !in existing}.forEach { ep ->
                                Chip(ep.label,ep.key in targets){targets=if(ep.key in targets) targets-ep.key else targets+ep.key}
                            }}
                            similar.fields.forEach { (field,v) ->
                                val mode=when(field){ !in matchRule.fields -> "Ignore"; in matchRule.flexible -> "Preferred";else -> "Required" }
                                TextButton({matchRule=when(mode) {
                                    "Required" -> matchRule.copy(flexible=matchRule.flexible+field)
                                    "Preferred" -> matchRule.set(field,null).copy(flexible=matchRule.flexible-field)
                                    else -> matchRule.set(field,v)
                                }}){Text(field+" · "+mode)}
                            }
                            Button({vm.choose(key,s);vm.match(plan,rows.filter {it.key in targets && it.key !in existing},matchRule,replace=replace);details=null},enabled=!vm.matching){Text("Start matching")}
                            TextButton({
                                clipboard.setText(AnnotatedString(listOf("Quality","Protocol","Format","Codec","Dynamic range").flatMap { attrs[it].orEmpty() }.joinToString(" · ")))
                                details=null
                            }){Text("Copy safe details")}
                        }
                    }
                }
            }
        }
    }
}
