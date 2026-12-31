package com.nuvio.app.features.library

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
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
import kotlinx.serialization.json.Json

// Wire format from Nuvio-One 1.2.0-beta.8.2 RoadMap.packJson (order route).
@Serializable internal data class ChapterRange(val from:Int,val to:Int?=null)
@Serializable internal data class RoadStop(val key:String,val type:String,val title:String,val year:Int=0,
    val imdb:String?=null,val tmdb:Int?=null,val group:String="",val seasons:List<Int> = emptyList(),
    val episodeRange:ChapterRange?=null)
@Serializable internal data class RoadTheme(val accent:String="#72dc9e",val emblem:String="star")
@Serializable internal data class OrderRoute(val name:String="Watch order",val keys:List<String>)
@Serializable internal data class MobilePack(val id:String,val name:String,val theme:RoadTheme=RoadTheme(),
    val nodes:List<RoadStop> = emptyList(),val routes:Map<String,OrderRoute> = emptyMap()) {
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
private val packJson=Json { ignoreUnknownKeys=true;encodeDefaults=true }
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
    fun back(){ if(!busy) { if(adding) adding=false else if(road!=null) draft=null else show=false; error="" } }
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
                    LazyColumn {
                        items(packs.orEmpty(),key={it.id}) { pack ->
                            TextButton({draft=pack}) {Text(pack.theme.emblem+"  "+pack.name+" · "+pack.nodes.size+" stops")}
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
                    fun update(next:List<RoadStop>){ draft=road.copy(nodes=next,routes=emptyMap()) }
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        Button({search="";adding=true},enabled=nodes.size<500){Text("Add title")}
                        TextButton({update(nodes.sortedBy { it.year })}){Text("Sort by year")}
                        TextButton({
                            clipboard.setText(AnnotatedString(packJson.encodeToString(road.ordered())))
                            error="Copied watch order."
                        },enabled=runCatching {road.ordered()}.isSuccess){Text("Copy JSON")}
                        if(packs.orEmpty().any { it.id==road.id }) TextButton({deleting=true}){Text("Delete map")}
                    }
                    LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        item {
                            OutlinedTextField(road.name,{draft=road.copy(name=it.take(100))},label={Text("Roadmap name")})
                            OutlinedTextField(road.theme.emblem,{draft=road.copy(theme=road.theme.copy(emblem=it.take(24)))},label={Text("Emblem")})
                            Row {
                                listOf("#72dc9e","#ffba69","#82baff","#ef95af").forEach { hex ->
                                    TextButton({draft=road.copy(theme=road.theme.copy(accent=hex))}) {
                                        Text(if(hex==road.theme.accent) "◉" else "●",color=Color(0xff000000L+hex.drop(1).toLong(16)))
                                    }
                                }
                            }
                            Text("Watch order · "+nodes.size+" stops",color=color)
                        }
                        itemsIndexed(nodes,key={_,stop->stop.key}) { index,stop ->
                            fun edit(next:RoadStop){update(nodes.toMutableList().apply { set(index,next) })}
                            fun move(to:Int){update(nodes.toMutableList().apply {add(to,removeAt(index))})}
                            val item=items.find { (it.type=="movie")==(stop.type=="movie") &&
                                (stop.imdb!=null && (it.imdbId==stop.imdb || it.id==stop.imdb) ||
                                stop.tmdb!=null && it.tmdbId==stop.tmdb ||
                                stop.imdb==null && stop.tmdb==null && it.name==stop.title && it.stop("").year==stop.year) }
                            Column(Modifier.fillMaxWidth().background(color.copy(alpha=.09f)).padding(10.dp)) {
                                Text((index+1).toString()+". "+stop.title+" · "+stop.year,style=MaterialTheme.typography.titleMedium)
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
                                Row {
                                    IconButton({move(index-1)},enabled=index>0){Icon(Icons.Rounded.ArrowUpward,"Earlier")}
                                    IconButton({move(index+1)},enabled=index<nodes.lastIndex){Icon(Icons.Rounded.ArrowDownward,"Later")}
                                    IconButton({update(nodes-stop)}){Icon(Icons.Rounded.Delete,"Remove title")}
                                    if(item!=null) TextButton({
                                        if(play!=null && stop.seasons.isNotEmpty()) play(item,stop.seasons.first(),stop.episodeRange?.from ?: 1)
                                        else open?.invoke(item)
                                    }){Text("Open")}
                                    else Text("Outside library")
                                }
                            }
                        }
                    }
                    Button({
                        val pack=runCatching {road.ordered()}.getOrNull()
                        if(pack==null) error="Check name, titles and episode ranges."
                        else save(packs.orEmpty().filterNot { it.id==road.id }+pack)
                    },Modifier.fillMaxWidth()){Text("Save roadmap")}
                }
                if(deleting) AlertDialog({deleting=false},title={Text("Delete this roadmap?")},confirmButton={
                    TextButton({deleting=false;save(packs.orEmpty().filterNot { it.id==road?.id })}){Text("Delete")}
                },dismissButton={TextButton({deleting=false}){Text("Cancel")}})
            }
        }
    }
}
