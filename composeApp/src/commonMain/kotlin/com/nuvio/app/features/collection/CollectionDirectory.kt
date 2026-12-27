package com.nuvio.app.features.collection

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.titleLineLimit
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.library.*
import com.nuvio.app.features.profiles.rememberProfileImagePicker
import com.nuvio.app.features.watching.application.WatchingState

@Composable
internal fun CollectionDirectory(state:FolderDetailUiState,folder:CollectionFolder,watchedKeys:Set<String>,
    back:()->Unit,open:(MetaPreview)->Unit,classic:()->Unit) {
    val root="collections.${state.collectionId}.${folder.id}"
    var saved by browseOption("$root.saved","no")
    var cover by browseOption("$root.cover","")
    var storedLayout by browseOption("$root.layout","3")
    val layout=storedLayout.takeIf { it in listOf("List","2","3","4") } ?: "4"
    var order by browseOption("$root.order","Source order")
    var count by browseOption("$root.count","0")
    var done by browseOption("$root.watched","0")
    var editing by remember(root){mutableStateOf(false)}
    var query by remember(root){mutableStateOf("")}
    var type by remember(root){mutableStateOf("All titles")}
    var filter by remember(root){mutableStateOf("All")}
    var genre by remember(root){mutableStateOf("All genres")}
    var controls by remember(root){mutableStateOf(false)}
    var shuffle by remember(root){mutableStateOf(0)}
    val picker=rememberProfileImagePicker({cover=it;editing=false},{editing=false})
    val tab=state.selectedTab
    val all=remember(state.tabs){state.tabs.flatMap{it.items}.distinctBy{it.stableKey()}}
    val watched=remember(all,watchedKeys){all.filter{WatchingState.isPosterWatched(watchedKeys=watchedKeys,item=it)}.map{it.stableKey()}.toSet()}
    LaunchedEffect(root,all.size,watched.size,state.isLoading){
        if(!state.isLoading&&all.isNotEmpty()){count=all.size.toString();done=watched.size.toString()}
    }
    val titles=remember(tab,all,query,order,type,genre,filter,shuffle,watched) {
        val shown=(tab?.items?:all).distinctBy{it.stableKey()}.filter{
            it.name.contains(query.trim(),true) && (type=="All titles"||it.type==if(type=="Movies")"movie" else "series") &&
                (genre=="All genres" || genre in it.genres) && (filter=="All"||(it.stableKey() in watched)==(filter=="Watched"))
        }
        if(shuffle>0)shown.shuffled(kotlin.random.Random(shuffle)) else when(order){
            "Title A–Z"->shown.sortedBy{it.name.lowercase()}
            "Newest first"->shown.sortedByDescending{it.releaseInfo}
            "Oldest first"->shown.sortedBy{it.releaseInfo}
            "Highest rated"->shown.sortedByDescending{it.imdbRating?.toDoubleOrNull()}
            else->shown
        }
    }
    val bottom=nuvioSafeBottomPadding(22.dp)
    Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background,contentColor=MaterialTheme.colorScheme.onBackground){
        Column(Modifier.statusBarsPadding().padding(horizontal=17.dp)){
            Row(verticalAlignment=Alignment.CenterVertically){
                FolderIcon(Icons.AutoMirrored.Rounded.ArrowBack,"Back",back)
                Text(folder.title, Modifier.weight(1f), fontSize=22.sp, fontWeight=FontWeight.Bold,
                    maxLines=titleLineLimit(),overflow=TextOverflow.Ellipsis)
                FolderIcon(Icons.Rounded.MoreVert,"Collection options"){controls=true}
            }
            LazyVerticalGrid(GridCells.Fixed(layout.toIntOrNull()?.coerceIn(2,4)?:1),Modifier.weight(1f),contentPadding=PaddingValues(bottom=bottom),
                horizontalArrangement=Arrangement.spacedBy(10.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
                item(span={GridItemSpan(maxLineSpan)}) {
                    Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                        Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
                            BrowseFilterPill(type,listOf("All titles","Movies","Series"),Modifier.weight(1f)){type=it}
                            BrowseFilterPill(genre,listOf("All genres")+(tab?.items?:all).flatMap{it.genres}.distinct().sorted(),
                                Modifier.weight(1f),if(genre=="All genres")"Genre" else genre){genre=it}
                            TextButton(onClick={shuffle++}){Text("Shuffle")}
                        }
                        if(titles.isEmpty()) Text(if(state.isLoading||tab?.isLoading==true)"Loading…" else tab?.error?:"No matches in loaded titles")
                    }
                }
                items(titles.size,key={titles[it].stableKey()}){i->
                    val t=titles[i]
                    TitleTile(t.name,t.poster?:t.rawPosterUrl,t.releaseInfo.orEmpty(),layout=="List",false,{open(t)},{open(t)},t.description)
                }
                if(state.selectedTabCanLoadMore || state.selectedTabIsLoadingMore)item(span={GridItemSpan(maxLineSpan)}){
                    if(state.selectedTabIsLoadingMore)LinearProgressIndicator()
                    else {
                        if(query.isBlank()&&filter=="All"&&type=="All titles"&&titles.isNotEmpty())LaunchedEffect(tab?.nextSkip,titles.size){FolderDetailRepository.loadMoreSelectedTab()}
                        TextButton(onClick={FolderDetailRepository.loadMoreSelectedTab()}){Text("Load more titles")}
                    }
                }
            }
        }
    }
    if(controls) FolderSheet("Collection options",{controls=false}){
        Text("Layout",style=MaterialTheme.typography.titleSmall)
        Segments(listOf("List","2","3","4"),layout){storedLayout=it;controls=false}
        FolderChoice(order,listOf("Source order","Title A–Z","Oldest first","Newest first","Highest rated")){order=it;shuffle=0}
        FolderChoice(filter,listOf("All","Watched","Unwatched")){filter=it}
        FolderSearch(query,"Search in this collection"){query=it}
        if(state.tabs.size>1) state.tabs.forEachIndexed{i,t->
            TextButton(onClick={FolderDetailRepository.selectTab(i);controls=false}){Text(t.label + if(i==state.selectedTabIndex) " ✓" else "")}
        }
        Text("${all.size} titles · ${watched.size} watched")
        if(all.isNotEmpty()) LinearProgressIndicator(progress={watched.size.toFloat()/all.size},modifier=Modifier.fillMaxWidth())
        TextButton(onClick={saved=if(saved=="yes")"no" else "yes"}){Text(if(saved=="yes")"Remove saved collection" else "Save collection")}
        TextButton(onClick={controls=false;editing=true}){Text("Edit cover")}
        if (cover.isNotBlank()) StackedCover(folder.title,cover,"",MaterialTheme.colorScheme.surfaceVariant,false)
        TextButton(onClick={controls=false;classic()}){Text("Classic collection view")}
    }
    if(editing)FolderSheet("Edit cover",{editing=false}){
        TextButton(onClick={cover="";editing=false}){Text("Original artwork")}
        TextButton(onClick=picker){Text("Upload your image")}
        all.mapNotNull{it.banner?:it.poster}.distinct().take(24).chunked(2).forEach{row->
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                row.forEach{url-> Box(Modifier.weight(1f).clickable{cover=url;editing=false}){
                    StackedCover(folder.title,url,"",Color.Gray,false)
                }}
            }
        }
    }
}
