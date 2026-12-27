package com.nuvio.app.features.cloudstream

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LanguageVariantsTest {
    private val sub = CloudStreamEpisode("a:b", "Episode one", 1, 1)
    private val dub = sub.copy(data = "c:d")
    @Test fun routesSurviveGrouping() {
        val merged = groupLanguageVariants(listOf("Dubbed" to dub, "Subbed" to sub)).single()
        assertEquals(listOf("Subbed" to sub.data, "Dubbed" to dub.data), decodeLanguageVariants(merged.data))
        assertNull(decodeLanguageVariants(sub.data))
    }
    @Test fun ambiguousEpisodesStaySeparate() {
        for (other in listOf(dub.copy(season=2), dub.copy(episode=0), dub.copy(name="Other cut"))) {
            assertEquals(2, groupLanguageVariants(listOf("Subbed" to sub, "Dubbed" to other)).size)
        }
        assertEquals(3, groupLanguageVariants(listOf("Subbed" to sub, "Dubbed" to dub, "Dubbed" to dub)).size)
    }
}
