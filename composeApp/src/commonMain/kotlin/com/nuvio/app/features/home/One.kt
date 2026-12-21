package com.nuvio.app.features.home

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.nuvio.app.features.library.*
import kotlinx.coroutines.launch
import kotlin.math.abs

@Composable
internal fun BoxScope.OneBadge(item: MetaPreview) {
    val state by LibraryRepository.uiState.collectAsStateWithLifecycle()
    if (state.sourceMode != LibrarySourceMode.LOCAL) return
    val tags = remember(state.items, item.id, item.type) {
        state.items.firstOrNull { it.id == item.id && it.type.equals(item.type,true) }?.localCategoriesInOrder().orEmpty()
    }
    if (tags.isEmpty()) return
    BoxWithConstraints(Modifier.align(Alignment.TopStart)) {
        val narrow = maxWidth < 108.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.35f
        Column(Modifier.padding(if(narrow) 3.dp else 5.dp).clip(RoundedCornerShape(8.dp))
            .background(Color(0xEC090A0D)).padding(horizontal=if(narrow) 4.dp else 7.dp,vertical=4.dp),
            verticalArrangement=Arrangement.spacedBy(2.dp)) {
        tags.forEach { tag ->
            val tint = when(tag) {
                LocalLibraryCategory.COMPLETED -> 0xFF99E7BB
                LocalLibraryCategory.PLAN_TO_WATCH -> 0xFFB5D8FF
                LocalLibraryCategory.ON_HOLD -> 0xFFFFDB92
                LocalLibraryCategory.DROPPED -> 0xFFFFABAD
                LocalLibraryCategory.FAVOURITES -> 0xFFFFB6D7
                LocalLibraryCategory.SUBSCRIBED -> 0xFFDFBEFF
                else -> 0xFFFFAD88
            }
            if(narrow) {
                val symbol = when(tag) {
                    LocalLibraryCategory.COMPLETED -> Icons.Rounded.Check
                    LocalLibraryCategory.PLAN_TO_WATCH -> Icons.Rounded.BookmarkBorder
                    LocalLibraryCategory.ON_HOLD -> Icons.Rounded.Pause
                    LocalLibraryCategory.DROPPED -> Icons.Rounded.Close
                    LocalLibraryCategory.FAVOURITES -> Icons.Rounded.Favorite
                    LocalLibraryCategory.SUBSCRIBED -> Icons.Rounded.Notifications
                    else -> Icons.Rounded.PlayArrow
                }
                Icon(symbol,tag.label,Modifier.size(14.dp),tint=Color(tint))
            } else Text(tag.label, color=Color(tint), fontWeight=FontWeight.Bold,fontSize=10.sp,lineHeight=13.sp)
        }
        }
    }
}

private fun MetaPreview.line(): String = listOfNotNull(
    imdbRating?.trim()?.toDoubleOrNull()?.takeIf { it > 0 && it <= 10 }?.let { "★ $it" },
    releaseInfo?.let { Regex("[12][0-9]{3}").find(it)?.value },
    genres.filter { it.isNotBlank() }.take(2).joinToString(" / ").ifBlank { type },
    runtime?.takeIf { it.isNotBlank() }
).filter { it.isNotBlank() }.joinToString("  ·  ")

@Composable
private fun OneFilter(label:String, selected:Boolean, choose:()->Unit) {
    val scheme=MaterialTheme.colorScheme
    FilterChip(selected=selected,onClick=choose,shape=CircleShape,
        colors=FilterChipDefaults.filterChipColors(
            containerColor=scheme.surfaceVariant,selectedContainerColor=scheme.primary,
            labelColor=scheme.onSurface,selectedLabelColor=scheme.onPrimary),
        border=null,
        label={Text(label,color=if(selected) scheme.onPrimary else scheme.onSurface,
            fontWeight=if(selected) FontWeight.Bold else FontWeight.Medium)})
}

@Composable
internal fun OneDeck(source: List<MetaPreview>, open: ((MetaPreview)->Unit)?, actions: ((MetaPreview)->Unit)?,
    art: (String?)->Unit, classic: ()->Unit, search: (() -> Unit)?, resumeFor: (MetaPreview)->(() -> Unit)? = { null }) {
    val all = remember(source) { source.distinctBy { it.stableKey() }.take(24) }
    if (all.isEmpty()) return
    var genre by rememberSaveable { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    val choices = remember(all) { all.flatMap { it.genres }.distinct().take(12) }
    val deck = remember(all,genre) { all.filter { genre in it.genres }.ifEmpty { all } }
    val scope = rememberCoroutineScope()
    val count = deck.size
    val midpoint = if (count==1) 0 else count * 500
    val pager = rememberPagerState(initialPage=midpoint) { if(count==1) 1 else count*1001 }
    val active = deck[pager.currentPage % count]
    val resume = resumeFor(active)
    LaunchedEffect(active.poster,active.banner) { art(active.poster ?: active.banner) }
    val accent = MaterialTheme.colorScheme.primary
    val ink = MaterialTheme.colorScheme.onBackground
    Column(Modifier.fillMaxWidth().statusBarsPadding().padding(vertical=14.dp),horizontalAlignment=Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().padding(start=20.dp,end=12.dp),verticalAlignment=Alignment.CenterVertically) {
            Text("nuvio",color=ink,fontSize=26.sp,fontWeight=FontWeight.Black,letterSpacing=(-1).sp)
            Text(" one",fontSize=26.sp,fontWeight=FontWeight.Bold,color=accent,letterSpacing=(-1).sp)
            Spacer(Modifier.weight(1f))
            IconButton(onClick={menu=true}) { Icon(Icons.Rounded.Tune,"Tune featured titles",tint=ink) }
            if(search!=null) IconButton(onClick=search,modifier=Modifier.background(MaterialTheme.colorScheme.surfaceVariant,CircleShape)) { Icon(Icons.Rounded.Search,"Search",tint=ink) }
            DropdownMenu(expanded=menu,onDismissRequest={menu=false}) {
                (listOf("")+choices).forEach { g ->
                    DropdownMenuItem(text={Text(g.ifEmpty { "All titles" })},onClick={genre=g;menu=false;scope.launch { val n=all.count { g in it.genres }.takeIf { it>0 } ?: all.size; pager.scrollToPage(if(n==1) 0 else n*500) }})
                }
                DropdownMenuItem(text={Text("Classic banner")},onClick={menu=false;classic()})
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().background(Brush.radialGradient(listOf(accent.copy(alpha=.22f), Color.Transparent)))) {
            val w = (maxWidth*.54f).coerceIn(140.dp,254.dp)
            HorizontalPager(state=pager,pageSize=PageSize.Fixed(w),contentPadding=PaddingValues(horizontal=((maxWidth-w)/2).coerceAtLeast(0.dp),vertical=22.dp),
                pageSpacing=w*(-.165f),beyondViewportPageCount=1,modifier=Modifier.fillMaxWidth()) { page ->
                val item = deck[page%count]
                val offset = (page-pager.currentPage)-pager.currentPageOffsetFraction
                val distance = abs(offset).coerceAtMost(3f)
                Box(Modifier.zIndex(4f-distance).width(w).height(w*1.5f).graphicsLayer {
                    rotationZ=offset.coerceIn(-3f,3f)*6.25f
                    rotationY=-offset.coerceIn(-2f,2f)*8f
                    cameraDistance=16f*density
                    translationY=size.height*distance*.034f
                    scaleX=1f-distance*.104f
                    scaleY=scaleX
                    shadowElevation=12.dp.toPx()
                    shape=RoundedCornerShape(14.dp)
                    clip=true
                }.background(MaterialTheme.colorScheme.surface).clickable {
                    if(page==pager.currentPage) open?.invoke(item) else scope.launch { pager.animateScrollToPage(page) }
                }) {
                    AsyncImage(item.poster ?: item.banner,item.name,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha=distance*.18f)))
                    OneBadge(item)
                }
            }
        }
        Row(verticalAlignment=Alignment.CenterVertically) {
            IconButton(enabled=count>1,onClick={scope.launch { pager.animateScrollToPage(midpoint+(pager.currentPage%count+(1 until count).random())%count) }}) { Icon(Icons.Rounded.Shuffle,"Surprise me",tint=ink) }
            Row(verticalAlignment=Alignment.CenterVertically) {
                deck.forEachIndexed { i, _ ->
                    val selected=i==pager.currentPage%count
                    Box(Modifier.width(8.dp).height(40.dp).clickable { scope.launch { pager.animateScrollToPage(midpoint+i) } },contentAlignment=Alignment.Center) {
                        Box(Modifier.width(2.dp).height(if(selected)19.dp else if(i%3==0)10.dp else 6.dp).background(if(selected)accent else MaterialTheme.colorScheme.onSurface.copy(alpha=.35f)))
                    }
                }
            }
            IconButton(onClick={actions?.invoke(active)}) { Icon(Icons.Rounded.BookmarkBorder,"Library and title actions",tint=ink) }
        }
        Text(active.name,Modifier.padding(horizontal=18.dp),color=ink,fontSize=28.sp,lineHeight=31.sp,fontWeight=FontWeight.Bold,textAlign=TextAlign.Center,maxLines=2,overflow=TextOverflow.Ellipsis)
        Text(active.line(),Modifier.padding(12.dp),color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodyMedium,textAlign=TextAlign.Center)
        Button(onClick={if(resume!=null) resume() else open?.invoke(active)},modifier=Modifier.heightIn(min=48.dp),shape=CircleShape) {
            Icon(if(resume!=null) Icons.Rounded.PlayArrow else Icons.Rounded.Info,null)
            Text(if(resume!=null)" Resume" else " View details",fontWeight=FontWeight.Bold)
        }
    }
}

@Composable
internal fun OnePicks(source: List<MetaPreview>, open: ((MetaPreview)->Unit)?, actions: ((MetaPreview)->Unit)?,
    title: String, reasons: Map<String,String> = emptyMap(), spotlightOnly:Boolean=false) {
    val pool=remember(source){source.distinctBy { it.stableKey() }.take(180)}
    if(pool.isEmpty()) return
    var filter by rememberSaveable { mutableStateOf("") }
    var start by rememberSaveable { mutableIntStateOf(0) }
    val groups=remember(pool) { listOf("Feel good" to listOf("comedy","family"),"Thrill me" to listOf("thriller","crime","horror"),"Big worlds" to listOf("sci-fi","science fiction","fantasy"),"Romance" to listOf("romance"),"Anime" to listOf("anime")).map { (name,keys) ->
        name to pool.filter { p -> p.type.lowercase() in keys || p.genres.any { it.lowercase() in keys } }
    }.filter { it.second.isNotEmpty() }.toMap() }
    val picks=groups[filter] ?: pool
    Column(Modifier.padding(horizontal=18.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text(title,Modifier.weight(1f),color=MaterialTheme.colorScheme.onBackground,style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
            if(picks.size>1) IconButton(onClick={start=(start+(1 until picks.size).random())%picks.size}) { Icon(Icons.Rounded.Shuffle,"Change picks",tint=MaterialTheme.colorScheme.onBackground) }
        }
        if(groups.isNotEmpty()) LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            (listOf("")+groups.keys).forEach { name -> item { OneFilter(name.ifBlank{"All"},filter==name) { filter=name;start=0 } } }
        }
        repeat(minOf(if(spotlightOnly) 1 else 4,picks.size)) { i ->
            val p=picks[(start+i)%picks.size]
            val reason=reasons[recommendationKey(p.type,p.id)]
            if(i==0) Box(Modifier.fillMaxWidth().height(226.dp).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surface).clickable { open?.invoke(p) }) {
                AsyncImage(p.banner ?: p.landscapePoster ?: p.poster,p.name,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent,Color.Black.copy(alpha=.24f),Color.Black.copy(alpha=.86f),Color.Black.copy(alpha=.97f)))))
                OneBadge(p)
                Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
                    if(!reason.isNullOrBlank()) Text(reason,color=Color(0xFFFFCEAB),maxLines=2,fontSize=13.sp)
                    Text(p.name,color=Color.White,fontWeight=FontWeight.Bold,fontSize=24.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                    Text(p.line(),color=Color.White,fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
                IconButton(onClick={actions?.invoke(p)},modifier=Modifier.align(Alignment.TopEnd).padding(6.dp).background(Color.Black.copy(alpha=.64f),CircleShape)){Icon(Icons.Rounded.MoreHoriz,"Title actions",tint=Color.White)}
            } else Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surface)
                .clickable { open?.invoke(p) }.padding(start=8.dp,top=8.dp,bottom=8.dp,end=2.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(56.dp,84.dp).clip(RoundedCornerShape(10.dp))) {
                    AsyncImage(p.poster ?: p.banner,null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
                    OneBadge(p)
                }
                Column(Modifier.weight(1f)) {
                    Text(p.name,color=MaterialTheme.colorScheme.onSurface,fontWeight=FontWeight.Bold,maxLines=2,overflow=TextOverflow.Ellipsis)
                    Text(p.line(),color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodySmall,maxLines=1,overflow=TextOverflow.Ellipsis)
                    if(!reason.isNullOrBlank()) Text(reason,color=MaterialTheme.colorScheme.primary,fontSize=12.sp,maxLines=2)
                }
                IconButton(onClick={actions?.invoke(p)}){Icon(Icons.Rounded.MoreHoriz,"Title actions",tint=MaterialTheme.colorScheme.onSurface)}
            }
        }
    }
}

@Composable
internal fun OneCatalogs(sections: List<HomeCatalogSection>, open: (HomeCatalogSection)->Unit) {
    val catalogs = sections.filter { it.items.isNotEmpty() }
    if (catalogs.isEmpty()) return
    Text("Browse catalogues",Modifier.padding(horizontal=18.dp,vertical=12.dp),color=MaterialTheme.colorScheme.onBackground,style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
    LazyRow(contentPadding=PaddingValues(horizontal=18.dp), horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        items(catalogs.size) { index ->
            val section=catalogs[index]
            Column(Modifier.width(164.dp).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceVariant).clickable { open(section) }.padding(12.dp)) {
                Box(Modifier.fillMaxWidth().height(118.dp),contentAlignment=Alignment.Center) {
                    section.items.take(3).forEachIndexed { i,p ->
                        val shift = listOf(-1,1,0)[i]
                        AsyncImage(p.poster ?: p.banner,null,Modifier.offset(x=(shift*31).dp,y=(abs(shift)*6).dp).size(66.dp,99.dp).graphicsLayer {
                            rotationZ=shift*12f
                            shadowElevation=6.dp.toPx()
                            shape=RoundedCornerShape(8.dp)
                            clip=true
                        },contentScale=ContentScale.Crop)
                    }
                }
                Text(section.title,color=MaterialTheme.colorScheme.onSurface,maxLines=1,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.Bold)
                Text(section.addonName,maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
internal fun SavedSpotlight(saved: List<LibraryItem>, open: (LibraryItem)->Unit) {
    val titles = remember(saved) { saved.distinctBy { it.type to it.id }.sortedByDescending { it.savedAtEpochMs } }
    if (titles.isEmpty()) return
    var index by rememberSaveable { mutableIntStateOf(0) }
    val current = titles[index % titles.size]
    val color = MaterialTheme.colorScheme.primary
    Column(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=10.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text("From your library",Modifier.weight(1f),color=MaterialTheme.colorScheme.onBackground,style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
            Text("${titles.size} saved",style=MaterialTheme.typography.labelMedium,color=color)
        }
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Color(0xff17151b)).clickable { open(current) }) {
            AsyncImage(current.banner ?: current.landscapePoster ?: current.poster,null,Modifier.matchParentSize(),contentScale=ContentScale.Crop)
            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(Color.Black.copy(alpha=.58f),Color.Black.copy(alpha=.88f)))))
            Row(Modifier.padding(14.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)) {
                Box(Modifier.size(94.dp,141.dp).clip(RoundedCornerShape(12.dp))) {
                    AsyncImage(current.poster ?: current.banner,null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
                    OneBadge(current.toMetaPreview())
                }
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    Text(current.name,color=Color.White,style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold,maxLines=2,overflow=TextOverflow.Ellipsis)
                    Text(current.toMetaPreview().line(),color=Color.White.copy(alpha=.8f),style=MaterialTheme.typography.bodySmall,maxLines=2,overflow=TextOverflow.Ellipsis)
                    if(titles.size>1) TextButton(onClick={index=(index+(1 until titles.size).random())%titles.size},colors=ButtonDefaults.textButtonColors(contentColor=Color.White,containerColor=Color.White.copy(alpha=.15f))) {
                        Icon(Icons.Rounded.Shuffle,null,Modifier.size(17.dp))
                        Text("  Pick another")
                    }
                }
            }
        }
    }
}

@Composable
internal fun SearchLens(types: List<String>, selected: String, choose: (String)->Unit) {
    if(types.size<2) return
    LazyRow(contentPadding=PaddingValues(horizontal=16.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        (listOf("")+types).forEach { kind ->
            item { OneFilter(if(kind.isBlank()) "All results" else kind.replaceFirstChar { it.uppercase() },kind==selected) { choose(kind) } }
        }
    }
}

@Composable
internal fun SearchLead(item: MetaPreview, open: ((MetaPreview)->Unit)?, actions: ((MetaPreview)->Unit)?) {
    val scheme=MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp).clip(RoundedCornerShape(22.dp))
        .background(Brush.horizontalGradient(listOf(scheme.surfaceVariant,scheme.surface)))
        .clickable { open?.invoke(item) }.padding(12.dp),
        horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.size(92.dp,138.dp).clip(RoundedCornerShape(13.dp))) {
            AsyncImage(item.poster ?: item.banner,null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
            OneBadge(item)
        }
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            Text("TOP MATCH",color=scheme.primary,letterSpacing=1.sp,style=MaterialTheme.typography.labelSmall,fontWeight=FontWeight.Bold)
            Text(item.name,color=scheme.onSurface,style=MaterialTheme.typography.titleLarge,maxLines=2,overflow=TextOverflow.Ellipsis)
            Text(item.line(),color=scheme.onSurfaceVariant,style=MaterialTheme.typography.bodySmall,maxLines=2,overflow=TextOverflow.Ellipsis)
            if(!item.description.isNullOrBlank()) Text(item.description.orEmpty(),color=scheme.onSurfaceVariant,style=MaterialTheme.typography.bodySmall,maxLines=2,overflow=TextOverflow.Ellipsis)
        }
        if(actions!=null) IconButton(onClick={actions(item)}) { Icon(Icons.Rounded.MoreHoriz,"Title actions",tint=scheme.onSurface) }
    }
}
