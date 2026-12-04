package com.mccray.heyingtv

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

class PhoneSetupServerTest {
    private val client = OkHttpClient.Builder().callTimeout(3, TimeUnit.SECONDS).build()
    private val page = "<form method=post></form>"

    @Test fun servesTheFormAndAllowsRetryUntilSuccessfulLogin() = runBlocking {
        withTimeout(6_000) {
            val ready = CompletableDeferred<String>()
            val server = async {
                servePhoneSetup("127.0.0.1", page.toByteArray(), 5_000, onReady = { ready.complete(it) }) { fields ->
                    assertEquals("emby.example", fields.host)
                    assertEquals("8920", fields.port)
                    assertTrue(fields.useHttps)
                    assertEquals("/proxy/emby", fields.path)
                    assertEquals("访客", fields.username)
                    if (fields.password == " p+&密 ") PhoneLoginResult.Accepted("登录成功")
                    else PhoneLoginResult.Rejected("账号密码错误")
                }
            }
            val url = ready.await()
            val wrongLink = url.toHttpUrl().newBuilder().encodedPath("/stale").build().toString()
            assertEquals(404, request(wrongLink).first)
            assertEquals(200 to page, request(url))
            val (failed, error) = request(url, password = "wrong")
            assertEquals(422, failed)
            assertFalse(JSONObject(error).getBoolean("success"))
            assertEquals("账号密码错误", JSONObject(error).getString("message"))
            val (accepted, response) = request(url, password = " p+&密 ")
            assertEquals(200, accepted)
            assertTrue(JSONObject(response).getBoolean("success"))
            assertTrue(server.await())
            assertClosed(url)
        }
    }

    @Test fun expiresWithoutLeavingAListener() = runBlocking {
        withTimeout(5_000) {
            val ready = CompletableDeferred<String>()
            val server = async {
                servePhoneSetup("127.0.0.1", page.toByteArray(), 1_200, onReady = { ready.complete(it) }) {
                    error("No form was submitted")
                }
            }
            val url = ready.await()
            assertFalse(server.await())
            assertClosed(url)
        }
    }

    @Test fun rejectsConcurrentSubmissionAndCancelsLoginWhenClosed() = runBlocking {
        withTimeout(6_000) {
            val ready = CompletableDeferred<String>()
            val authenticating = CompletableDeferred<Unit>()
            val cancelled = CompletableDeferred<Unit>()
            val server = async {
                servePhoneSetup("127.0.0.1", page.toByteArray(), 5_000, onReady = { ready.complete(it) }) {
                    authenticating.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        cancelled.complete(Unit)
                    }
                }
            }
            val url = ready.await()
            val pending = async {
                try { request(url, password = "waiting").first } catch (_: IOException) { null }
            }
            authenticating.await()
            assertEquals(409, request(url, password = "duplicate").first)
            server.cancelAndJoin()
            cancelled.await()
            assertTrue(pending.await() in setOf(null, 404))
            assertClosed(url)
        }
    }

    private suspend fun request(url: String, password: String? = null): Pair<Int, String> = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url)
        if (password != null) request.post(FormBody.Builder().add("host", "emby.example").add("port", "8920")
            .add("useHttps", "true").add("path", "/proxy/emby").add("username", "访客").add("password", password).build())
        client.newCall(request.build()).execute().use { it.code to it.body!!.string() }
    }

    private fun assertClosed(url: String) {
        val endpoint = url.toHttpUrl()
        val connected = try {
            Socket().use { it.connect(InetSocketAddress(endpoint.host, endpoint.port), 500) }
            true
        } catch (_: IOException) {
            false
        }
        assertFalse("The completed session still accepts connections", connected)
    }
}
