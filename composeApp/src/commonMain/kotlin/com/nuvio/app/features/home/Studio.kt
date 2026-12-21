package com.nuvio.app.features.home

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.FloatingNavigationItem
import org.jetbrains.compose.resources.painterResource

private val ink=Color(0xFF11121A)
private val shell=Color(0xFF22232E)
private val peach=Color(0xFFFFB78E)
private val pearl=Color(0xFFF8F6F5)
private val haze=Color(0xFFC3C3D1)

@Composable internal fun Dock(entries:List<FloatingNavigationItem>,modifier:Modifier,insets:PaddingValues) {
    Row(modifier.padding(insets).fillMaxWidth().background(ink,RoundedCornerShape(21.dp))
        .border(1.dp,Color(0xFF363642),RoundedCornerShape(21.dp)).padding(5.dp),
        verticalAlignment=Alignment.CenterVertically) {
        entries.forEach { entry ->
            val tint=if(entry.selected) peach else haze
            Column(Modifier.weight(if(entry.selected)1.34f else 1f).clip(RoundedCornerShape(16.dp))
                .background(if(entry.selected) shell else Color.Transparent).clickable(onClick=entry.onClick)
                .heightIn(min=54.dp).padding(vertical=5.dp),horizontalAlignment=Alignment.CenterHorizontally,
                verticalArrangement=Arrangement.Center) {
                Box(Modifier.size(24.dp),contentAlignment=Alignment.Center) {
                    val custom=entry.content
                    when {
                        custom!=null -> custom(entry.onClick,tint)
                        entry.icon!=null -> Icon(entry.icon,null,tint=tint)
                        entry.drawable!=null -> Icon(painterResource(entry.drawable),null,tint=tint)
                    }
                }
                Text(entry.label,color=tint,fontSize=10.sp,lineHeight=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable internal fun IndexStrip(labels:List<String>, active:Int, modifier:Modifier=Modifier, select:(Int)->Unit) {
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(18.dp)) {
        labels.forEachIndexed { i,name ->
            Column(Modifier.clickable{select(i)}.heightIn(min=46.dp),verticalArrangement=Arrangement.Center) {
                Text(name,color=if(i==active) pearl else haze,fontSize=15.sp,fontWeight=if(i==active) FontWeight.Bold else FontWeight.Normal)
                Spacer(Modifier.height(6.dp))
                Box(Modifier.size(if(i==active)24.dp else 0.dp,3.dp).background(peach,CircleShape))
            }
        }
    }
}

@Composable internal fun Welcome(connect:()->Unit) {
    Column(Modifier.fillMaxWidth().padding(18.dp).background(Brush.verticalGradient(listOf(Color(0xFF332638),ink)),RoundedCornerShape(34.dp))
        .padding(24.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)) {
        Text("N U V I O    /    O N E",color=peach,fontSize=12.sp,fontWeight=FontWeight.Bold)
        Box(Modifier.fillMaxWidth().height(205.dp),contentAlignment=Alignment.Center) {
            listOf(-1,1,0).forEach { i ->
                val hue=when(i){-1-> Color(0xFF7085CE);1-> Color(0xFFAE6482);else->peach}
                Box(Modifier.offset((i*57).dp,if(i==0)0.dp else 16.dp).rotate(i*15f).size(103.dp,152.dp)
                    .clip(RoundedCornerShape(17.dp)).background(Brush.linearGradient(listOf(hue,ink))),contentAlignment=Alignment.Center) {
                    Box(Modifier.size(75.dp).border(1.dp,pearl.copy(alpha=.45f),CircleShape))
                    Icon(when(i){0->Icons.Rounded.PlayArrow;1->Icons.Rounded.Movie;else->Icons.Rounded.Tv},null,tint=pearl,modifier=Modifier.size(40.dp))
                }
            }
        }
        Text("Your cinema",fontSize=30.sp,fontWeight=FontWeight.Bold,color=pearl)
        Text("Connect a catalogue to start browsing movies and series.",color=haze,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
        Button(onClick=connect,colors=ButtonDefaults.buttonColors(containerColor=peach,contentColor=ink),modifier=Modifier.fillMaxWidth().heightIn(min=50.dp)){Text("Browse add-ons")}
    }
}

@Composable internal fun Finder(open:()->Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp).clip(RoundedCornerShape(18.dp))
        .background(shell).clickable(onClick=open).padding(16.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        Icon(Icons.Rounded.Search,"Search",tint=peach)
        Text("Find movies, series or anime",color=pearl,modifier=Modifier.weight(1f))
        Icon(Icons.Rounded.ArrowOutward,null,tint=haze)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun Mosaic(source:List<MetaPreview>,open:((MetaPreview)->Unit)?,more:((MetaPreview)->Unit)?, watched:Set<String> = emptySet(), series:Set<String> = emptySet()) {
    val list=remember(source){source.distinctBy{it.stableKey()}.take(9)}
    Column(Modifier.padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
        list.chunked(3).forEachIndexed { n,group ->
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(9.dp)) {
                group.forEachIndexed { i,p ->
                    Column(Modifier.weight(if(i==n%3)1.45f else 1f).combinedClickable(onClick={open?.invoke(p)},onLongClick={more?.invoke(p)})) {
                        Box(Modifier.fillMaxWidth().height(if(i==n%3)188.dp else 154.dp).clip(RoundedCornerShape(16.dp)).background(shell)) {
                            AsyncImage(p.poster?:p.banner,null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
                            OneBadge(p)
                            if(com.nuvio.app.features.watching.application.WatchingState.isPosterWatched(watched,p,series))
                                Icon(Icons.Rounded.Check,"Watched",Modifier.align(Alignment.BottomStart).padding(4.dp).background(ink,CircleShape).padding(3.dp),tint=peach)
                            if(more!=null) IconButton(onClick={more(p)},modifier=Modifier.align(Alignment.BottomEnd).padding(4.dp).size(40.dp).background(Color.Black.copy(alpha=.72f),CircleShape)){Icon(Icons.Rounded.MoreHoriz,"Title actions",tint=pearl)}
                        }
                        Text(p.name,Modifier.padding(top=6.dp),color=pearl,maxLines=2,overflow=TextOverflow.Ellipsis,fontSize=13.sp,lineHeight=16.sp,fontWeight=FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
