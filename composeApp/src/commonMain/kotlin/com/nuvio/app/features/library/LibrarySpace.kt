@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
package com.nuvio.app.features.library

import androidx.compose.animation.core.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import kotlinx.coroutines.sync.withPermit
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle

import com.nuvio.app.core.ui.titleLineLimit

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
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
    IconButton(onClick = click, modifier = Modifier.size(48.dp)) { Icon(icon, label, Modifier.size(22.dp)) }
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

/** Dedicated display picker: previews the actual list and grid geometry, never a generic overflow. */
@Composable internal fun BrowseLayoutChoices(selected: String, choose: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("List", "2", "3", "4").forEach { option ->
            val active = option == selected
            val ink = MaterialTheme.colorScheme.onSurface.copy(alpha = if (active) 1f else .6f)
            val shape = RoundedCornerShape(12.dp)
            Column(
                Modifier.weight(1f).clip(shape)
                    .background(if (active) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface)
                    .border(if (active) 2.dp else 1.dp, if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline, shape)
                    .selectable(selected = active, role = Role.RadioButton, onClick = { choose(option) })
                    .padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.fillMaxWidth().height(52.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (option == "List") repeat(3) {
                        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.width(10.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(ink))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Box(Modifier.fillMaxWidth().height(2.dp).background(ink))
                                Box(Modifier.fillMaxWidth(.65f).height(2.dp).background(ink.copy(alpha = .5f)))
                            }
                        }
                    } else repeat(2) {
                        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            repeat(option.toInt()) {
                                Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(ink))
                            }
                        }
                    }
                }
                Text(if (option == "List") "List" else "$option columns", fontSize = 12.sp, textAlign = TextAlign.Center,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal, maxLines = 2)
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
        DropdownMenu(expanded, { expanded = false }, modifier = Modifier.heightIn(max = 288.dp)) {
            options.forEach { name ->
                DropdownMenuItem(text = { Text(name) }, onClick = { choose(name); expanded = false })
            }
        }
    }
}

@Composable private fun FilterOptions(title: String?, selected: String, options: List<String>, choose: (String) -> Unit) {
    if (title != null) Text(title, style = MaterialTheme.typography.titleMedium)
    options.forEach { option ->
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .selectable(option == selected, role = Role.RadioButton, onClick = { choose(option) })
            .padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(option, Modifier.weight(1f), color = Color.White)
            if (option == selected) Icon(Icons.Rounded.Check, null)
        }
    }
}

@Composable internal fun BrowseViewButton(view: String, change: (String) -> Unit) {
    val next = when(view) { "3" -> "4"; "4" -> "List"; "List" -> "2"; else -> "3" }
    FolderIcon(if (next == "List") Icons.Rounded.List else Icons.Rounded.GridView,
        if (next == "List") "Switch to list" else "Switch to $next columns") { change(next) }
}

private val synopsisGate = kotlinx.coroutines.sync.Semaphore(3)

@Composable internal fun browseSynopsis(type: String, id: String, saved: String?): String? {
    if (!saved.isNullOrBlank()) return saved
    return key(type, id) {
        produceState<String?>(null, type, id) {
            val repository = com.nuvio.app.features.details.MetaDetailsRepository
            value = repository.peek(type, id)?.description
            if (value.isNullOrBlank()) {
                kotlinx.coroutines.delay(180)
                synopsisGate.withPermit {
                    try {
                        value = repository.fetch(type, id, useCache = false)?.description
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // Preserve the poster and year when the metadata provider is offline.
                    }
                }
            }
        }.value
    }
}

@Composable internal fun BrowseFilterPill(value: String, options: List<String>, modifier: Modifier = Modifier,
    placeholder: String = value, choose: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(28.dp))
            .clickable { expanded = true }.padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(placeholder, Modifier.weight(1f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurface)
            Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurface)
        }
        if (expanded) FolderSheet(if (options.firstOrNull() == "All genres") "Genre" else "Type", { expanded = false }) {
            FilterOptions(null, value, options) { choose(it); expanded = false }
        }
    }
}

@Composable internal fun FolderSearch(query: String, hint: String, modifier: Modifier = Modifier, change: (String) -> Unit) {
    TextField(
        value = query,
        onValueChange = change,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
        placeholder = { Text(hint, color = MaterialTheme.colorScheme.onSurfaceVariant) },
        singleLine = true,
        leadingIcon = { Icon(Icons.Rounded.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
        trailingIcon = { if (query.isNotEmpty()) FolderIcon(Icons.Rounded.Close, "Clear") { change("") } },
        shape = RoundedCornerShape(12.dp),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f),
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            focusedTextColor = MaterialTheme.colorScheme.onSurface,
            unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
        ),
    )
}

@Composable internal fun StackedCover(title: String, url: String?, count: String, tint: Color,
    stacked: Boolean = true, animateCover: Boolean = false, badge: @Composable BoxScope.() -> Unit = {}) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        val viewport=androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
        val shortCover=with(androidx.compose.ui.platform.LocalDensity.current) { viewport.height.toDp() * .42f }
        Box(Modifier.fillMaxWidth().then(if(viewport.width>viewport.height) Modifier.heightIn(max=shortCover) else Modifier).aspectRatio(16f/9f)
            .clip(RoundedCornerShape(10.dp)).background(if (url.isNullOrBlank()) tint else MaterialTheme.colorScheme.surfaceVariant)
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(10.dp))) {
            // Read the animation only in the render layer. Keep badges and icons still.
            val motion = if (animateCover) {
                rememberInfiniteTransition(label = "Cover").animateFloat(
                    initialValue = 0f, targetValue = 1f,
                    animationSpec = infiniteRepeatable(
                        tween<Float>(12000 + (title.hashCode() and 4095), easing = FastOutSlowInEasing),
                        RepeatMode.Reverse
                    ), label = "Drift"
                )
            } else null
            if (!url.isNullOrBlank()) {
                AsyncImage(model = url, contentDescription = title, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        val phase = motion?.value ?: 0f
                        val zoom = 1.02f + phase * .065f
                        scaleX = zoom
                        scaleY = zoom
                        translationX = (phase - 0.5f) * size.width * 0.025f
                    })
                // Subtle bottom scrim so the count badge stays crisp on bright artwork.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(0.45f)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.62f))
                            )
                        )
                )
            } else {
                Box(Modifier.fillMaxSize().graphicsLayer {
                    scaleX = 1.65f
                    scaleY = 1.65f
                    translationX = ((motion?.value ?: .5f) - .5f) * size.width * .58f
                }.background(Brush.linearGradient(listOf(
                    lerp(tint, Color.Black, .45f), tint, lerp(tint, Color.White, .26f),
                    tint, lerp(tint, Color.Black, .36f)
                ))))
                Icon(Icons.Rounded.Folder, title, Modifier.size(34.dp).align(Alignment.Center), tint = Color.White.copy(alpha = 0.92f))
            }

            if (count.isNotBlank()) Row(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .background(Color.Black.copy(alpha = 0.68f), RoundedCornerShape(6.dp))
                    .border(0.5.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 7.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(count, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
            badge()
        }
    }
}

@Composable internal fun TitleTile(name:String, image:String?, detail:String, list:Boolean, selected:Boolean,
    click:()->Unit, hold:()->Unit, synopsis:String? = null) {
    val content: @Composable ()->Unit = {
        Box((if(list) Modifier.width(76.dp) else Modifier.fillMaxWidth()).aspectRatio(2f/3f)
            .clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
            AsyncImage(image, name, Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
            if(selected) Icon(Icons.Rounded.Check, "Selected",Modifier.align(Alignment.TopEnd).padding(5.dp)
                .background(MaterialTheme.colorScheme.primary,RoundedCornerShape(50)).padding(4.dp),tint=MaterialTheme.colorScheme.onPrimary)
        }
    }
    val label: @Composable ()->Unit = {
        Column {
            Text(name,fontWeight=FontWeight.SemiBold, fontSize=if(list) 16.sp else 12.sp, lineHeight=18.sp,maxLines=titleLineLimit(),overflow=TextOverflow.Ellipsis)
            if(detail.isNotBlank()) Text(detail,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            if(list && !synopsis.isNullOrBlank()) Text(synopsis,Modifier.padding(top=5.dp),fontSize=13.sp,lineHeight=18.sp,maxLines=3,overflow=TextOverflow.Ellipsis,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    val target = Modifier.fillMaxWidth().combinedClickable(onClick=click,onLongClick=hold)
    if(list) Row(target.padding(vertical=8.dp),verticalAlignment=Alignment.Top,horizontalArrangement=Arrangement.spacedBy(14.dp)){content();label()}
    else Column(target,verticalArrangement=Arrangement.spacedBy(6.dp)){content();label()}
}

@Serializable private data class Shelf(val id:String,val name:String,val cover:String?=null,val ids:Set<String> = emptySet(),val color:Int=0)
private fun LibraryItem.ref() = libraryItemKey(id,type)
private val hues = listOf(0xff73bea5,0xffc49a67,0xff889fe1,0xffad8ec0,0xffcb767a,0xff90b968).map { Color(it) }
// Preserve the saved per-folder hue: dark enough for the white folder glyph.
private fun shelfCoverTint(index: Int): Color = lerp(Color(0xFF202126), hues.getOrElse(index) { hues.first() }, 0.46f)
private val orders = listOf("Recently added","Oldest added","Title A–Z","Title Z–A","Release year ↓","Release year ↑","Highest rated","Watch progress")

@Composable
internal fun LibrarySpace(items:List<LibraryItem>,classic:()->Unit,open:((LibraryItem)->Unit)?,
    edit:((LibraryItem,LibrarySection)->Unit)?,downloads:(()->Unit)?,modifier:Modifier,play:((LibraryItem,Int?,Int?)->Unit)?) {
    val profiles by ProfileRepository.state.collectAsState()
    val active = ProfileRepository.activeProfileId
    val owner = spaceOwner(active,"library") ?: profiles.profiles.firstOrNull { it.profileIndex == active }
    val root = "shelves.${owner?.userId}.${owner?.identity() ?: active}"
    val uniqueItems = remember(items) { items.distinctBy { it.ref() } }
    Surface(modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background,contentColor=MaterialTheme.colorScheme.onBackground) {
        key(root,active) { ShelfBrowser(root,uniqueItems,classic,open,edit,downloads,play) }
    }
}

@Composable private fun ShelfBrowser(root:String,items:List<LibraryItem>,classic:()->Unit,open:((LibraryItem)->Unit)?,
    edit:((LibraryItem,LibrarySection)->Unit)?,downloads:(()->Unit)?,play:((LibraryItem,Int?,Int?)->Unit)?) {
    val defaults = remember { LocalLibraryCategory.entries.mapIndexed { index,c -> Shelf(c.key,c.label,color=index % hues.size) } }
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
    var layout by browseOption("library.folderLayout","Two")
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
    Column(Modifier.fillMaxSize().padding(top=maxOf(WindowInsets.statusBars.asPaddingValues().calculateTopPadding(),
        com.nuvio.app.core.ui.platformPhysicalTopInset())).padding(horizontal=17.dp)) {
        if(folder==null) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text("Library", Modifier.weight(1f),fontSize=32.sp,fontWeight=FontWeight.Bold,letterSpacing=(-1).sp)
                MobileRoadmaps(items,open,play)
                FolderIcon(Icons.Rounded.Add,"New folder"){name="";hue=0;menu="New folder"}
                FolderIcon(Icons.Rounded.Settings,"Library settings"){menu="Library settings"}
            }
            val grouped=remember(items,shelves){shelves.associateWith { members(it) }}
            val shown=remember(grouped, q, sort) { grouped.keys.filter { s->s.name.contains(q,true)||grouped.getValue(s).any {it.name.contains(q,true)} }.let { list->
                when(sort){
                    "Name A–Z"->list.sortedBy{it.name.lowercase()}
                    "Name Z–A"->list.sortedByDescending{it.name.lowercase()}
                    "Most titles"->list.sortedByDescending{grouped.getValue(it).size}
                    "Recently updated"->list.sortedByDescending{grouped.getValue(it).maxOfOrNull{t->t.savedAtEpochMs}?:0L}
                    else->list
                }
            } }
            val state=rememberLazyGridState()
            LazyVerticalGrid(GridCells.Fixed(if(layout=="One")1 else 2),state=state,modifier=Modifier.weight(1f),
                horizontalArrangement=Arrangement.spacedBy(12.dp),verticalArrangement=Arrangement.spacedBy(21.dp),
                contentPadding=PaddingValues(top=10.dp,bottom=bottom)) {
                item(span={GridItemSpan(maxLineSpan)}) {
                    Column(verticalArrangement=Arrangement.spacedBy(14.dp)) {
                        Text("${shelves.size} folders · ${items.size} titles",color=muted,fontSize=13.sp)
                        if(search)FolderSearch(q,"Find a folder or title"){q=it}
                    }
                }
                if(shown.isEmpty())item(span={GridItemSpan(maxLineSpan)}){Text("No folders found")}
                items(shown.size,key={shown[it].id},contentType={"folder-cover"}) { i ->
                    val s=shown[i];val titles=grouped.getValue(s)
                    Column(Modifier.clickable {current=s.id;target=s.id}) {
                        StackedCover(s.name,artwork(s,titles),titles.size.toString(),shelfCoverTint(s.color),stacked=false, animateCover=true)
                        Row(Modifier.padding(top=7.dp),verticalAlignment=Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)){
                                Text(s.name,fontWeight=FontWeight.Bold,fontSize=if(layout=="One")20.sp else 16.sp)
                                Text("${titles.size} titles",fontSize=13.sp,color=muted)
                            }
                            FolderIcon(Icons.Rounded.Edit,"Edit folder"){target=s.id;menu="Edit folder"}
                        }
                    }
                }
            }
        } else key(folder.id) {
            val titles=remember(items,folder) { members(folder) }
            val genres=remember(titles) { listOf("All genres")+titles.flatMap{it.genres}.distinct().sorted() }
            val folderCover=remember(folder,titles) { artwork(folder,titles) }
            var query by rememberSaveable {mutableStateOf("")}
            var type by rememberSaveable {mutableStateOf("All titles")}
            var genre by rememberSaveable {mutableStateOf("All genres")}
            var order by browseOption("order.${folder.id}",orders.first())
            var storedView by rememberSaveable { mutableStateOf("3") }
            val view = if (storedView in listOf("List","2","3","4")) storedView else "3"

            var showManage by remember { mutableStateOf(false) }
            var showFilters by remember { mutableStateOf(false) }
            var shuffle by remember { mutableStateOf(0) }
            val fractions = if (order == orders[7] && shuffle == 0) {
                val playback by com.nuvio.app.features.watchprogress.WatchProgressRepository.uiState.collectAsStateWithLifecycle()
                remember(playback.entries) {
                    playback.entries.sortedBy { it.lastUpdatedEpochMs }.associate {
                        libraryItemKey(it.parentMetaId,it.parentMetaType) to it.progressFraction
                    }
                }
            } else emptyMap()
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
            LaunchedEffect(visible, selecting) { if (selecting) selected = selected.intersect(visible.map { it.ref() }.toSet()) }
            Row(verticalAlignment=Alignment.CenterVertically) {
                FolderIcon(Icons.AutoMirrored.Rounded.ArrowBack,"Back to library",::exit)
                Text(folder.name,Modifier.weight(1f),fontSize=24.sp,fontWeight=FontWeight.Bold,
                    maxLines=titleLineLimit(),overflow=TextOverflow.Ellipsis)
                FolderIcon(Icons.Rounded.Edit,"Manage folder"){target=folder.id;showManage=true}
            }
            LazyVerticalGrid(GridCells.Fixed(view.toIntOrNull()?.coerceIn(2,4)?:1), Modifier.weight(1f),
                contentPadding=PaddingValues(bottom=if(selecting) 8.dp else bottom),
                horizontalArrangement=Arrangement.spacedBy(10.dp), verticalArrangement=Arrangement.spacedBy(14.dp)){
                item(span={GridItemSpan(maxLineSpan)}) {
                    Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
                        StackedCover(folder.name,folderCover,"",shelfCoverTint(folder.color),stacked=false, animateCover=true)
                        Row(Modifier.fillMaxWidth().padding(vertical=8.dp), verticalAlignment=Alignment.CenterVertically,
                            horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                            FolderSearch(query,"Search titles",Modifier.weight(1f)){query=it}
                            FolderIcon(Icons.Rounded.Tune,"Filter titles"){showFilters=true}
                            FolderIcon(Icons.Rounded.Shuffle,"Shuffle titles"){shuffle=if(shuffle==Int.MAX_VALUE)1 else shuffle+1}
                        }
                        if (type!="All titles" || genre!="All genres") {
                            Text(listOf(type,genre).filter{it!="All titles"&&it!="All genres"}.joinToString(" · "),
                                Modifier.padding(bottom=8.dp),fontSize=13.sp)
                        }
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text("${visible.size} titles",Modifier.weight(1f),color=muted,fontSize=13.sp)
                            FolderChoice(order,orders){order=it;shuffle=0}
                            BrowseViewButton(view) { storedView=it }
                        }
                    }
                }
                items(visible.size,key={visible[it].ref()},contentType={view}) { i ->
                    val t=visible[i]
                    TitleTile(t.name,t.poster?:t.rawPosterUrl,t.releaseInfo.orEmpty(),view=="List",t.ref() in selected,{
                        if(!selecting)open?.invoke(t)
                        else selected=if(t.ref() in selected)selected-t.ref() else selected+t.ref()
                    },{edit?.invoke(t,LibrarySection(folder.id,folder.name,titles))},if(view=="List") browseSynopsis(t.type,t.id,t.description) else null)
                }
            }
            if(showFilters) FolderSheet("Filter titles",{showFilters=false}) {
                FilterOptions("Type", type, listOf("All titles","Movies","Series","Anime")) { type=it }
                FilterOptions("Genre", genre, genres) { genre=it }
                TextButton(onClick={type="All titles";genre="All genres";showFilters=false}){Text("Clear filters")}
            }
            if(showManage) FolderSheet("Manage folder",{showManage=false}) {
                TextButton(onClick={showManage=false;menu="Edit folder"}){Text("Edit folder details")}
                TextButton(onClick={selecting=!selecting;selected=emptySet();showManage=false}){Text(if(selecting) "Done selecting" else "Select titles")}
                TextButton(onClick={selected=emptySet();menu="Add titles";showManage=false}){Text("Add titles")}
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
                TextButton(onClick={search=!search;if(!search)q="";dismiss()}){Text(if(search) "Hide search" else "Find a folder or title")}
                FolderChoice(if(layout=="One") "One column" else "Two columns",listOf("One column","Two columns")){layout=if(it=="One column")"One" else "Two"}
                FolderChoice(sort,listOf("Status order","Name A–Z","Name Z–A","Most titles","Recently updated")){sort=it}
                HorizontalDivider()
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
            "Edit folder"->if(s!=null){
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
