// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.downloads

import java.net.InetAddress
import java.net.ServerSocket
import java.util.Locale
import kotlin.concurrent.thread
import mozilla.components.concept.fetch.Client
import mozilla.components.concept.fetch.MutableHeaders
import mozilla.components.concept.fetch.Request
import mozilla.components.concept.fetch.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JianDownloadClientTest {
    private fun gecko(status: Int) = object : Client() {
        override fun fetch(request: Request) = Response(request.url, status, MutableHeaders(),
            Response.Body("gecko".byteInputStream()))
    }
    private class Server : AutoCloseable {
        private val socket = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 5000 }
        private var worker: Thread? = null
        private var failure: Throwable? = null
        fun url(path: String) = "http://127.0.0.1:${socket.localPort}$path"
        fun respond(status: Int = 200, location: String? = null, received: (String, Map<String, String>) -> Unit) {
            worker = thread(isDaemon = true) {
                try {
                    socket.accept().use { client ->
                        client.soTimeout = 5000
                        val input = client.getInputStream().bufferedReader()
                        val request = requireNotNull(input.readLine())
                        val headers = linkedMapOf<String, String>()
                        while (true) {
                            val line = input.readLine()?.takeIf { it.isNotEmpty() } ?: break
                            headers[line.substringBefore(':').lowercase(Locale.ROOT)] = line.substringAfter(':').trim()
                        }
                        received(request, headers)
                        val response = "HTTP/1.1 $status Test\r\nContent-Length: 4\r\nConnection: close\r\n" +
                            (location?.let { "Location: $it\r\n" } ?: "") + "\r\ndata"
                        client.getOutputStream().write(response.toByteArray())
                    }
                } catch (error: Throwable) { failure = error }
            }
        }
        override fun close() {
            worker?.join(5500)
            socket.close()
            failure?.let { throw AssertionError("HTTP fixture failed", it) }
        }
    }

    @Test fun publicForbiddenRetryPreservesRawQueryRangeAndSourceWithoutCredentials() {
        val host = Server()
        var source: String? = null
        var query: String? = null
        var range: String? = null
        var cookie: String? = null
        var authorization: String? = null
        host.respond(206) { requestLine, headers ->
            source = headers["referer"]
            query = requestLine.substringAfter('?').substringBefore(' ')
            range = headers["range"]
            cookie = headers["cookie"]
            authorization = headers["authorization"]
        }
        try {
            val headers = MutableHeaders("Range" to "bytes=4-", "If-Range" to "\"one\"",
                "Cookie" to "session=secret", "Authorization" to "Bearer secret")
            val request = Request(host.url("/media?ticket=a%2Fb"), headers = headers,
                referrerUrl = host.url("/watch"))
            JianDownloadClient(gecko(403)).fetch(request).use {
                assertEquals(206, it.status)
                assertEquals("data", it.body.string())
            }
            assertEquals(host.url("/watch"), source)
            assertEquals("ticket=a%2Fb", query)
            assertEquals("bytes=4-", range)
            assertNull(cookie)
            assertNull(authorization)
        } finally { host.close() }
    }

    @Test fun redirectToAnotherOriginDropsTheCapturedSource() {
        val first = Server()
        val second = Server()
        var source: String? = "not called"
        second.respond { _, headers ->
            source = headers["referer"]
        }
        first.respond(302, second.url("/media")) { _, _ -> }
        try {
            JianDownloadClient(gecko(403)).fetch(Request(first.url("/media"), referrerUrl = first.url("/watch"))).use {
                assertEquals(200, it.status)
                assertEquals("data", it.body.string())
            }
            assertNull(source)
        } finally { first.close(); second.close() }
    }

    @Test fun privateMissingSourceAndOtherStatusKeepGeckoResponse() {
        listOf(
            403 to Request("https://invalid.test/media", referrerUrl = "https://invalid.test/watch", private = true),
            403 to Request("https://invalid.test/media"),
            200 to Request("https://invalid.test/media", referrerUrl = "https://invalid.test/watch"),
            401 to Request("https://invalid.test/media", referrerUrl = "https://invalid.test/watch"),
            403 to Request("https://invalid.test/media", referrerUrl = "https://invalid.test/watch", useOhttp = true),
        ).forEach { (status, request) ->
            JianDownloadClient(gecko(status)).fetch(request).use {
                assertEquals(status, it.status)
                assertEquals("gecko", it.body.string())
            }
        }
    }
}
