package com.directgames.core

import android.content.Context
import android.net.ConnectivityManager
import java.io.File
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** What a game's Windows is told about the network, because Android hides it from Wine (wine/fixes.py). */
object Net {
    private val far = listOf("2606:4700:4700::1111", "2001:4860:4860::8888")
    private var last: Pair<Long, Boolean>? = null

    /** An address of the internet, not one of the home network only. */
    internal fun outside(a: InetAddress) = a is Inet6Address && a.address[0].toInt() and 0xe0 == 0x20

    /** Whether one of [places] answers within [ms]. */
    internal fun answers(places: List<InetSocketAddress>, ms: Int): Boolean {
        val yes = CountDownLatch(1); val all = CountDownLatch(places.size)
        for (p in places) thread(isDaemon = true) { if (runCatching { Socket().use { it.connect(p, ms) } }.isSuccess) yes.countDown(); all.countDown() }
        val end = System.nanoTime() + ms * 1_000_000L
        while (System.nanoTime() < end && all.count > 0) if (yes.await(20, TimeUnit.MILLISECONDS)) return true
        return yes.count == 0L
    }

    fun environment(context: Context): Map<String, String> = runCatching {
        val m = context.getSystemService(ConnectivityManager::class.java)
        val now = m.activeNetwork ?: return emptyMap()
        val l = m.getLinkProperties(now) ?: return emptyMap()
        buildMap {
            val ways = l.routes.filter { it.isDefaultRoute }.mapNotNull { it.gateway }
            ways.firstOrNull { it is Inet4Address && !it.isAnyLocalAddress }?.hostAddress?.let { put("DG_GATEWAY", it) }
            ways.firstOrNull { it is Inet6Address && !it.isAnyLocalAddress }?.hostAddress?.let { put("DG_GATEWAY6", it.substringBefore('%')) }
            // Some networks give out IPv6 addresses that lead nowhere; asked once for each network.
            if (l.linkAddresses.any { outside(it.address) } && l.linkAddresses.any { it.address is Inet4Address }) {
                val dead = last?.takeIf { it.first == now.networkHandle }?.second ?: (!answers(far.map { InetSocketAddress(it, 443) }, 1500)).also { last = now.networkHandle to it }
                if (dead) put("DG_IPV4", "1")
            }
        }
    }.getOrDefault(emptyMap())

    /** Names are looked up as IPv4 only (native/extra/net4.c). */
    fun preload(env: Map<String, String>, libraries: () -> File = { Paths.libraries }): Map<String, String> =
        if (env["DG_IPV4"] == "1") mapOf("LD_PRELOAD" to listOfNotNull(env["LD_PRELOAD"], File(libraries(), "libdgnet4.so").path).joinToString(":")) else emptyMap()
}
