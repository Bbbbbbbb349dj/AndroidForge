// Adapted from CloudStream 3496e5f (GPL-3.0); native extension action ABI.
package com.lagradost.cloudstream3.actions

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.app.ActivityOptionsCompat
import com.lagradost.cloudstream3.CommonActivity
import com.lagradost.cloudstream3.ui.result.LinkLoadingResult
import com.lagradost.cloudstream3.ui.result.ResultEpisode
import com.lagradost.cloudstream3.utils.Coroutines.atomicListOf
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.UiText
import com.nuvio.app.core.diagnostics.Observability
import com.nuvio.app.features.cloudstream.NativeExtensionOwnership
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Callable

object VideoClickActionHolder {
    // Same AtomicMutableList getter descriptor and action signatures as CloudStream.
    // Nuvio's own built-in playback choices remain in its player.
    val allVideoClickActions = atomicListOf<VideoClickAction>()
    private const val ACTION_ID_OFFSET = 1000

    internal fun snapshot(): List<VideoClickAction> = allVideoClickActions.withLock {
        allVideoClickActions.removeAll { !NativeExtensionOwnership.acceptsCallbacks(it.javaClass.classLoader) }
        allVideoClickActions.toList()
    }

    fun makeOptionMap(activity: Activity?, video: ResultEpisode) = snapshot()
        .mapIndexed { id, action -> action to id + ACTION_ID_OFFSET }
        .filter { it.first.shouldShowSafe(activity, video) }
        .map { it.first.name to it.second }

    fun getActionById(id: Int): VideoClickAction? = snapshot().getOrNull(id - ACTION_ID_OFFSET)
    fun getByUniqueId(uniqueId: String): VideoClickAction? = snapshot().firstOrNull { it.uniqueId() == uniqueId }
    fun uniqueIdToId(uniqueId: String?): Int? = uniqueId?.let { key ->
        snapshot().indexOfFirst { it.uniqueId() == key }.takeIf { it >= 0 }?.plus(ACTION_ID_OFFSET)
    }
    fun getPlayers(activity: Activity? = null) = snapshot().filter { it.isPlayer && it.shouldShowSafe(activity, null) }

    internal fun removeOwnedBy(path: String) = allVideoClickActions.withLock {
        allVideoClickActions.removeAll { it.sourcePlugin == path }
    }
}

abstract class VideoClickAction {
    abstract val name: UiText
    open val oneSource: Boolean = false
    open val isPlayer: Boolean = false
    open val sourceTypes: Set<ExtractorLinkType> = ExtractorLinkType.entries.toSet()
    var sourcePlugin: String? = null

    @Throws(Throwable::class)
    suspend fun <T> uiThread(callable: Callable<T>): T? = withContext(Dispatchers.Main.immediate) {
        callable.call()
    }

    @Throws(Throwable::class)
    suspend fun launchResult(intent: Intent?, options: ActivityOptionsCompat? = null) {
        if (intent == null) return
        val invocation = kotlinx.coroutines.currentCoroutineContext()[com.nuvio.app.features.cloudstream.NativeActionInvocation]
            ?: error("Native action has no active Nuvio playback session")
        withContext(Dispatchers.Main.immediate) {
            val activity = CommonActivity.activity as? com.nuvio.app.MainActivity
                ?: error("No foreground Activity for native extension result")
            check(!activity.isDestroyed && !activity.isFinishing)
            activity.launchNativeExtensionResult(intent, options) { code, data ->
                invocation.onActivityResult(this@VideoClickAction, code, data)
            }
        }
    }

    @Throws(Throwable::class)
    suspend fun launch(intent: Intent?, bundle: Bundle? = null) {
        if (intent == null) return
        uiThread {
            val activity = CommonActivity.activity?.takeUnless { it.isDestroyed || it.isFinishing }
                ?: error("No foreground Activity for native extension action")
            activity.startActivity(intent, bundle)
        }
    }

    fun uniqueId() = "$sourcePlugin:${this::class.qualifiedName}"
    abstract fun shouldShow(context: Context?, video: ResultEpisode?): Boolean
    fun shouldShowSafe(context: Context?, video: ResultEpisode?): Boolean = try {
        shouldShow(context, video)
    } catch (failure: Throwable) {
        if (failure is VirtualMachineError || failure is ThreadDeath) throw failure
        Observability.event("cloudstream", "action-visibility-failure", "WARN", code = failure.javaClass.simpleName)
        false
    }

    abstract suspend fun runAction(context: Context?, video: ResultEpisode, result: LinkLoadingResult, index: Int?)

    fun runActionSafe(context: Context?, video: ResultEpisode, result: LinkLoadingResult, index: Int?) =
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                runAction(context, video, result, index)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                if (failure is VirtualMachineError || failure is ThreadDeath) throw failure
                Observability.event("cloudstream", "action-execution-failure", "WARN", code = failure.javaClass.simpleName)
                CommonActivity.showToast(failure.message ?: "CloudStream extension action failed")
            }
        }.also { job -> if (NativeExtensionOwnership.track(javaClass.classLoader, job)) job.start() }
}
