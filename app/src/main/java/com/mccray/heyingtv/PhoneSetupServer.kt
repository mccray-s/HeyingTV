package com.mccray.heyingtv

import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.URLDecoder
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

internal class PhoneLoginFields(
    val host: String,
    val port: String,
    val useHttps: Boolean,
    val path: String,
    val username: String,
    val password: String,
)

internal sealed interface PhoneLoginResult {
    data class Accepted(val message: String) : PhoneLoginResult
    data class Rejected(val message: String) : PhoneLoginResult
    data object Busy : PhoneLoginResult
}

/** true 为登录成功且手机端响应已写出；false 为会话过期。取消调用会关掉监听并取消未完成的登录。 */
internal suspend fun servePhoneSetup(
    address: String,
    page: ByteArray,
    lifetimeMs: Long,
    onReady: suspend (String) -> Unit,
    onLogin: suspend (PhoneLoginFields) -> PhoneLoginResult,
): Boolean = withTimeoutOrNull(lifetimeMs) {
    withContext(Dispatchers.IO) {
        val sessionScope = this
        val responseSent = CompletableDeferred<Unit>()
        val server = PhoneSetupServer(address, page, { fields ->
            sessionScope.async { onLogin(fields) }.await()
        }) { responseSent.complete(Unit) }
        try {
            server.start()
            onReady(server.url)
            responseSent.await()
        } finally {
            server.stop()
        }
    }
    true
} ?: false

private class PhoneSetupServer(
    private val address: String,
    private val page: ByteArray,
    private val onLogin: suspend (PhoneLoginFields) -> PhoneLoginResult,
    private val onAcceptedResponseSent: () -> Unit,
) : NanoHTTPD(address, 0) {
    private val sessionPath = "/${UUID.randomUUID()}"
    private val submitting = AtomicBoolean()
    val url get() = "http://$address:$listeningPort$sessionPath"

    override fun serve(session: IHTTPSession): Response {
        if (session.uri != sessionPath) return reply(Response.Status.NOT_FOUND, "扫码会话已失效，请重新扫码。")
        return when (session.method) {
            Method.GET -> newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", page.inputStream(), page.size.toLong())
                .withoutCache()
            Method.POST -> submit(session)
            else -> reply(Response.Status.METHOD_NOT_ALLOWED, "不支持此请求。")
        }
    }

    private fun submit(session: IHTTPSession): Response {
        if (!submitting.compareAndSet(false, true)) return reply(Response.Status.CONFLICT, "电视正在登录，请稍候。")
        var accepted = false
        try {
            val fields = try {
                readForm(session)
            } catch (_: IOException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            } ?: return reply(Unprocessable, "表单格式无效，请重新提交。")

            return when (val result = runBlocking { onLogin(fields) }) {
                is PhoneLoginResult.Accepted -> {
                    accepted = true
                    reply(Response.Status.OK, result.message, onAcceptedResponseSent)
                }
                is PhoneLoginResult.Rejected -> reply(Unprocessable, result.message)
                PhoneLoginResult.Busy -> reply(Response.Status.CONFLICT, "电视正在登录，请稍候。")
            }
        } catch (_: CancellationException) {
            return reply(Response.Status.NOT_FOUND, "扫码会话已失效，请重新扫码。")
        } finally {
            if (!accepted) submitting.set(false)
        }
    }

    private fun readForm(session: IHTTPSession): PhoneLoginFields? {
        if (session.headers["content-type"]?.substringBefore(';')?.trim()
                ?.equals("application/x-www-form-urlencoded", ignoreCase = true) != true) return null
        val length = session.headers["content-length"]?.toIntOrNull()?.takeIf { it in 1..16_384 } ?: return null
        val body = ByteArray(length)
        DataInputStream(session.inputStream).readFully(body)
        val values = mutableMapOf<String, String>()
        for (pair in body.toString(Charsets.UTF_8).split('&')) {
            val split = pair.indexOf('=')
            if (split < 0) return null
            val name = URLDecoder.decode(pair.substring(0, split), "UTF-8")
            val value = URLDecoder.decode(pair.substring(split + 1), "UTF-8")
            if (values.put(name, value) != null) return null
        }
        return PhoneLoginFields(
            values["host"].orEmpty(), values["port"].orEmpty(), values["useHttps"] == "true",
            values["path"].orEmpty(), values["username"].orEmpty(), values["password"].orEmpty(),
        )
    }

    private fun reply(status: Response.IStatus, message: String, afterSend: (() -> Unit)? = null): Response {
        val payload = JSONObject().put("success", afterSend != null).put("message", message).toString()
        val mime = "application/json; charset=utf-8"
        if (afterSend == null) return newFixedLengthResponse(status, mime, payload).withoutCache()
        val bytes = payload.toByteArray(Charsets.UTF_8)
        return object : Response(status, mime, bytes.inputStream(), bytes.size.toLong()) {
            override fun send(outputStream: OutputStream) {
                try {
                    super.send(outputStream)
                } finally {
                    afterSend()
                }
            }
        }.withoutCache()
    }

    private fun Response.withoutCache() = apply {
        closeConnection(true)
        addHeader("Cache-Control", "no-store")
        addHeader("Referrer-Policy", "no-referrer")
    }

    private object Unprocessable : Response.IStatus {
        override fun getRequestStatus() = 422
        override fun getDescription() = "422 Unprocessable Entity"
    }
}
