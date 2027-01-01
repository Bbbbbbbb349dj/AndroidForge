package com.nuvio.app.features.library

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.*
import kotlinx.serialization.*
import kotlinx.serialization.json.*

// Wire format from Nuvio-One 1.2.0-beta.8.2 RoadMap.packJson (order route).
@Serializable internal data class ChapterRange(val from:Int,val to:Int?=null)
@Serializable internal data class RoadStop(val key:String,val type:String,val title:String,val year:Int=0,
    val imdb:String?=null,val tmdb:Int?=null,val group:String="",val seasons:List<Int> = emptyList(),
    val episodeRange:ChapterRange?=null)
@Serializable internal data class RoadTheme(val accent:String="#72dc9e",val emblem:String="star")
@Serializable internal data class OrderRoute(val name:String="Watch order",val keys:List<String>)
@Serializable internal data class MobilePack(val id:String,val name:String,val theme:RoadTheme=RoadTheme(),
    val nodes:List<RoadStop> = emptyList(),val routes:Map<String,OrderRoute> = emptyMap(),
    val logo:String?=null,val cast:JsonObject?=null) {
    fun ordered(): MobilePack {
        require(nodes.size in 1..500 && name.isNotBlank() && name.length<=100)
        require(theme.accent.matches(Regex("#[a-fA-F0-9]{6}")))
        val index=nodes.associateBy { it.key }
        val order=routes["order"]?.keys ?: nodes.map { it.key }
        require(index.size==nodes.size && order.size==nodes.size && order.toSet()==index.keys)
        require(nodes.all { it.type in listOf("movie","tv") && it.title.isNotBlank() &&
            it.seasons.all { n -> n>=0 } && it.episodeRange?.let { r -> r.from>0 && (r.to ?: r.from)>=r.from }!=false })
        return copy(nodes=order.map { index.getValue(it) },routes=mapOf("order" to OrderRoute(keys=order)))
    }
}
internal val packJson=Json { ignoreUnknownKeys=true;encodeDefaults=true }
private fun LibraryItem.stop(key:String)=RoadStop(key,if(type=="movie") "movie" else "tv",name,
    releaseInfo?.take(4)?.toIntOrNull() ?: 0,imdbId ?: id.takeIf { it.matches(Regex("tt[0-9]+")) },tmdbId)

@Composable internal fun MobileRoadmaps(items:List<LibraryItem>,open:((LibraryItem)->Unit)?,play:((LibraryItem,Int?,Int?)->Unit)?) {
    val profile=ProfileRepository.activeProfileId
    var show by remember(profile){mutableStateOf(false)}
    FolderIcon(Icons.Rounded.Map,"Roadmap builder"){show=true}
    if(!show) return
    val storage="mobile.roads.372.$profile"
    val clipboard=LocalClipboardManager.current
    val scope=rememberCoroutineScope()
    var packs by remember(profile){mutableStateOf<List<MobilePack>?>(null)}
    var draft by remember(profile){mutableStateOf<MobilePack?>(null)}
    var error by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var community by remember { mutableStateOf(false) }
    var syncing by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    var author by remember { mutableStateOf("") }
    var panel by remember { mutableStateOf("Order") }
    var focus by remember { mutableStateOf("") }
    val road=draft
    LaunchedEffect(storage) {
        try {
            packs=withContext(Dispatchers.Default) {
                LibraryStorage.option(storage)?.let { packJson.decodeFromString<List<MobilePack>>(it) } ?: emptyList()
            }
        } catch (_:Exception) {error="Saved roadmaps could not be read."}
    }
    fun save(next:List<MobilePack>) {
        busy=true
        scope.launch {
            try {
                withContext(Dispatchers.Default) { LibraryStorage.putOption(storage,packJson.encodeToString(next)) }
                packs=next;draft=null;error=""
            } catch (_:Exception) { error="Unable to save roadmap." }
            finally { busy=false }
        }
    }
    fun back(){ if(!busy) { if(adding) adding=false else if(road!=null) draft=null else if(community) community=false else show=false; error="" } }
    fun newId()="mobile-"+kotlin.random.Random.nextLong().toULong().toString(16)
    Dialog(::back,DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().imePadding().padding(16.dp)) {
                Row {
                    TextButton(::back,enabled=!busy){Text(if(road==null || adding) "Back" else "Discard")}
                    Text("Roadmap builder",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                }
                if(error.isNotEmpty()) Text(error,color=MaterialTheme.colorScheme.error)
                if(packs==null || busy) { if(error.isEmpty()) CircularProgressIndicator() }
                else if(road==null) {
                    Row {
                        FilterChip(!community,{community=false},{Text("My maps")})
                        Spacer(Modifier.width(8.dp))
                        FilterChip(community,{community=true},{Text("Community")})
                        IconButton({syncing=true}){Icon(Icons.Rounded.Sync,"Sync private maps")}
                    }
                    if(community) RoadCommunity { id ->
                        busy=true
                        scope.launch {
                            try { draft=fetchRoad(id).copy(id=newId());error="Remix · Save to keep your own copy" }
                            catch(e:CancellationException){throw e}
                            catch(_:Exception){error="This map could not be opened."}
                            finally {busy=false}
                        }
                    } else {
                    Button({draft=MobilePack(newId(),"")}){ Text("Create roadmap") }
                    TextButton({
                        val raw=clipboard.getText()?.text.orEmpty()
                        error=""
                        scope.launch {
                            try {
                                draft=withContext(Dispatchers.Default) {
                                    require(raw.length<=512000)
                                    packJson.decodeFromString<MobilePack>(raw).ordered().copy(id=newId())
                                }
                            } catch (_:Exception){error="Invalid or unsupported watch-order pack."}
                        }
                    }) {Text("Import Nuvio One JSON from clipboard")}
                    LazyVerticalGrid(GridCells.Adaptive(140.dp),horizontalArrangement=Arrangement.spacedBy(12.dp),
                        verticalArrangement=Arrangement.spacedBy(12.dp)) {
                        items(packs.orEmpty(),key={it.id}) { pack ->
                            Card({draft=pack;panel="Order"}) {
                                val first=pack.nodes.firstOrNull()?.imdb?.takeIf {it.matches(Regex("tt[0-9]+"))}
                                if(first!=null) coil3.compose.AsyncImage("https://images.metahub.space/poster/small/"+first+"/img",null,
                                    Modifier.fillMaxWidth().aspectRatio(.72f),contentScale=androidx.compose.ui.layout.ContentScale.Crop)
                                Column(Modifier.padding(12.dp)) {
                                    RoadLogoTitle(pack)
                                    Text(pack.nodes.size.toString()+" stops",style=MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    }
                } else if(adding) {
                    OutlinedTextField(search,{search=it},label={Text("Search library")})
                    LazyColumn {
                        items(items.filter { it.name.contains(search,true) }) { item ->
                            TextButton({
                                draft=road.copy(nodes=road.nodes+item.stop(newId()).copy(group=road.nodes.lastOrNull()?.group.orEmpty()),routes=emptyMap())
                                adding=false
                            }){Text(item.name+" · "+item.releaseInfo.orEmpty())}
                        }
                    }
                } else {
                    val color=Color(0xff000000L+road.theme.accent.drop(1).toLong(16))
                    val nodes=road.nodes
                    val current=nodes.find { it.key==focus } ?: nodes.firstOrNull()
                    val valid=remember(road){runCatching {road.ordered()}.isSuccess}
                    fun update(next:List<RoadStop>){ draft=road.copy(nodes=next,routes=emptyMap()) }
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        TextButton({panel="Order"}){Text("Order")}
                        TextButton({panel="Style"}){Text("Style")}
                        TextButton({panel="Preview"}){Text("Preview")}
                        Button({search="";adding=true},enabled=nodes.size<500){Text("Add title")}
                        TextButton({update(nodes.sortedBy { it.year })}){Text("Sort by year")}
                        TextButton({
                            clipboard.setText(AnnotatedString(packJson.encodeToString(road.ordered())))
                            error="Copied watch order."
                        },enabled=valid){Text("Copy JSON")}
                        TextButton({sharing=true},enabled=valid){Text("Share")}
                        TextButton({draft=road.copy(id=newId(),name=("Copy of "+road.name).take(100))},enabled=valid){Text("Remix")}
                        if(packs.orEmpty().any { it.id==road.id }) TextButton({deleting=true}){Text("Delete map")}
                    }
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        val split=maxWidth>=560.dp && maxWidth>maxHeight
                        Row(Modifier.fillMaxSize(),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                            if(split || panel=="Order" || panel=="Preview") {
                                LazyColumn(Modifier.weight(1f)) {
                                    item {
                                        RoadLogoTitle(road)
                                        Text(nodes.size.toString()+" stops · "+nodes.map {it.group}.filter {it.isNotBlank()}.distinct().size+" chapters")
                                        if(nodes.isEmpty()) Text("Add a title from your library to start.")
                                    }
                                    itemsIndexed(nodes,key={_,stop->stop.key}) { index,stop ->
                                        if(stop.group.isNotBlank() && nodes.getOrNull(index-1)?.group!=stop.group)
                                            Text(stop.group,Modifier.padding(vertical=12.dp),color=color)
                                        val entry=items.find { (it.type=="movie")==(stop.type=="movie") &&
                                            (stop.imdb!=null && (it.imdbId==stop.imdb || it.id==stop.imdb) ||
                                            stop.tmdb!=null && it.tmdbId==stop.tmdb ||
                                            stop.imdb==null && stop.tmdb==null && it.name==stop.title && it.stop("").year==stop.year) }
                                        Row(Modifier.fillMaxWidth().background(if(current==stop) color.copy(alpha=.14f) else Color.Transparent)
                                            .clickable { focus=stop.key;panel="Edit" }.padding(8.dp)) {
                                            val poster=entry?.poster ?: stop.imdb?.takeIf {it.matches(Regex("tt[0-9]+"))}
                                                ?.let {"https://images.metahub.space/poster/small/"+it+"/img"}
                                            if(poster!=null) coil3.compose.AsyncImage(poster,null,Modifier.size(48.dp,72.dp))
                                            Column(Modifier.weight(1f).padding(start=8.dp)) {
                                                Text((index+1).toString()+". "+stop.title,style=MaterialTheme.typography.titleMedium)
                                                Text(listOfNotNull(stop.year.takeIf {it>0}?.toString(),stop.seasons.takeIf {it.isNotEmpty()}?.joinToString(prefix="S"),
                                                    stop.episodeRange?.let {"E"+it.from+"–"+(it.to?:"end")}).joinToString(" · "))
                                                if(entry!=null) TextButton({
                                                    if(play!=null && stop.seasons.isNotEmpty()) play(entry,stop.seasons.first(),stop.episodeRange?.from ?: 1)
                                                    else open?.invoke(entry)
                                                }) {Text("Open")}
                                            }
                                        }
                                    }
                                }
                            }
                            if(split || panel=="Style" || panel=="Edit") Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                                if(panel=="Style" || current==null) {
                            OutlinedTextField(road.name,{draft=road.copy(name=it.take(100))},label={Text("Roadmap name")})
                            OutlinedTextField(road.theme.emblem,{draft=road.copy(theme=road.theme.copy(emblem=it.take(24)))},label={Text("Emblem")})
                            Row {
                                listOf("#72dc9e","#ffba69","#82baff","#ef95af").forEach { hex ->
                                    TextButton({draft=road.copy(theme=road.theme.copy(accent=hex))}) {
                                        Text(if(hex==road.theme.accent) "◉" else "●",color=Color(0xff000000L+hex.drop(1).toLong(16)))
                                    }
                                }
                            }

                                } else key(current.key) {
                                    val stop=current
                                    val index=nodes.indexOf(stop)
                                    fun edit(next:RoadStop){update(nodes.toMutableList().apply { set(index,next) })}
                                    fun move(to:Int){update(nodes.toMutableList().apply {add(to,removeAt(index))})}
                                    Text(stop.title,style=MaterialTheme.typography.titleLarge)
                                    Row {
                                        IconButton({move(index-1)},enabled=index>0){Icon(Icons.Rounded.ArrowUpward,"Earlier")}
                                        IconButton({move(index+1)},enabled=index<nodes.lastIndex){Icon(Icons.Rounded.ArrowDownward,"Later")}
                                        IconButton({update(nodes-stop);panel="Order"}){Icon(Icons.Rounded.Delete,"Remove title")}
                                    }
                                OutlinedTextField(stop.group,{edit(stop.copy(group=it))},label={Text("Chapter")})
                                if(stop.type=="tv") {
                                    var seasons by remember(stop.key){mutableStateOf(stop.seasons.joinToString(","))}
                                    OutlinedTextField(seasons,{v->
                                        if(v.all { it.isDigit() || it==',' }) {
                                            seasons=v;edit(stop.copy(seasons=v.split(',').mapNotNull { it.toIntOrNull() }.distinct()))
                                        }
                                    },label={Text("Seasons (1,2)")})
                                    Row {
                                        val range=stop.episodeRange
                                        OutlinedTextField(range?.from?.toString().orEmpty(),{v->
                                            edit(stop.copy(episodeRange=v.toIntOrNull()?.let { ChapterRange(it,range?.to) }))
                                        },Modifier.weight(1f),label={Text("First episode")})
                                        OutlinedTextField(range?.to?.toString().orEmpty(),{v->
                                            edit(stop.copy(episodeRange=range?.copy(to=v.toIntOrNull())))
                                        },Modifier.weight(1f),enabled=range!=null,label={Text("Last")})
                                    }
                                }

                                    if(stop.type=="tv" && stop.seasons.size>1 && nodes.size+stop.seasons.size<=501)
                                        TextButton({update(nodes.flatMap { if(it!=stop) listOf(it) else stop.seasons.map { n ->
                                            stop.copy(key=newId(),seasons=listOf(n),episodeRange=null) } })}) {Text("Split by season")}
                                    if(stop.type=="tv" && stop.seasons.size==1 && nodes.size<500) {
                                        var cut by remember {mutableStateOf("")}
                                        OutlinedTextField(cut,{cut=it.filter(Char::isDigit)},label={Text("Split after episode")})
                                        val n=cut.toIntOrNull() ?: 0
                                        val first=stop.episodeRange?.from ?: 1
                                        val last=stop.episodeRange?.to
                                        TextButton({update(nodes.toMutableList().apply {
                                            set(index,stop.copy(episodeRange=ChapterRange(first,n)))
                                            add(index+1,stop.copy(key=newId(),episodeRange=ChapterRange(n+1,last)))
                                        })},enabled=n>=first && n<(last ?: Int.MAX_VALUE)){Text("Split episodes")}
                                    }
                                    TextButton({panel="Order"}){Text("Done")}
                                }
                            }
                        }
                    }
                    Button({
                        val pack=runCatching {road.ordered()}.getOrNull()
                        if(pack==null) {panel="Style";error="Check name, titles and episode ranges."}
                        else save(packs.orEmpty().filterNot { it.id==road.id }+pack)
                    },Modifier.fillMaxWidth()){Text("Save roadmap")}
                }
                if(syncing) AlertDialog({syncing=false},title={Text("Sync private roadmaps?")},
                    text={Text("Download missing maps and upload new saved maps to this profile on your official Nuvio account. Conflicting copies stay separate. Nothing is published.")},
                    dismissButton={TextButton({syncing=false}){Text("Cancel")}},confirmButton={
                        TextButton({
                            syncing=false;busy=true
                            val current=packs.orEmpty()
                            scope.launch {
                                try {
                                    val merged=withContext(Dispatchers.Default){syncRoads(profile,current)}
                                    check(profile==ProfileRepository.activeProfileId)
                                    withContext(Dispatchers.Default){ LibraryStorage.putOption(storage,packJson.encodeToString(merged)) }
                                    packs=merged
                                    error="Private maps synced."
                                } catch(e:CancellationException){throw e}
                                catch(_:Exception){error="Sync incomplete. Check official Nuvio sign-in and connection."}
                                finally {busy=false}
                            }
                        }){Text("Sync")}
                    })
                if(sharing && road!=null) AlertDialog({sharing=false},title={Text("Share with Nuvio One?")},
                    text={Column {
                        Text("Submit this roadmap, titles, chapters and credits for public review using your official Nuvio account.")
                        OutlinedTextField(author,{author=it.take(32)},label={Text("Public author name")})
                    }},dismissButton={TextButton({sharing=false}){Text("Cancel")}},
                    confirmButton={TextButton({
                        sharing=false;busy=true
                        scope.launch {
                            try {
                                val body=buildJsonObject {
                                    put("pack",packJson.encodeToJsonElement(road.wirePack()))
                                    put("by",author.trim());put("lang","en")
                                }
                                roadRequest("",body.toString())
                                error="Submitted for review."
                            } catch(e:CancellationException){throw e}
                            catch(_:Exception){error="Submission unconfirmed. Check official Nuvio sign-in and connectivity."}
                            finally {busy=false}
                        }
                    },enabled=author.isNotBlank()){Text("Share")}})
                if(deleting) AlertDialog({deleting=false},title={Text("Delete this roadmap?")},confirmButton={
                    TextButton({deleting=false;save(packs.orEmpty().filterNot { it.id==road?.id })}){Text("Delete")}
                },dismissButton={TextButton({deleting=false}){Text("Cancel")}})
            }
        }
    }
}
