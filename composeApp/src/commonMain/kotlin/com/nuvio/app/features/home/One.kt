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
    Column(Modifier.align(Alignment.TopStart).padding(5.dp).clip(RoundedCornerShape(7.dp))
        .background(Color(0xE6090A0D)).padding(horizontal=6.dp,vertical=3.dp)) {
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
            Text(tag.label, color=Color(tint), fontWeight=FontWeight.Bold,fontSize=10.sp,lineHeight=13.sp)
        }
    }
}

private fun MetaPreview.line() = listOfNotNull(imdbRating?.let { "★ $it" },releaseInfo?.take(4),
    genres.take(2).joinToString(" / ").ifBlank { type }, runtime).joinToString("  ·  ")

@Composable
internal fun OneDeck(source: List<MetaPreview>, open: ((MetaPreview)->Unit)?, actions: ((MetaPreview)->Unit)?,
    art: (String?)->Unit, classic: ()->Unit, resumeFor: (MetaPreview)->(() -> Unit)? = { null }) {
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
    Column(Modifier.fillMaxWidth().statusBarsPadding().padding(vertical=14.dp),horizontalAlignment=Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().padding(start=20.dp,end=70.dp),verticalAlignment=Alignment.CenterVertically) {
            Text("nuvio",fontSize=26.sp,fontWeight=FontWeight.Black,letterSpacing=(-1).sp)
            Text(" one",fontSize=26.sp,fontWeight=FontWeight.Bold,color=accent,letterSpacing=(-1).sp)
            Spacer(Modifier.weight(1f))
            IconButton(onClick={menu=true}) { Icon(Icons.Rounded.Tune,"Tune featured titles") }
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
            IconButton(enabled=count>1,onClick={scope.launch { pager.animateScrollToPage(midpoint+(pager.currentPage%count+(1 until count).random())%count) }}) { Icon(Icons.Rounded.Shuffle,"Surprise me") }
            Row(verticalAlignment=Alignment.CenterVertically) {
                deck.forEachIndexed { i, _ ->
                    val selected=i==pager.currentPage%count
                    Box(Modifier.width(8.dp).height(40.dp).clickable { scope.launch { pager.animateScrollToPage(midpoint+i) } },contentAlignment=Alignment.Center) {
                        Box(Modifier.width(2.dp).height(if(selected)19.dp else if(i%3==0)10.dp else 6.dp).background(if(selected)accent else MaterialTheme.colorScheme.onSurface.copy(alpha=.35f)))
                    }
                }
            }
            IconButton(onClick={actions?.invoke(active)}) { Icon(Icons.Rounded.BookmarkBorder,"Library and title actions") }
        }
        Text(active.name,Modifier.padding(horizontal=18.dp),fontSize=28.sp,lineHeight=31.sp,fontWeight=FontWeight.Bold,textAlign=TextAlign.Center,maxLines=2,overflow=TextOverflow.Ellipsis)
        Text(active.line(),Modifier.padding(12.dp),style=MaterialTheme.typography.bodyMedium,textAlign=TextAlign.Center)
        Button(onClick={if(resume!=null) resume() else open?.invoke(active)},modifier=Modifier.heightIn(min=48.dp),shape=CircleShape) {
            Icon(if(resume!=null) Icons.Rounded.PlayArrow else Icons.Rounded.Info,null)
            Text(if(resume!=null)" Resume" else " View details",fontWeight=FontWeight.Bold)
        }
    }
}

@Composable
internal fun OnePicks(source: List<MetaPreview>, open: ((MetaPreview)->Unit)?, actions: ((MetaPreview)->Unit)?,
    title: String, reasons: Map<String,String> = emptyMap()) {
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
            Text(title,Modifier.weight(1f),style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
            if(picks.size>1) IconButton(onClick={start=(start+minOf(4,picks.size-1))%picks.size}) { Icon(Icons.Rounded.Shuffle,"Change picks") }
        }
        if(groups.isNotEmpty()) LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            (listOf("")+groups.keys).forEach { name -> item { FilterChip(selected=filter==name,onClick={filter=name;start=0},label={Text(name.ifBlank{"All"})},shape=CircleShape) } }
        }
        repeat(minOf(4,picks.size)) { i ->
            val p=picks[(start+i)%picks.size]
            val reason=reasons[recommendationKey(p.type,p.id)]
            if(i==0) Box(Modifier.fillMaxWidth().height(226.dp).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surface).clickable { open?.invoke(p) }) {
                AsyncImage(p.banner ?: p.landscapePoster ?: p.poster,p.name,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent,Color.Black.copy(alpha=.9f)))))
                OneBadge(p)
                Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
                    if(!reason.isNullOrBlank()) Text(reason,color=Color(0xFFFFCEAB),maxLines=2,fontSize=13.sp)
                    Text(p.name,color=Color.White,fontWeight=FontWeight.Bold,fontSize=24.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                    Text(p.line(),color=Color.White,fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
                IconButton(onClick={actions?.invoke(p)},modifier=Modifier.align(Alignment.TopEnd).padding(6.dp).background(Color.Black.copy(alpha=.64f),CircleShape)){Icon(Icons.Rounded.MoreHoriz,"Title actions",tint=Color.White)}
            } else Row(Modifier.fillMaxWidth().clickable { open?.invoke(p) },verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                AsyncImage(p.poster ?: p.banner,null,Modifier.size(52.dp,78.dp).clip(RoundedCornerShape(8.dp)),contentScale=ContentScale.Crop)
                Column(Modifier.weight(1f)) {
                    Text(p.name,fontWeight=FontWeight.Bold,maxLines=2,overflow=TextOverflow.Ellipsis)
                    Text(p.line(),style=MaterialTheme.typography.bodySmall,maxLines=1,overflow=TextOverflow.Ellipsis)
                    if(!reason.isNullOrBlank()) Text(reason,color=MaterialTheme.colorScheme.primary,fontSize=12.sp,maxLines=2)
                }
                IconButton(onClick={actions?.invoke(p)}){Icon(Icons.Rounded.MoreHoriz,"Title actions")}
            }
        }
    }
}

@Composable
internal fun OneCatalogs(sections: List<HomeCatalogSection>, open: (HomeCatalogSection)->Unit) {
    val catalogs = sections.filter { it.items.isNotEmpty() }
    if (catalogs.isEmpty()) return
    Text("Browse catalogues",Modifier.padding(horizontal=18.dp,vertical=12.dp),style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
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
                Text(section.title,maxLines=1,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.Bold)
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
            Text("From your library",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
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
            item { FilterChip(selected=kind==selected,onClick={choose(kind)},shape=CircleShape,
                label={Text(if(kind.isBlank()) "All results" else kind.replaceFirstChar { it.uppercase() })}) }
        }
    }
}
