// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.downloads

import java.io.IOException
import java.util.concurrent.TimeUnit
import mozilla.components.concept.fetch.Client
import mozilla.components.concept.fetch.MutableHeaders
import mozilla.components.concept.fetch.Request
import mozilla.components.concept.fetch.Response
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request as HttpRequest

/** Keep Gecko cookies and networking first; retry a public 403 with the captured Referer. */
internal class JianDownloadClient(private val gecko: Client) : Client() {
    private val direct by lazy {
        OkHttpClient.Builder().cookieJar(CookieJar.NO_COOKIES)
            .followRedirects(false).followSslRedirects(false)
            .connectTimeout(30, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    }

    override fun fetch(request: Request): Response {
        val response = gecko.fetch(request)
        val referrer = request.referrerUrl?.let { JianDownloadHandoff.publicUrl(it, request.private) }
        if (response.status != 403 || request.private || request.useOhttp || request.method != Request.Method.GET ||
            referrer == null || JianDownloadHandoff.publicUrl(request.url, false) == null) return response
        response.close()
        var url = request.url
        var referer: String? = referrer
        repeat(6) { attempt ->
            val builder = HttpRequest.Builder().url(url).get().header("Accept-Encoding", "identity")
            // Only download transport headers cross to the cookie-free retry client.
            request.headers?.forEach {
                if (it.name.lowercase() in setOf("range", "if-range", "accept-encoding", "user-agent")) {
                    builder.header(it.name, it.value)
                }
            }
            referer?.let { builder.header("Referer", it) }
            val fetched = direct.newCall(builder.build()).execute()
            val next = fetched.header("Location")?.let { fetched.request.url.resolve(it) }
            if (request.redirect == Request.Redirect.FOLLOW && fetched.code in REDIRECTS && next != null) {
                val previous = fetched.request.url
                fetched.close()
                if (attempt == 5) throw IOException("Too many download redirects")
                if (next.scheme != previous.scheme || next.host != previous.host || next.port != previous.port) referer = null
                url = next.toString()
            } else {
                val body = fetched.body
                if (body == null) { fetched.close(); throw IOException("Missing download body") }
                val headers = MutableHeaders()
                fetched.headers.forEach { (name, value) -> headers.append(name, value) }
                return Response(fetched.request.url.toString(), fetched.code, headers,
                    Response.Body(body.byteStream(), fetched.header("Content-Type")))
            }
        }
        throw IOException("Too many download redirects")
    }

    private companion object { val REDIRECTS = setOf(301, 302, 303, 307, 308) }
}
