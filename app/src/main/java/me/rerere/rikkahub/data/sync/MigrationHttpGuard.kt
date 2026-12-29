package me.rerere.rikkahub.data.sync

import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient

/** Network admission begins before transmit and ends after the response body (including SSE)
 * terminates, not merely at header receipt. Existing streams block a snapshot rather than get
 * cancelled. A new call waits before entering the wire and never submits during capture. */
internal object MigrationHttpGuard {
    private val leases = ConcurrentHashMap<Call, MigrationAdmission.Activity>()

    fun install(builder: OkHttpClient.Builder): OkHttpClient.Builder = builder
        .eventListenerFactory {
            object : EventListener() {
                override fun callEnd(call: Call) { release(call) }
                override fun callFailed(call: Call, ioe: IOException) { release(call) }
            }
        }
        .addInterceptor { chain ->
            val call = chain.call()
            val lease = MigrationActivityGate.enterHttp { call.isCanceled() }
            val previous = leases.putIfAbsent(call, lease)
            if (previous != null) lease.close()
            try { chain.proceed(chain.request()) }
            catch (failure: Throwable) { release(call); throw failure }
        }

    private fun release(call: Call) { leases.remove(call)?.close() }
}

internal fun OkHttpClient.Builder.withMigrationGuard(): OkHttpClient.Builder = MigrationHttpGuard.install(this)
