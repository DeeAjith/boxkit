package com.x9.remote

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper

/**
 * Finds the TV on the Wi-Fi without its IP: the BoxKit receiver in the TV launcher announces itself over mDNS as
 * `_x9remote._tcp`. ponytail: takes the first one it hears; add a chooser if a second TV runs the receiver.
 */
class TvFinder(ctx: Context) {
    private val nsd = ctx.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val main = Handler(Looper.getMainLooper())
    private var listener: NsdManager.DiscoveryListener? = null
    private var done: ((String?) -> Unit)? = null

    /** Calls [found] once on the main thread: the TV's IP, or null after [timeoutMs] with nothing heard. */
    fun find(timeoutMs: Long = 8000, found: (String?) -> Unit) {
        stop()
        done = found
        val l = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(s: NsdServiceInfo) {
                @Suppress("DEPRECATION")   // resolveService is fine on every Android this app runs on
                nsd.resolveService(s, object : NsdManager.ResolveListener {
                    override fun onServiceResolved(r: NsdServiceInfo) { r.host?.hostAddress?.let { ip -> main.post { finish(ip) } } }
                    override fun onResolveFailed(r: NsdServiceInfo, code: Int) {}
                })
            }
            override fun onServiceLost(s: NsdServiceInfo) {}
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, code: Int) { main.post { finish(null) } }
            override fun onStopDiscoveryFailed(type: String, code: Int) {}
        }
        listener = l
        nsd.discoverServices("_x9remote._tcp", NsdManager.PROTOCOL_DNS_SD, l)
        main.postDelayed({ finish(null) }, timeoutMs)
    }

    private fun finish(ip: String?) {
        val cb = done ?: return
        done = null
        stop()
        cb(ip)
    }

    fun stop() {
        main.removeCallbacksAndMessages(null)
        listener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        listener = null
    }
}
