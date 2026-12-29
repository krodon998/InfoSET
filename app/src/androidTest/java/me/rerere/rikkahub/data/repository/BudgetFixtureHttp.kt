package me.rerere.rikkahub.data.repository

import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

/** Hard budget certification requires a recognized upper-bound route. This
 * test client never connects to that upstream: only the exact synthetic
 * credential and exact URL can be redirected to the local listener. */
internal fun budgetFixtureClient(port: Int): OkHttpClient = OkHttpClient.Builder()
    .proxy(Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
    .retryOnConnectionFailure(false).readTimeout(100, TimeUnit.SECONDS)
    .dns(object : okhttp3.Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            if (hostname != "127.0.0.1") throw UnknownHostException("External DNS disabled")
            return listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
        }
    }).addInterceptor { chain ->
        val request = chain.request()
        check(request.method == "POST" && request.url.toString() == "https://api.deepseek.com/v1/chat/completions")
        check(request.header("Authorization") == "Bearer synthetic-fixture")
        chain.proceed(request.newBuilder().url("http://127.0.0.1:$port/v1/chat/completions").build())
    }.build()
