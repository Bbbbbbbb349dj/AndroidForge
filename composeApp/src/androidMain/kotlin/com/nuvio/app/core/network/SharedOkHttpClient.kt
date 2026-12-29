package com.nuvio.app.core.network

import okhttp3.OkHttpClient

internal object SharedOkHttpClient {
    val base: OkHttpClient by lazy { OkHttpClient.Builder().eventListenerFactory(com.nuvio.app.core.diagnostics.DiagnosticNetworkListener.factory("shared")).dns(NuvioDns).addInterceptor(MediaRequestContextInterceptor()).addInterceptor(ContextResponseCacheInterceptor()).addInterceptor(MediaServerBackoffInterceptor()).addInterceptor(MediaSchedulingInterceptor()).build() }
}
