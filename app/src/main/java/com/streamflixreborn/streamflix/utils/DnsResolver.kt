package com.streamflixreborn.streamflix.utils

import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import java.net.InetAddress

object DnsResolver : Dns {
    private var client: OkHttpClient = OkHttpClient.Builder()
        .readTimeout(30, TimeUnit.SECONDS)
        .connectTimeout(30, TimeUnit.SECONDS)
        .build()

    private var _url: String = UserPreferences.dohProviderUrl
    private var _internalDoh: Dns = buildDoh(_url)

    override fun lookup(hostname: String): List<InetAddress> {
        return try {
            val addresses = _internalDoh.lookup(hostname)
            addresses
        } catch (e: Exception) {
            if (_internalDoh === Dns.SYSTEM) {
                throw e
            }

            val fallbackAddresses = Dns.SYSTEM.lookup(hostname)
            fallbackAddresses
        }
    }

    val doh: Dns get() = this

    @Synchronized
    fun setDnsUrl(newUrl: String) {
        if (newUrl != _url) {
            _url = newUrl
            _internalDoh = buildDoh(_url)
        } else {
        }
    }

    @Synchronized
    private fun buildDoh(url: String): Dns {
        return if (url.isNotEmpty()) {
            try {
                DnsOverHttps.Builder()
                    .client(client)
                    .url(url.toHttpUrl())
                    .build()
            } catch (e: Exception) {
                Dns.SYSTEM
            }
        } else {
            Dns.SYSTEM
        }
    }
}
