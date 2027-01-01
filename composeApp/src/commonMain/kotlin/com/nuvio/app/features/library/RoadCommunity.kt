package com.nuvio.app.features.library

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.*
import kotlinx.serialization.*
import kotlinx.serialization.json.*

// Nuvio-One 1.2.0-beta.9 RoadShareService and RoadMap.packJson protocol.
internal expect suspend fun roadRequest(path:String,payload:String?=null):String
@Serializable private data class RoadPage(val maps:List<RoadCard>,val more:Boolean=false)
@Serializable private data class RoadCard(val id:String,val name:String,val by:String,val count:Int,
    val accent:String,val first:String?=null,val adds:Int=0)

internal suspend fun fetchRoad(id:String):MobilePack {
    require(id.matches(Regex("[A-Za-z0-9_-]{1,64}")))
    val raw=roadRequest("/"+id+"?to=en")
    return withContext(Dispatchers.Default) {
        val obj=packJson.parseToJsonElement(raw).jsonObject
        require(obj.getValue("id").jsonPrimitive.content==id)
        packJson.decodeFromJsonElement<MobilePack>(obj.getValue("pack")).ordered()
    }
}

@Composable internal fun RoadCommunity(open:(String)->Unit) {
    var top by remember { mutableStateOf(false) }
    var page by remember { mutableIntStateOf(0) }
    var retry by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<RoadPage?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(top,page,retry) {
        result=null
        failed=false
        try {
            val data=roadRequest("?sort="+(if(top)"top" else "new")+"&page="+page+"&lang=en")
            result=withContext(Dispatchers.Default){packJson.decodeFromString<RoadPage>(data)}
        } catch(e:CancellationException){throw e} catch(_:Exception){failed=true}
    }
    Row {
        TextButton({top=!top;page=0}){Text(if(top)"Popular ↓" else "Newest ↓")}
        TextButton({page--},enabled=page>0){Text("Previous")}
        TextButton({page++},enabled=result?.more==true){Text("Next")}
    }
    if(failed) TextButton({retry++}){Text("Community unavailable · Retry")}
    else if(result==null) LinearProgressIndicator()
    else key(page,top) {
        LazyVerticalGrid(GridCells.Adaptive(136.dp),horizontalArrangement=Arrangement.spacedBy(12.dp),
            verticalArrangement=Arrangement.spacedBy(12.dp)) {
            items(result!!.maps.distinctBy{it.id},key={it.id}) { road ->
                Card({open(road.id)}) {
                    val imdb=road.first?.takeIf { it.matches(Regex("tt[0-9]+")) }
                    if(imdb!=null) AsyncImage("https://images.metahub.space/poster/small/"+imdb+"/img",null,
                        Modifier.fillMaxWidth().aspectRatio(.72f),contentScale=ContentScale.Crop)
                    Column(Modifier.padding(12.dp)) {
                        Text(road.name.take(100),style=MaterialTheme.typography.titleMedium)
                        Text("By "+road.by.take(48)+" · "+road.count+" stops",style=MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
