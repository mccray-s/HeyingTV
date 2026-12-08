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
    private val page = """<form data-form="{{PHONE_SETUP_FORM}}" method=post></form>"""

    @Test fun servesTheFormAndAllowsRetryUntilSuccessfulLogin() = runBlocking {
        withTimeout(6_000) {
            val ready = CompletableDeferred<String>()
            val server = async {
                servePhoneSetup("127.0.0.1", page, PhoneSetupForm.Login, 5_000, onReady = { ready.complete(it) }) { fields ->
                    assertEquals("emby.example", fields.host)
                    assertEquals("8920", fields.port)
                    assertTrue(fields.useHttps)
                    assertEquals("/proxy/emby", fields.path)
                    assertEquals("访客", fields.username)
                    if (fields.password == " p+&密 ") PhoneSetupResult.Accepted("登录成功")
                    else PhoneSetupResult.Rejected("账号密码错误")
                }
            }
            val url = ready.await()
            val wrongLink = url.toHttpUrl().newBuilder().encodedPath("/stale").build().toString()
            assertEquals(404, request(wrongLink).first)
            assertEquals(200 to page.replace("{{PHONE_SETUP_FORM}}", "login"), request(url))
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
                servePhoneSetup("127.0.0.1", page, PhoneSetupForm.Assrt, 1_200, onReady = { ready.complete(it) }) {
                    error("No form was submitted")
                }
            }
            val url = ready.await()
            assertFalse(server.await())
            assertClosed(url)
        }
    }

    @Test fun loginCommittedAtExpiryCompletesTheSessionWithoutLeavingAListener() = runBlocking {
        withTimeout(5_000) {
            val ready = CompletableDeferred<String>()
            val finalizing = CompletableDeferred<Unit>()
            val committed = CompletableDeferred<Unit>()
            val server = async {
                servePhoneSetup("127.0.0.1", page, PhoneSetupForm.Login, 1_500,
                    onReady = { ready.complete(it) }, wasCommitted = { committed.isCompleted }) {
                    finalizing.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        // signIn can finish its non-cancellable local commit after the QR deadline.
                        committed.complete(Unit)
                    }
                }
            }
            val url = ready.await()
            val pending = async {
                try { request(url, password = "valid").first } catch (_: IOException) { null }
            }
            finalizing.await()
            assertTrue(server.await())
            assertTrue(pending.await() in setOf(null, 404))
            assertClosed(url)
        }
    }

    @Test fun rejectsConcurrentSubmissionAndCancelsLoginWhenClosed() = runBlocking {
        withTimeout(6_000) {
            val ready = CompletableDeferred<String>()
            val authenticating = CompletableDeferred<Unit>()
            val cancelled = CompletableDeferred<Unit>()
            val server = async {
                servePhoneSetup("127.0.0.1", page, PhoneSetupForm.Login, 5_000, onReady = { ready.complete(it) }) {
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

    @Test fun subtitleQrIsBoundToTheChosenSourceAndCompletesOnlyOnce() = runBlocking {
        withTimeout(6_000) {
            for (form in listOf(PhoneSetupForm.Assrt, PhoneSetupForm.OpenSubtitles)) {
                val ready = CompletableDeferred<String>()
                val draft = CompletableDeferred<String>()
                val server = async {
                    servePhoneSetup("127.0.0.1", page, form, 2_000, onReady = { ready.complete(it) }) {
                        check(draft.complete(it))
                        PhoneSetupResult.Accepted("已回填")
                    }
                }
                val url = ready.await()
                val wrongForm = if (form == PhoneSetupForm.Assrt) "opensubtitles" else "assrt"
                val validBody = FormBody.Builder().add("form", form.id).add("credential", "  key+&=TV  ").build()
                assertEquals(200 to page.replace("{{PHONE_SETUP_FORM}}", form.id), request(url))
                assertEquals(422, request(url, body = FormBody.Builder().add("form", wrongForm).add("credential", "wrong").build()).first)
                assertEquals(422, request(url, body = FormBody.Builder().add("form", form.id).add("credential", "not allowed").build()).first)
                assertEquals(403, request(url, body = validBody, origin = "http://example.test").first)
                val origin = url.substringBeforeLast('/')
                val (code, response) = request(url, body = validBody, origin = origin)
                assertEquals(200, code)
                assertFalse(response.contains("key+&=TV"))
                assertEquals("key+&=TV", draft.await())
                assertTrue(server.await())
                assertClosed(url)
            }
        }
    }

    @Test fun danmakuRejectsInvalidAddressAndPreservesTheProxyAndTokenPath() = runBlocking {
        withTimeout(5_000) {
            val ready = CompletableDeferred<String>()
            val draft = CompletableDeferred<PhoneDanmakuFields>()
            val server = async {
                servePhoneSetup("127.0.0.1", page, PhoneSetupForm.Danmaku, 3_000, onReady = { ready.complete(it) }) {
                    check(draft.complete(it))
                    PhoneSetupResult.Accepted("已回填")
                }
            }
            val url = ready.await()
            fun body(address: String) = FormBody.Builder().add("form", "danmaku").add("name", "  自用弹幕  ")
                .add("url", address).build()
            assertEquals(422, request(url, body = body("file:///not-a-server")).first)
            assertFalse(draft.isCompleted)
            val endpoint = "https://example.test/proxy/token%2Bkeep"
            assertEquals(200, request(url, body = body("$endpoint/")).first)
            val fields = draft.await()
            assertEquals("自用弹幕", fields.name)
            assertEquals("$endpoint/", fields.url)
            assertTrue(server.await())
            assertClosed(url)
        }
    }

    private suspend fun request(url: String, password: String? = null, body: FormBody? = null, origin: String? = null): Pair<Int, String> = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url)
        if (origin != null) request.header("Origin", origin)
        val post = body ?: password?.let { FormBody.Builder().add("form", "login").add("host", "emby.example").add("port", "8920")
            .add("useHttps", "true").add("path", "/proxy/emby").add("username", "访客").add("password", it).build() }
        if (post != null) request.post(post)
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
