// Native CloudStream action ABI, adapted from upstream 3496e5f (GPL-3.0).
package com.lagradost.cloudstream3.actions

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.lagradost.cloudstream3.CommonActivity
import com.lagradost.cloudstream3.ui.result.LinkLoadingResult
import com.lagradost.cloudstream3.ui.result.ResultEpisode
import com.lagradost.cloudstream3.utils.AppContextUtils.isAppInstalled
import com.lagradost.cloudstream3.utils.UiText
import com.lagradost.cloudstream3.utils.txt
import com.nuvio.app.core.diagnostics.Observability
import com.nuvio.app.features.cloudstream.NativeActionInvocation

/** A native action may report progress only while its own result is being
 * delivered. Never consult a global last_opened entry from a different profile. */
fun updateDurationAndPosition(position: Long, duration: Long) {
    NativeActionInvocation.reportProgress(position, duration)
}

/** Nuvio's source action menu explicitly supplies exactly one selected source. */
fun makeTempM3U8Intent(context: Context, intent: Intent, result: LinkLoadingResult) {
    require(result.links.size == 1) { "Choose one source in Nuvio before opening an external player" }
    intent.setDataAndType(Uri.parse(result.links.single().url), "video/*")
}

abstract class OpenInAppAction(
    open val appName: UiText,
    open val packageName: String,
    private val intentClass: String? = null,
    private val action: String = Intent.ACTION_VIEW,
) : VideoClickAction() {
    override val name: UiText
        get() = txt("Play in " + (appName.asStringNull(CommonActivity.activity) ?: packageName))
    override val isPlayer: Boolean = true

    override fun shouldShow(context: Context?, video: ResultEpisode?): Boolean =
        context?.isAppInstalled(packageName) == true

    override suspend fun runAction(context: Context?, video: ResultEpisode, result: LinkLoadingResult, index: Int?) {
        val activityContext = context ?: error("No foreground Activity")
        val intent = Intent(action).setPackage(packageName)
        intentClass?.let { intent.component = ComponentName(packageName, it) }
        putExtra(activityContext, intent, video, result, index)
        launchResult(intent)
    }

    abstract suspend fun putExtra(context: Context, intent: Intent, video: ResultEpisode, result: LinkLoadingResult, index: Int?)
    abstract fun onResult(activity: Activity, intent: Intent?)

    fun onResultSafe(activity: Activity, intent: Intent?) {
        try {
            onResult(activity, intent)
        } catch (failure: Throwable) {
            if (failure is VirtualMachineError || failure is ThreadDeath) throw failure
            Observability.event("cloudstream", "native-external-player-callback-failed", "WARN",
                code = failure.javaClass.simpleName)
        }
    }
}
