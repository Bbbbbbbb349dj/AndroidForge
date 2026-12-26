package com.nuvio.app.features.home.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nuvio.app.features.collection.Collection
import com.nuvio.app.features.collection.CollectionFolder
import com.nuvio.app.features.library.*
import com.nuvio.app.features.profiles.ProfileRepository

private val orders = listOf("Featured","Name A–Z","Name Z–A","Most titles","Most watched")
private fun CollectionFolder.sourcesShown()=resolvedSources.map { it.addonId ?: it.provider }.distinct()

@Composable
fun HomeCollectionRowSection(
    collection: Collection,
    modifier: Modifier = Modifier,
    sectionPadding: Dp? = null,
    animateGifs: Boolean = true,
    onFolderClick: ((collectionId: String, folderId: String) -> Unit)? = null,
) {
    if(collection.folders.isEmpty())return
    val keyName="collections.${collection.id}"
    val profile=ProfileRepository.activeProfileId
    var layout by browseOption("$keyName.layout",if(collection.title.contains("universe",true))"2" else "Shelf")
    var size by browseOption("$keyName.size","Regular")
    var order by browseOption("$keyName.sort","Featured")
    var source by browseOption("$keyName.source","All sources")
    var savedOnly by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var settings by remember { mutableStateOf(false) }
    var browse by remember { mutableStateOf(false) }
    var revision by remember { mutableStateOf(0) }
    val sources=listOf("All sources")+collection.folders.flatMap { it.sourcesShown() }.distinct()
    fun field(f:CollectionFolder,name:String)=LibraryStorage.option("$profile.$keyName.${f.id}.$name")
    fun metric(f:CollectionFolder,name:String)=field(f,name)?.toIntOrNull()?:0
    val shown=remember(collection,query,source,order,savedOnly,revision,browse) {
        val a=collection.folders.distinctBy{it.id}.filter{f->
            (source=="All sources"||source !in sources||source in f.sourcesShown())&&
            (!savedOnly||field(f,"saved")=="yes")&&f.title.contains(query.trim(),true)
        }
        when(order){
            orders[1]->a.sortedBy{it.title.lowercase()}
            orders[2]->a.sortedByDescending{it.title.lowercase()}
            orders[3]->a.sortedByDescending{metric(it,"count")}
            orders[4]->a.sortedByDescending{metric(it,"watched")}
            else->a
        }
    }
    val tile:@Composable (CollectionFolder,Modifier)->Unit={folder,mod->
        val count=metric(folder,"count")
        val watched=metric(folder,"watched")
        val saved=field(folder,"saved")=="yes"
        val note=if(count>0)"$count loaded · $watched watched" else "${folder.resolvedSources.size} sources"
        Column(mod.clickable { browse=false;onFolderClick?.invoke(collection.id,folder.id) }) {
            StackedCover(folder.title,field(folder,"cover")?.takeIf{it.isNotBlank()} ?:
                (if(animateGifs&&folder.mobileFocusGifEnabled)folder.focusGifUrl else null) ?: folder.coverImageUrl ?: folder.heroBackdropUrl,
                if(count>0)"$count" else "",Color(0xff88b9ae)){
                if(saved)Icon(Icons.Rounded.Bookmark,"Saved",Modifier.align(Alignment.TopStart).padding(8.dp),tint=Color.White)
            }
            Row(verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.weight(1f).padding(top=6.dp)){
                    Text(folder.title,fontWeight=FontWeight.Bold,fontSize=15.sp,lineHeight=19.sp,color=MaterialTheme.colorScheme.onSurface)
                    Text(note,fontSize=11.sp,lineHeight=14.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                FolderIcon(if(saved)Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,"Save collection"){
                    LibraryStorage.putOption("$profile.$keyName.${folder.id}.saved",if(saved)"no" else "yes")
                    revision++
                }
            }
        }
    }
    val filters:@Composable ()->Unit={
        Row(verticalAlignment=Alignment.CenterVertically){
            Box(Modifier.weight(1f)){FolderChoice(if(source in sources)source else "All sources",sources){source=it}}
            FolderIcon(if(savedOnly)Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,"Saved collections"){savedOnly=!savedOnly}
            FolderIcon(Icons.Rounded.Search,"Find collections"){search=!search;if(!search)query=""}
            FolderIcon(Icons.Rounded.Tune,"Collection settings"){settings=true}
        }
        if(search)FolderSearch(query,"Find in ${collection.title}"){query=it}
    }
    val pad=sectionPadding?:17.dp
    Column(modifier.fillMaxWidth().padding(horizontal=pad)) {
        if(!browse) filters()
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text(if(savedOnly)"Saved collections" else collection.title,Modifier.weight(1f),fontWeight=FontWeight.Bold,fontSize=23.sp,
                color=MaterialTheme.colorScheme.onSurface)
            TextButton(onClick={browse=true}){Text("Browse ${shown.size}  →")}
        }
        if(shown.isEmpty()) Text("No matching folders",Modifier.padding(vertical=12.dp))
        else if(layout=="Shelf") BoxWithConstraints(Modifier.fillMaxWidth()) {
            val w=(maxWidth*when(size){"Compact"->.45f;"Large"->.84f;else->.57f}).coerceIn(135.dp,420.dp)
            LazyRow(horizontalArrangement=Arrangement.spacedBy(12.dp)){
                items(shown.size,key={shown[it].id}){tile(shown[it],Modifier.width(w))}
            }
        } else {
            val n=layout.toIntOrNull()?:2
            shown.take(n*3).chunked(n).forEach { row->
                Row(Modifier.padding(bottom=16.dp),horizontalArrangement=Arrangement.spacedBy(11.dp)){
                    row.forEach{tile(it,Modifier.weight(1f))}
                    repeat(n-row.size){Spacer(Modifier.weight(1f))}
                }
            }
        }
    }
    if(browse) Dialog({browse=false},properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background,contentColor=MaterialTheme.colorScheme.onBackground){
            Column(Modifier.safeDrawingPadding().padding(horizontal=16.dp)){
                TextButton(onClick={browse=false}){Text("‹  Home")}
                Text(collection.title,style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold)
                filters()
                var columns by browseOption("$keyName.directory","2")
                Row(Modifier.horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically){
                    Segments(listOf("1","2","3"),columns){columns=it}
                    FolderChoice(order,orders){order=it}
                }
                if(shown.isEmpty())Text("No matching folders")
                LazyVerticalGrid(GridCells.Fixed(columns.toInt()),Modifier.weight(1f),contentPadding=PaddingValues(vertical=14.dp),
                    horizontalArrangement=Arrangement.spacedBy(12.dp),verticalArrangement=Arrangement.spacedBy(15.dp)){
                    items(shown.size,key={shown[it].id}){tile(shown[it],Modifier.fillMaxWidth())}
                }
            }
        }
    }
    if(settings)FolderSheet("${collection.title} layout",{settings=false}){
        Text("Folder layout")
        Segments(listOf("Shelf","1","2","3"),layout){layout=it}
        if(layout=="Shelf"){
            Text("Cover size")
            Segments(listOf("Compact","Regular","Large"),size){size=it}
        }
        Text("Order")
        orders.forEach { value-> TextButton(onClick={order=value}){Text((if(order==value)"✓  " else "")+value)} }
    }
}
