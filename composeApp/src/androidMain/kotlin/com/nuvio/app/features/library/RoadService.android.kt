package com.nuvio.app.features.library

import com.nuvio.app.core.network.*
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

private val roads by lazy { OkHttpClient.Builder().callTimeout(25,TimeUnit.SECONDS)
    .followRedirects(false).retryOnConnectionFailure(false).build() }

internal actual suspend fun roadRequest(path:String, payload:String?):String = withContext(Dispatchers.IO) {
    val own=path.matches(Regex("/own/[0-9]+(/my-[a-z0-9-]{1,36})?"))
    val request=Request.Builder().url("https://nuvioone-roads.zoga2o3.workers.dev/v1"+if(own) path else "/maps"+path)
    if(payload!=null || own) {
        require((path.isEmpty() || own) && (payload?.length ?: 0)<=512000)
        val server=ServerConfigurationRepository.active.value
        require(!server.isCustom && server.backendUrl.trimEnd('/')=="https://api.nuvio.tv")
        val session=requireNotNull(SupabaseProvider.client.auth.currentSessionOrNull())
        require(session.user!=null && ServerConfigurationRepository.active.value==server)
        request.header("Authorization","Bearer "+session.accessToken).header("apikey",server.publishableKey)
        if(payload!=null) request.method(if(own) "PUT" else "POST",payload.toRequestBody("application/json".toMediaType()))
    }
    roads.newCall(request.build()).execute().use {
        check(it.isSuccessful)
        val source=requireNotNull(it.body).source()
        check(!source.request(1048577))
        source.readUtf8()
    }
}
