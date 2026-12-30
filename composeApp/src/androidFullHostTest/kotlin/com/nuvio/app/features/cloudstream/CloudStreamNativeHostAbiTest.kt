package com.nuvio.app.features.cloudstream

import android.content.Context
import com.lagradost.cloudstream3.actions.VideoClickAction
import com.lagradost.cloudstream3.actions.OpenInAppAction
import com.lagradost.cloudstream3.actions.VideoClickActionHolder
import com.lagradost.cloudstream3.plugins.PluginManager
import com.lagradost.cloudstream3.plugins.RepositoryManager
import com.lagradost.cloudstream3.ui.result.ResultEpisode
import com.lagradost.cloudstream3.utils.Event
import com.lagradost.cloudstream3.utils.UiText
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** Contract checks for methods invoked directly by compiled upstream plugins. */
class CloudStreamNativeHostAbiTest {
    @Test fun textFacadeMatchesUpstreamJvmNames() {
        val facade = Class.forName("com.lagradost.cloudstream3.utils.TextUtilKt")
        assertEquals(UiText::class.java, facade.getMethod("txt", String::class.java).returnType)
        assertEquals(UiText::class.java, facade.getMethod("txtNull", String::class.java).returnType)
        assertNotNull(UiText.StringResource::class.java.getConstructor(Int::class.javaPrimitiveType!!, List::class.java))
        assertNotNull(UiText::class.java.getMethod("asStringNull", Context::class.java))
    }

    @Test fun actionAndRegistryDescriptorsMatchPinnedHost() {
        assertEquals(UiText::class.java, VideoClickAction::class.java.getMethod("getName").returnType)
        assertNotNull(VideoClickAction::class.java.getMethod("shouldShow", Context::class.java, ResultEpisode::class.java))
        assertEquals("com.lagradost.cloudstream3.utils.AtomicMutableList",
            VideoClickActionHolder::class.java.getMethod("getAllVideoClickActions").returnType.name)
        assertNotNull(PluginManager::class.java.getMethod("getPluginsOnline"))
        assertNotNull(PluginManager::class.java.getMethod("getPluginsLocal"))
        assertNotNull(PluginManager::class.java.getMethod("getPluginPath", Context::class.java, String::class.java, String::class.java))
    }

    @Test fun packageDigestMatchesNativeWireFormat() {
        val file = File.createTempFile("native-plugin", ".cs3")
        try {
            file.writeText("abc")
            assertEquals("sha256-ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", RepositoryManager.sha256(file))
        } finally {
            file.delete()
        }
    }

    @Test fun lifecycleEventAllowsUnsubscriptionDuringCallback() {
        val event = Event<Boolean>()
        var observed = 0
        lateinit var observer: (Boolean) -> Unit
        observer = { observed++; event -= observer }
        event += observer
        event(false)
        event(true)
        assertEquals(1, observed)
        assertEquals(0, event.size)
    }

    @Test fun externalActionAbiMatchesPinnedHost() {
        val clazz = OpenInAppAction::class.java
        assertNotNull(clazz.getConstructor(UiText::class.java, String::class.java, String::class.java, String::class.java))
        assertNotNull(clazz.getMethod("onResult", android.app.Activity::class.java, android.content.Intent::class.java))
        val facade = Class.forName("com.lagradost.cloudstream3.actions.OpenInAppActionKt")
        assertNotNull(facade.getMethod("updateDurationAndPosition", Long::class.javaPrimitiveType!!, Long::class.javaPrimitiveType!!))
    }

    @Test fun linkageDiagnosticsRetainHostClassButNotCredentials() {
        val failure = CloudStreamHostLinkage.classify(
            IllegalStateException("wrapper", NoClassDefFoundError("Lcom/lagradost/cloudstream3/ui/player/GeneratorPlayer; https://example.com/?token=secret"))
        )
        assertEquals("com.lagradost.cloudstream3.ui.player.GeneratorPlayer", failure?.hostClass)
        assertFalse(failure!!.reason.contains("secret"))
        assertNull(CloudStreamHostLinkage.classify(IllegalStateException("https://example.org/?token=secret")))
    }
}
