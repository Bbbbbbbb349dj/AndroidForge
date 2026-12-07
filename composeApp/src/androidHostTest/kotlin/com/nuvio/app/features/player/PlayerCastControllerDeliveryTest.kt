package com.nuvio.app.features.player

import android.app.Application
import java.lang.reflect.Proxy
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PlayerCastControllerDeliveryTest {
    @Test fun controllerPublishedBeforeSinkBindingIsDeliveredExactlyOnce() = exercise(publishFirst = true)
    @Test fun controllerPublishedAfterSinkBindingIsDeliveredExactlyOnce() = exercise(publishFirst = false)

    private fun exercise(publishFirst: Boolean) {
        val bridge = PlayerCastBridge(RuntimeEnvironment.getApplication())
        // Test double only: verify the real bridge/wrappers preserve the engine contract.
        val local = Proxy.newProxyInstance(
            PlayerEngineController::class.java.classLoader,
            arrayOf(PlayerEngineController::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getPlaybackEngine" -> AndroidPlaybackEngine.ExoPlayer
                else -> when (method.returnType) {
                    java.lang.Boolean.TYPE -> false
                    java.lang.Integer.TYPE -> 0
                    java.lang.Long.TYPE -> 0L
                    java.lang.Float.TYPE -> 0f
                    java.lang.Double.TYPE -> 0.0
                    else -> null
                }
            }
        } as PlayerEngineController
        var delivered: PlayerEngineController? = null
        var deliveries = 0
        val sink: (PlayerEngineController) -> Unit = { delivered = it; deliveries++ }
        val source = PlayerCastSource("https://fixture.invalid/video.mp4", null, emptyMap(), null, null)
        try {
            if (publishFirst) {
                bridge.onLocalControllerReady(local)
                assertNull(delivered)
            }
            bridge.bind(source, {}, sink)
            if (!publishFirst) bridge.onLocalControllerReady(local)
            val controller = assertNotNull(delivered)
            assertEquals(AndroidPlaybackEngine.ExoPlayer, controller.playbackEngine)
            assertEquals(1, deliveries)
            bridge.bind(source, {}, sink)
            assertEquals(1, deliveries, "Rebinding must not loop controller delivery")
        } finally { bridge.release() }
    }
}
