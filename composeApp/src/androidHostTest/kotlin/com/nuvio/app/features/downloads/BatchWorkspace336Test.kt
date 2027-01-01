package com.nuvio.app.features.downloads

import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.details.components.BatchDownloadDialog
import com.nuvio.app.features.streams.StreamItem
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w393dp-h851dp-port")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BatchWorkspace336Test {
    @get:Rule val compose = createComposeRule()
    private fun plan(state: (Int) -> EpisodePlanStatus): BatchDownloadPlan {
        val videos = (1..48).map { MetaVideo(id = "fixture:$it", title = "Episode $it", season = 1, episode = it) }
        return BatchDownloadPlan(
            meta = MetaDetails("fixture", "series", "Orbit Station · QA", videos = videos),
            availableSeasons = listOf(1), seasonsToSource = listOf(1), visibleSeason = 1,
            episodesBySeason = mapOf(1 to videos), selectedEpisodeKeys = videos.map { it.batchKey(1) }.toSet(),
            step = BatchDialogStep.SourceSelection(0),
            seasonPlans = mapOf(1 to PlannedSeasonEpisodes(1, videos.map { video ->
                val stream = StreamItem(name = "Fixture source E${video.episode} ·1080p", addonName = "QA Fixture", addonId = "fixture", url = "https://fixture.invalid/${video.episode}")
                val status = state(video.episode!!)
                PlannedEpisodeItem(video, status, streamCandidate = stream.takeIf { status == EpisodePlanStatus.Ready },
                    allAvailableStreams = listOf(stream).takeIf { status == EpisodePlanStatus.Ready }.orEmpty(),
                    isWaitingForScan = status == EpisodePlanStatus.Loading)
            }))
        )
    }
    private fun show(plan: BatchDownloadPlan, confirm: (Boolean) -> Unit = {}) {
        compose.setContent { NuvioTheme(darkTheme = true) { BatchDownloadDialog(plan, onDismissRequest = {}, onConfirm = confirm) } }
    }
    @Test fun railScrollKeepsStartAndReviewAvailable() {
        show(plan { EpisodePlanStatus.Ready })
        compose.onNodeWithTag("episode-rail").performScrollToNode(hasText("48"))
        compose.onNodeWithText("48").performClick()
        compose.onNodeWithText("Start").assertIsDisplayed().assertIsEnabled()
        compose.onAllNodesWithText("Review")[0].performClick()
        compose.onNodeWithTag("review").performScrollToNode(hasText("S1 · E48",substring=true))
        compose.onNodeWithText("Start").assertIsDisplayed()
    }
    @Test fun noMappingsDisableStart() {
        show(plan { EpisodePlanStatus.NoSourceFound })
        compose.onNodeWithText("Start").assertIsNotEnabled()
    }
    @Test fun partialQueueRequiresConsent() {
        var queued=false
        show(plan { if(it==1) EpisodePlanStatus.Ready else EpisodePlanStatus.NoSourceFound }) { queued=it }
        compose.onNodeWithText("Start").performClick()
        compose.onNodeWithText("Start").performClick()
        compose.onNodeWithText("47 episodes will be skipped.").assertIsDisplayed()
        assertFalse(queued)
        compose.onNodeWithText("Start 1").performClick()
        compose.runOnIdle { assertTrue(queued) }
    }
    @Test fun selectionSearchMatchesEpisodeTitle() {
        show(plan {EpisodePlanStatus.NoSourceFound}.copy(step=BatchDialogStep.EpisodeSelection))
        compose.onNode(hasSetTextAction()).performTextInput("Episode 38")
        compose.onNodeWithTag("episode-selection").performScrollToNode(hasText("Episode 38",substring=true))
        compose.onNode(hasText("Episode 38", substring=true) and hasAnyAncestor(hasTestTag("episode-selection"))).assertExists()
        compose.onNodeWithText("Continue").assertIsEnabled()
    }
    @Test fun preferencesAndReviewRetainMappings() {
        show(plan {if(it<=30) EpisodePlanStatus.Ready else EpisodePlanStatus.NoSourceFound})
        compose.onNodeWithText("Preferences").performClick()
        compose.onNodeWithText("Match remaining episodes").assertIsDisplayed()
        compose.onAllNodesWithText("Review")[0].performClick()
        compose.onNodeWithText("30/48 ready").assertIsDisplayed()
    }
    @Test fun strictAndFallbackNeverTreatUnknownAsSmallest() {
        val a=StreamItem(addonName="One",addonId="1",name="1080p")
        val b=a.copy(addonName="Two",addonId="2",name="720p")
        val rule=Criteria(fields=mapOf("Extension" to "2"))
        assertEquals(listOf(b),rule.ranked(listOf(a,b)))
        assertEquals(listOf(b,a),rule.copy(flexible=setOf("Extension")).ranked(listOf(a,b)))
        assertEquals(listOf(b,a),Criteria(order="Smallest size").ranked(listOf(a,b)){if(it==b) 900L else null})
    }
    @Test fun estimatedTrackUsesTimeAndIncludesAudio() {
        assertNull(advertisedBytes(-1,8000))
        assertNull(advertisedBytes(0,0))
        val video=SampledTrack(10_000_000,advertisedBytes(10_000_000,8000))
        val audio=SampledTrack(10_000_000,null)
        assertEquals(10000L,video.estimate())
        assertNull(audio.estimate())
        video.add(3_000_000,4500)
        audio.add(2_000_000,200)
        assertEquals(16000L,video.estimate()!!+audio.estimate()!!)
    }
    @Test fun masterProbeNeverRequestsSegmentsOrCountsAudioTwice():Unit=kotlinx.coroutines.runBlocking {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("""
                #EXTM3U
                #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="English",URI="audio.m3u8"
                #EXT-X-STREAM-INF:BANDWIDTH=800000,AUDIO="a",RESOLUTION=1280x720
                video.m3u8
            """.trimIndent()))
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("""
                #EXTM3U
                #EXT-X-TARGETDURATION:10
                #EXTINF:10,
                media.ts
                #EXT-X-ENDLIST
            """.trimIndent()))
            server.start()
            val stream=StreamItem(addonName="Local",addonId="fixture",url=server.url("/master.m3u8").toString())
            assertEquals(SourceSize(1_000_000L,true),probeBatchSize(stream))
            assertEquals(2,server.requestCount)
        }
    }
    @Test fun packOrderAndRangesRoundTrip() {
        val raw="""{"id":"test","name":"Order","nodes":[{"key":"n1","type":"movie","title":"One"},{"key":"n2","type":"tv","title":"Two","seasons":[2],"episodeRange":{"from":3,"to":5}}],"routes":{"order":{"keys":["n2","n1"]}}}"""
        val json=kotlinx.serialization.json.Json
        val pack=json.decodeFromString<com.nuvio.app.features.library.MobilePack>(raw).ordered()
        assertEquals(3,pack.nodes.first().episodeRange?.from)
        assertEquals(pack,json.decodeFromString<com.nuvio.app.features.library.MobilePack>(json.encodeToString(com.nuvio.app.features.library.MobilePack.serializer(),pack)).ordered())
        assertFails { pack.copy(nodes=pack.nodes+pack.nodes.first()).ordered() }
    }
}

class PortableDiscovery372Test {
    @Test fun legacyEpisodesAndAmbiguity() {
        val titles=listOf("Undertaker_mybtee3b_1","Spearhead_mybteeag_2","Thank You_mybteg1f_a")
        listOf(1,2,10).zip(titles).forEach { (number,title)->
            val parsed=LocalMediaParser.parse("86 EIGHTY-SIX S01E"+number.toString().padStart(2,'0')+" "+title+".mp4")
            assertEquals(1,parsed.seasonNumber)
            assertEquals(number,parsed.episodeNumber)
            assertEquals(title.substringBefore('_'),parsed.episodeTitle)
        }
        val candidates=listOf("tt1","tt2").map {LocalMatchCandidate(it,"86: Eighty Six",2021,"series")}
        assertNull(chooseLocalMatch("86 EIGHTY-SIX",2021,"series",candidates))
        assertEquals("tt1",chooseLocalMatch("86 EIGHTY-SIX",2021,"series",candidates.take(1))?.id)
    }
    @Test fun mixedSearchAndProviderRequirements() {
        val source=StreamItem(addonId="catalog",addonName="Extension",sourceName="Studio | Link",extractorLabel="Link",
            title="Hindi 1080p WEB-DL AAC",url="https://video.example/film.mp4")
        assertEquals("Studio",source.sourceProvider())
        assertTrue(source.searchable("studio VIDEO.example Hindi 1080p"))
        assertFalse(source.searchable("studio 720p"))
        val other=source.copy(sourceName="Other | Link")
        val rules=Criteria().toggle("Provider","Studio").toggle("Provider","Another")
        assertEquals(listOf(source),rules.ranked(listOf(other,source)))
        assertEquals(listOf(source,other),rules.copy(flexible=setOf("Provider")).ranked(listOf(other,source)))
        assertTrue(Criteria(maxMb=20).ranked(listOf(source)){null}.isEmpty())
        assertEquals(listOf(other,source),Criteria(order="Smallest size").ranked(listOf(source,other)){if(it==source)null else 20L})
    }
    @Test fun roadmapRoundTripAndInvalidOrder() {
        val json=com.nuvio.app.features.library.packJson
        val raw="""{"id":"road","name":"A","nodes":[{"key":"a","type":"tv","title":"A","episodeRange":{"from":1,"to":3}}],"logo":"tt100","cast":{"hide":["a"]}}"""
        val map=json.decodeFromString<com.nuvio.app.features.library.MobilePack>(raw).ordered()
        assertEquals("tt100",map.logo)
        assertNotNull(map.cast)
        assertFails {map.copy(nodes=map.nodes+map.nodes).ordered()}
    }
}

class RecoveredIndex372Test {
    private fun restored(n:Int)=DownloadItem(
        id="portable-$n",videoId="tt100:1:$n",parentMetaId="tt100",parentMetaType="series",
        contentType="series",title="86 EIGHTY-SIX",seasonNumber=1,episodeNumber=n,
        streamTitle="Local episode",providerName="Imported local media",sourceUrl="",
        fileName="portable-$n.mp4",localFileUri="content://test/document/$n",status=DownloadStatus.Completed,
        createdAtEpochMs=1,updatedAtEpochMs=1
    )
    @Test fun recoveredEpisodesOnlyBlockTheirOwnSeasonAndParent() {
        val rows=(1..10).map(::restored)
        val episodes=(1..30).map {MetaVideo("episode-$it","Episode $it",season=1,episode=it)}
        assertEquals(20,episodes.count { !isBatchEpisodeDownloaded(rows,"tt100",it,1) })
        for(ep in episodes.take(10)) {
            assertTrue(isBatchEpisodeDownloaded(rows,"tt100",ep,1))
            assertFalse(isBatchEpisodeDownloaded(rows,"tt100",ep.copy(season=2),2))
            assertFalse(isBatchEpisodeDownloaded(rows,"tt200",ep,1))
        }
    }
    @Test fun hundredsOfEntriesGroupWithoutReorderingSeasons() {
        val files=(1..500).reversed().map { n->
            LocalVideoFileItem(id="v$n",uri="content://test/$n",filename="$n.mp4",folderUri="content://test",
                title="Show",folderName="Shared",sizeBytes=10,lastModifiedMs=1,mimeType="video/mp4",extensionLabel="MP4",
                isSeries=true,seasonNumber=(n-1)/50+1,episodeNumber=(n-1)%50+1,resolvedMetaId="tt100")
        }
        val group=LocalMediaParser.groupVideos(files).first.single()
        assertEquals(10,group.seasonCount)
        assertEquals(files.reversed(),group.episodes)
    }
    @Test fun unknownProviderAndMissingSizesStayUnknown() {
        val link=StreamItem(addonId="a",addonName="Example",sourceName="Extractor",extractorLabel="Extractor")
        assertNull(link.sourceProvider())
        assertTrue(Criteria(fields=mapOf("Provider" to "Extractor")).ranked(listOf(link)).isEmpty())
        assertTrue(Criteria(minMb=1).ranked(listOf(link)){null}.isEmpty())
    }
}
