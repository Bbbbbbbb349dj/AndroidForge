@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
package com.nuvio.app.features.library

import androidx.compose.ui.text.style.TextOverflow

import com.nuvio.app.core.ui.titleLineLimit

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.features.profiles.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

private fun NuvioProfile.identity() = id.ifBlank { "slot-$profileIndex-${createdAt.ifBlank { name }}" }
private fun grantKey(p: NuvioProfile, kind: String) = "share.${p.userId}.${p.identity()}.$kind"
internal fun clearSpaceGrants(profile: NuvioProfile) {
    for (kind in listOf("library", "CloudStream")) {
        LibraryStorage.putOption(grantKey(profile,kind),"")
        ProfileRepository.state.value.profiles.filter { it.userId == profile.userId }.forEach {
            val key = grantKey(it,kind)
            if (LibraryStorage.option(key) == profile.identity()) LibraryStorage.putOption(key,"")
        }
    }
}

internal fun spaceOwner(target: Int, kind: String): NuvioProfile? {
    val profiles = ProfileRepository.state.value.profiles
    val to = profiles.firstOrNull { it.profileIndex == target } ?: return null
    val owner = LibraryStorage.option(grantKey(to, kind)) ?: return null
    return profiles.firstOrNull { it.userId == to.userId && it.identity() == owner && it.profileIndex != target }
}

@Composable internal fun SpaceSettings() {
    val state by ProfileRepository.state.collectAsState()
    val me = state.profiles.firstOrNull { it.profileIndex == ProfileRepository.activeProfileId }
    if (me == null || state.profiles.size < 2) {
        Text("Create a second profile to share on this device.")
        return
    }
    Text("Share from ${me.name}", style = MaterialTheme.typography.titleLarge)
    Text("Linked profiles can edit the same library or manage the same extensions. Their private lists return when sharing is turned off. Switch profiles to apply.")
    for (kind in listOf("library","CloudStream")) {
        val owner = spaceOwner(me.profileIndex, kind)
        if (owner != null) Text("$kind shared by ${owner.name}")
    }
    state.profiles.filter { it.profileIndex != me.profileIndex && it.userId == me.userId }.forEach { to ->
        Text(to.name, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp))
        listOf("library", "CloudStream").forEach { kind ->
            val k = grantKey(to, kind)
            var grant by remember(k) { mutableStateOf(LibraryStorage.option(k).orEmpty()) }
            val enabled = grant == me.identity()
            val available = spaceOwner(to.profileIndex, kind) == null && spaceOwner(me.profileIndex, kind) == null &&
                state.profiles.none { spaceOwner(it.profileIndex,kind)?.profileIndex == to.profileIndex }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (kind == "library") "Library & folders" else "CloudStream extensions", Modifier.weight(1f))
                Switch(enabled, { on ->
                    grant = if (on) me.identity() else ""
                    LibraryStorage.putOption(k, grant)
                }, enabled = enabled || available)
            }
        }
    }
}

@Composable internal fun FolderIcon(icon: ImageVector, label: String, click: () -> Unit) {
    IconButton(onClick = click, modifier = Modifier.size(43.dp)) { Icon(icon, label, Modifier.size(22.dp)) }
}

@Composable internal fun FolderSheet(title: String, close: () -> Unit, body: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = close, containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 1f),
        contentColor = MaterialTheme.colorScheme.onSurface, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                TextButton(onClick = close) { Text("Done") }
            }
            body()
        }
    }
}

@Composable internal fun Segments(options: List<String>, selected: String, change: (String) -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .6f)).padding(4.dp)) {
        options.forEach { option ->
            val active = selected == option
            Box(Modifier.clip(RoundedCornerShape(11.dp)).background(if (active) MaterialTheme.colorScheme.primary else Color.Transparent)
                .clickable { change(option) }.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(option, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable internal fun FolderChoice(value: String, options: List<String>, choose: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }) {
            Text(value, color = MaterialTheme.colorScheme.onSurface)
            Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(19.dp))
        }
        DropdownMenu(expanded, { expanded = false }) {
            options.forEach { name ->
                DropdownMenuItem(text = { Text(name) }, onClick = { choose(name); expanded = false })
            }
        }
    }
}

@Composable internal fun FolderSearch(query: String, hint: String, change: (String) -> Unit) {
    OutlinedTextField(query, change, Modifier.fillMaxWidth(), placeholder = { Text(hint) }, singleLine = true,
        leadingIcon = { Icon(Icons.Rounded.Search, null) }, shape = RoundedCornerShape(16.dp),
        trailingIcon = { if (query.isNotEmpty()) FolderIcon(Icons.Rounded.Close, "Clear") { change("") } })
}

@Composable internal fun StackedCover(title: String, url: String?, count: String, tint: Color,
    stacked: Boolean = true, badge: @Composable BoxScope.() -> Unit = {}) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        if (stacked) {
            Box(Modifier.fillMaxWidth(.82f).height(27.dp).background(tint.copy(alpha = .47f), RoundedCornerShape(11.dp)))
            Box(Modifier.padding(top = 6.dp).fillMaxWidth(.92f).height(27.dp).background(lerp(tint,Color(0xff20282c),.72f), RoundedCornerShape(11.dp)))
        }
        Box(Modifier.padding(top = if (stacked) 12.dp else 0.dp).fillMaxWidth().aspectRatio(16f/9f)
            .clip(RoundedCornerShape(14.dp)).background(Brush.linearGradient(listOf(lerp(tint,Color.Black,.32f),Color(0xff182023))))
            .border(1.dp, Color.White.copy(alpha=.12f), RoundedCornerShape(14.dp))) {
            if (!url.isNullOrBlank()) AsyncImage(model = url, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Icon(Icons.Rounded.Folder, title, Modifier.size(48.dp).align(Alignment.Center), tint = Color.White.copy(alpha=.65f))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent,Color.Transparent,Color.Black.copy(alpha=.52f)))))
            if (count.isNotBlank()) Row(Modifier.align(Alignment.BottomEnd).padding(8.dp).background(Color(0xd9111619),RoundedCornerShape(9.dp))
                .padding(horizontal=8.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically) {
                Icon(Icons.Rounded.List, null, Modifier.size(15.dp), tint=Color.White)
                Text(" $count",color=Color.White,fontSize=12.sp)
            }
            badge()
        }
    }
}

@Composable internal fun TitleTile(name:String, image:String?, detail:String, list:Boolean, selected:Boolean,
    click:()->Unit, hold:()->Unit) {
    val content: @Composable ()->Unit = {
        Box((if(list) Modifier.width(65.dp) else Modifier.fillMaxWidth()).aspectRatio(2f/3f)
            .clip(RoundedCornerShape(11.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
            AsyncImage(image, name, Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
            if(selected) Icon(Icons.Rounded.Check, "Selected",Modifier.align(Alignment.TopEnd).padding(5.dp)
                .background(Color(0xffbce6c9),RoundedCornerShape(50)).padding(4.dp),tint=Color(0xff112b21))
        }
    }
    val label: @Composable ()->Unit = {
        Column {
            Text(name,fontWeight=FontWeight.SemiBold, fontSize=if(list) 16.sp else 13.sp, lineHeight=18.sp,maxLines=titleLineLimit(),overflow=TextOverflow.Ellipsis)
            if(detail.isNotBlank()) Text(detail,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    val target = Modifier.fillMaxWidth().combinedClickable(onClick=click,onLongClick=hold)
    if(list) Row(target,verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)){content();label()}
    else Column(target,verticalArrangement=Arrangement.spacedBy(6.dp)){content();label()}
}

@Serializable private data class Shelf(val id:String,val name:String,val cover:String?=null,val ids:Set<String> = emptySet(),val color:Int=0)
private fun LibraryItem.ref() = libraryItemKey(id,type)
private val hues = listOf(0xff73bea5,0xffc49a67,0xff889fe1,0xffad8ec0,0xffcb767a,0xff90b968).map { Color(it) }
private val orders = listOf("Recently added","Oldest added","Title A–Z","Title Z–A","Release year ↓","Release year ↑","Highest rated","Watch progress")

@Composable
internal fun LibrarySpace(items:List<LibraryItem>,classic:()->Unit,open:((LibraryItem)->Unit)?,
    edit:((LibraryItem,LibrarySection)->Unit)?,downloads:(()->Unit)?,modifier:Modifier) {
    val profiles by ProfileRepository.state.collectAsState()
    val active = ProfileRepository.activeProfileId
    val owner = spaceOwner(active,"library") ?: profiles.profiles.firstOrNull { it.profileIndex == active }
    val root = "shelves.${owner?.userId}.${owner?.identity() ?: active}"
    val scheme = MaterialTheme.colorScheme
    val palette = darkColorScheme(background=Color.Black,onBackground=Color.White,
        surface=Color(0xff161616),onSurface=Color.White,surfaceVariant=Color(0xff242424),
        onSurfaceVariant=Color.White,primary=Color(0xff444444),onPrimary=Color.White,
        secondaryContainer=Color(0xff303030),onSecondaryContainer=Color.White,
        surfaceContainer=Color(0xff161616),surfaceContainerHigh=Color(0xff202020))
    MaterialTheme(colorScheme=palette) {
        Surface(modifier.fillMaxSize(),color=palette.background,contentColor=palette.onBackground) {
            key(root,active) { ShelfBrowser(root,items.distinctBy { it.ref() },classic,open,edit,downloads) }
        }
    }
}

@Composable private fun ShelfBrowser(root:String,items:List<LibraryItem>,classic:()->Unit,open:((LibraryItem)->Unit)?,
    edit:((LibraryItem,LibrarySection)->Unit)?,downloads:(()->Unit)?) {
    val playback by com.nuvio.app.features.watchprogress.WatchProgressRepository.uiState.collectAsState()
    val fractions = remember(playback.entries) {
        playback.entries.sortedBy { it.lastUpdatedEpochMs }.associate {
            libraryItemKey(it.parentMetaId,it.parentMetaType) to it.progressFraction
        }
    }
    val defaults=LocalLibraryCategory.entries.mapIndexed { index,c -> Shelf(c.key,c.label,color=index % hues.size) }
    var shelves by remember(root) { mutableStateOf(runCatching {
        Json.decodeFromString<List<Shelf>>(LibraryStorage.option(root).orEmpty())
    }.getOrDefault(defaults)) }
    fun save(next:List<Shelf>) {
        LibraryStorage.putOption(root,Json.encodeToString(next))
        shelves=next
    }
    fun update(s:Shelf) = save(shelves.map { if(it.id==s.id) s else it })
    fun members(s:Shelf) = items.filter { if(s.id.startsWith("custom.")) it.ref() in s.ids else s.id in it.effectiveLocalCategoryKeys() }
    fun artwork(s:Shelf,titles:List<LibraryItem>)=s.cover ?: titles.firstNotNullOfOrNull { it.banner ?: it.landscapePoster } ?: titles.firstNotNullOfOrNull { it.poster }
    var current by rememberSaveable { mutableStateOf("") }
    var menu by remember { mutableStateOf("") }
    var target by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var hue by remember { mutableStateOf(0) }
    var search by rememberSaveable { mutableStateOf(false) }
    var q by rememberSaveable { mutableStateOf("") }
    var layout by browseOption("library.folderLayout","One")
    var sort by browseOption("library.folderOrder","Status order")
    var selected by remember(current) { mutableStateOf(setOf<String>()) }
    var selecting by remember(current) { mutableStateOf(false) }
    val sheetFolder=shelves.firstOrNull { it.id==target }
    val folder=shelves.firstOrNull { it.id==current }
    val chooseImage=rememberProfileImagePicker({ path -> sheetFolder?.let { update(it.copy(cover=path)) }; menu="" },{ menu="Image unavailable" })
    fun dismiss(){ menu="" }
    fun change(to:Shelf?,from:Shelf?,keys:Set<String>) {
        val next = shelves.map { s ->
            if(!s.id.startsWith("custom.")) s else when(s.id) {
                to?.id -> s.copy(ids=s.ids+keys)
                from?.id -> s.copy(ids=s.ids-keys)
                else -> s
            }
        }
        save(next)
        items.filter { it.ref() in keys }.forEach { item ->
            val before=item.effectiveLocalCategoryKeys()
            var after=before
            if(from!=null && !from.id.startsWith("custom.")) after=after-from.id
            val c=LocalLibraryCategory.fromKey(to?.id)
            if(c!=null) after=(if(c.isWatchStatus) after-LocalLibraryCategory.watchStatusKeys else after)+c.key
            if(after.isEmpty() && (to!=null || next.any { item.ref() in it.ids })) after=setOf(LocalLibraryCategory.PLAN_TO_WATCH.key)
            if(after!=before) {
                if(after.isEmpty()) LibraryRepository.removeFolderTitle(item)
                else LibraryRepository.save(item.copy(listKeys=after))
            }
        }
        selecting=false;selected=emptySet();dismiss()
    }
    fun exit(){ if(selecting){selecting=false;selected=emptySet()}else current="" }
    PlatformBackHandler(enabled=folder!=null && menu.isBlank(),onBack=::exit)
    val bottom=nuvioSafeBottomPadding(34.dp)
    val muted=MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal=17.dp)) {
        if(folder==null) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text("nuvio",Modifier.weight(1f),fontSize=23.sp,fontWeight=FontWeight.Black,letterSpacing=(-1).sp)
                FolderIcon(Icons.Rounded.Search,"Find a folder or title"){search=!search;if(!search)q=""}
                FolderIcon(Icons.Rounded.Settings,"Library settings"){menu="Library settings"}
            }
            val grouped=remember(items,shelves){shelves.associateWith { members(it) }}
            val shown=grouped.keys.filter { s->s.name.contains(q,true)||grouped.getValue(s).any {it.name.contains(q,true)} }.let { list->
                when(sort){
                    "Name A–Z"->list.sortedBy{it.name.lowercase()}
                    "Name Z–A"->list.sortedByDescending{it.name.lowercase()}
                    "Most titles"->list.sortedByDescending{grouped.getValue(it).size}
                    "Recently updated"->list.sortedByDescending{grouped.getValue(it).maxOfOrNull{t->t.savedAtEpochMs}?:0L}
                    else->list
                }
            }
            val state=rememberLazyGridState()
            LazyVerticalGrid(GridCells.Fixed(if(layout=="One")1 else 2),state=state,modifier=Modifier.weight(1f),
                horizontalArrangement=Arrangement.spacedBy(12.dp),verticalArrangement=Arrangement.spacedBy(21.dp),
                contentPadding=PaddingValues(top=10.dp,bottom=bottom)) {
                item(span={GridItemSpan(maxLineSpan)}) {
                    Column(verticalArrangement=Arrangement.spacedBy(14.dp)) {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Library",fontSize=34.sp,fontWeight=FontWeight.Bold,letterSpacing=(-1).sp)
                                Text("${shelves.size} folders · ${items.size} titles",color=muted,fontSize=13.sp)
                            }
                            Button(onClick={name="";hue=0;menu="New folder"}) {Text("+  New folder")}
                        }
                        if(search)FolderSearch(q,"Find a folder or title"){q=it}
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.SpaceBetween,
                            verticalAlignment=Alignment.CenterVertically) {
                            FolderChoice(if(layout=="One") "One column" else "Two columns",listOf("One column","Two columns")){layout=if(it=="One column")"One" else "Two"}
                            FolderChoice(sort,listOf("Status order","Name A–Z","Name Z–A","Most titles","Recently updated")){sort=it}
                        }
                    }
                }
                if(shown.isEmpty())item(span={GridItemSpan(maxLineSpan)}){Text("No folders found")}
                items(shown.size,key={shown[it].id}) { i ->
                    val s=shown[i];val titles=grouped.getValue(s)
                    Column(Modifier.clickable {current=s.id;target=s.id}) {
                        StackedCover(s.name,artwork(s,titles),titles.size.toString(),Color(0xff242424),stacked=false)
                        Row(Modifier.padding(top=7.dp),verticalAlignment=Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)){
                                Text(s.name,fontWeight=FontWeight.Bold,fontSize=if(layout=="One")20.sp else 16.sp)
                                Text("${titles.size} titles",fontSize=13.sp,color=muted)
                            }
                            FolderIcon(Icons.Rounded.MoreVert,"Folder options"){target=s.id;menu="Folder options"}
                        }
                    }
                }
            }
        } else key(folder.id) {
            val titles=members(folder)
            var query by rememberSaveable {mutableStateOf("")}
            var type by rememberSaveable {mutableStateOf("All titles")}
            var genre by rememberSaveable {mutableStateOf("All genres")}
            var order by browseOption("order.${folder.id}",orders.first())
            var storedView by browseOption("view.${folder.id}","List")
            val view = if (storedView in listOf("List","2","3","4")) storedView else "4"
            var controls by remember { mutableStateOf(false) }
            var shuffle by remember { mutableStateOf(0) }
            val visible=remember(titles,query,type,genre,order,shuffle,fractions) {
                val rows=titles.filter { it.name.contains(query,true) && (genre=="All genres"||genre in it.genres) &&
                    when(type){"Movies"->it.type=="movie";"Series"->it.type=="series";"Anime"->it.mediaCategory=="anime"||it.type=="anime"||it.genres.any{g->g.equals("Anime",true)};else->true} }
                if(shuffle!=0)rows.shuffled(kotlin.random.Random(shuffle)) else when(order){
                    orders[1]->rows.sortedBy{it.savedAtEpochMs}
                    orders[2]->rows.sortedBy{it.name.lowercase()}
                    orders[3]->rows.sortedByDescending{it.name.lowercase()}
                    orders[4]->rows.sortedByDescending{it.releaseInfo}
                    orders[5]->rows.sortedBy{it.releaseInfo}
                    orders[6]->rows.sortedByDescending{it.imdbRating?.toDoubleOrNull()}
                    orders[7]->rows.sortedByDescending{fractions[it.ref()]?:0f}
                    else->rows.sortedByDescending{it.savedAtEpochMs}
                }
            }
            LaunchedEffect(visible) { selected = selected.intersect(visible.map { it.ref() }.toSet()) }
            Row(verticalAlignment=Alignment.CenterVertically) {
                TextButton(onClick=::exit){Text("‹  Library")}
                Spacer(Modifier.weight(1f))
                FolderIcon(Icons.Rounded.MoreVert,"Folder options"){menu="Folder options"}
            }
            LazyVerticalGrid(GridCells.Fixed(view.toIntOrNull()?.coerceIn(2,4)?:1), Modifier.weight(1f),
                contentPadding=PaddingValues(bottom=if(selecting) 8.dp else bottom),
                horizontalArrangement=Arrangement.spacedBy(10.dp), verticalArrangement=Arrangement.spacedBy(14.dp)){
                item(span={GridItemSpan(maxLineSpan)}) {
                    Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
                        Text(folder.name, fontSize=26.sp, fontWeight=FontWeight.Bold, maxLines=titleLineLimit(), overflow=TextOverflow.Ellipsis)
                        Row(Modifier.horizontalScroll(rememberScrollState())){
                            FolderChoice(type,listOf("All titles","Movies","Series","Anime")){type=it}
                            FolderChoice(genre,listOf("All genres")+titles.flatMap{it.genres}.distinct().sorted()){genre=it}
                        }
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            FolderChoice(order,orders){order=it;shuffle=0}
                            Box {
                                FolderIcon(Icons.Rounded.MoreVert,"View and selection options"){controls=true}
                                DropdownMenu(controls,{controls=false}) {
                                    listOf("List","2","3","4").forEach { choice ->
                                        DropdownMenuItem(text={Text(if(choice=="List") "List" else "$choice columns" + if(view==choice) " ✓" else "")},onClick={storedView=choice;controls=false})
                                    }
                                    DropdownMenuItem(text={Text("Shuffle")},onClick={shuffle++;controls=false})
                                    DropdownMenuItem(text={Text(if(selecting) "Done selecting" else "Select")},onClick={selecting=!selecting;selected=emptySet();controls=false})
                                    DropdownMenuItem(text={Text("Add titles")},onClick={selected=emptySet();menu="Add titles";controls=false})
                                }
                            }
                        }
                        Text("${visible.size} titles",color=muted,fontSize=13.sp)
                    }
                }
                items(visible.size,key={visible[it].ref()}) { i ->
                    val t=visible[i]
                    TitleTile(t.name,t.poster?:t.rawPosterUrl,listOfNotNull(t.type,t.releaseInfo).joinToString(" · "),view=="List",t.ref() in selected,{
                        if(!selecting)open?.invoke(t)
                        else selected=if(t.ref() in selected)selected-t.ref() else selected+t.ref()
                    },{edit?.invoke(t,LibrarySection(folder.id,folder.name,titles))})
                }
            }
            if(selecting) Row(Modifier.padding(bottom=bottom).horizontalScroll(rememberScrollState())) {
                TextButton(onClick={selected=visible.map{it.ref()}.toSet()}) {Text("All · ${selected.size}")}
                listOf("Add to","Move","Remove").forEach {op->TextButton(onClick={menu=op},enabled=selected.isNotEmpty()){Text(op)}}
            }
        }
    }
    if(menu.isNotEmpty()) FolderSheet(menu,::dismiss) {
        val s=sheetFolder
        when(menu) {
            "Library settings"->{
                SpaceSettings()
                HorizontalDivider()
                if(downloads!=null)TextButton(onClick={dismiss();downloads()}){Text("Downloads")}
                TextButton(onClick=classic){Text("Classic library · Cloud, servers & calendar")}
            }
            "New folder","Rename folder"->{
                OutlinedTextField(name,{name=it},label={Text("Folder name")},singleLine=true)
                Row { hues.forEachIndexed {i,c-> Box(Modifier.padding(4.dp).size(34.dp).clip(RoundedCornerShape(50))
                    .background(c).clickable{hue=i}.border(if(hue==i)3.dp else 0.dp,if(hue==i)MaterialTheme.colorScheme.onSurface else Color.Transparent,RoundedCornerShape(50))) } }
                Button(onClick={
                    if(menu=="New folder")save(shelves+Shelf("custom.${LibraryClock.nowEpochMs()}",name.trim(),color=hue))
                    else if(s!=null)update(s.copy(name=name.trim(),color=hue))
                    dismiss()
                },enabled=name.isNotBlank()){Text("Save")}
            }
            "Folder options"->if(s!=null){
                val i=shelves.indexOf(s)
                TextButton(onClick={menu="Edit cover"}){Text("Edit cover")}
                TextButton(onClick={name=s.name;hue=s.color;menu="Rename folder"}){Text("Rename folder")}
                TextButton(onClick={selected=emptySet();menu="Add titles"}){Text("Add titles")}
                listOf(-1,1).forEach { d->if(i+d in shelves.indices)TextButton(onClick={
                    save(shelves.toMutableList().apply {removeAt(i);add(i+d,s)});dismiss()
                }){Text(if(d<0)"Move up" else "Move down")} }
                if(s.id.startsWith("custom."))TextButton(onClick={menu="Delete folder"}){Text("Delete folder")}
            }
            "Delete folder"->if(s!=null){
                Text("Delete ${s.name}? Titles stay in your library.")
                Button(onClick={save(shelves-s);current="";dismiss()}){Text("Delete folder")}
            }
            "Edit cover"->if(s!=null){
                TextButton(onClick={update(s.copy(cover=null));dismiss()}){Text("Automatic cover")}
                TextButton(onClick=chooseImage){Text("Upload your image")}
                members(s).mapNotNull{it.banner?:it.landscapePoster?:it.poster}.distinct().chunked(2).forEach{row->
                    Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){row.forEach{url->
                        AsyncImage(url,"Use cover",Modifier.weight(1f).aspectRatio(16f/9f).clip(RoundedCornerShape(12.dp))
                            .clickable{update(s.copy(cover=url));dismiss()}, contentScale=ContentScale.Crop)
                    }}
                }
            }
            "Add titles"->if(s!=null){
                var filter by remember{mutableStateOf("")}
                FolderSearch(filter,"Search library"){filter=it}
                Button(onClick={change(s,null,selected)},enabled=selected.isNotEmpty()){Text("Add selected (${selected.size})")}
                val excluded=members(s).map{it.ref()}.toSet()
                val choices=items.filter{it.ref() !in excluded && it.name.contains(filter,true)}
                if(choices.isEmpty())Text("No other saved titles. Save a title from Search first.")
                LazyColumn(Modifier.heightIn(max=360.dp)){
                    items(choices.size){i->val t=choices[i];val k=t.ref()
                        TextButton(onClick={selected=if(k in selected)selected-k else selected+k}){Text((if(k in selected)"✓  " else "")+t.name)}
                    }
                }
            }
            "Move","Add to"->shelves.filter{it.id!=current}.forEach{dest->
                TextButton(onClick={change(dest,if(menu=="Move")folder else null,selected)}){Text(dest.name)}
            }
            "Remove"->{
                Text("Remove ${selected.size} titles from ${folder?.name}? Removing their last category also removes them from your library.")
                Button(onClick={change(null,folder,selected)}){Text("Remove")}
            }
        }
    }
}
