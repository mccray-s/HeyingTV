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

internal class PhoneDanmakuFields(val name: String, val url: String)

internal class PhoneSetupForm<T : Any> private constructor(val id: String, val parse: (Map<String, String>) -> T?) {
    companion object {
        val Login = PhoneSetupForm("login") { values ->
            PhoneLoginFields(values["host"].orEmpty(), values["port"].orEmpty(), values["useHttps"] == "true",
                values["path"].orEmpty(), values["username"].orEmpty(), values["password"].orEmpty())
        }
        val Assrt = PhoneSetupForm("assrt", ::readCredential)
        val OpenSubtitles = PhoneSetupForm("opensubtitles", ::readCredential)
        val Danmaku = PhoneSetupForm("danmaku") { values ->
            values["url"]?.takeIf { it.length <= 2048 }?.let(::normalizeDanmakuUrl)
                ?.let { url -> PhoneDanmakuFields(values["name"].orEmpty().trim().take(40), url) }
        }

        private fun readCredential(values: Map<String, String>): String? =
            normalizeSubtitleCredential(values["credential"].orEmpty()).ifEmpty { null }
    }
}

internal sealed interface PhoneSetupResult {
    data class Accepted(val message: String) : PhoneSetupResult
    data class Rejected(val message: String) : PhoneSetupResult
    data object Busy : PhoneSetupResult
}

/** 到期仍可识别已提交的业务结果；取消时关闭监听和未提交的请求。 */
internal suspend fun <T : Any> servePhoneSetup(
    address: String,
    page: String,
    form: PhoneSetupForm<T>,
    lifetimeMs: Long,
    onReady: suspend (String) -> Unit,
    wasCommitted: () -> Boolean = { false },
    onSubmit: suspend (T) -> PhoneSetupResult,
): Boolean = withTimeoutOrNull(lifetimeMs) {
    withContext(Dispatchers.IO) {
        val sessionScope = this
        val responseSent = CompletableDeferred<Unit>()
        val html = page.replace("{{PHONE_SETUP_FORM}}", form.id).toByteArray(Charsets.UTF_8)
        val server = PhoneSetupServer(address, html, form.id, { values ->
            val fields = form.parse(values) ?: return@PhoneSetupServer PhoneSetupResult.Rejected("请检查填写内容后重试。")
            sessionScope.async { onSubmit(fields) }.await()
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
} ?: wasCommitted()

private class PhoneSetupServer(
    private val address: String,
    private val page: ByteArray,
    private val form: String,
    private val onSubmit: suspend (Map<String, String>) -> PhoneSetupResult,
    private val onAcceptedResponseSent: () -> Unit,
) : NanoHTTPD(address, 0) {
    private val sessionPath = "/${UUID.randomUUID()}"
    private val submitting = AtomicBoolean()
    private val origin get() = "http://$address:$listeningPort"
    val url get() = origin + sessionPath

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
        if (session.headers["origin"]?.let { it != origin } == true) {
            return reply(Response.Status.FORBIDDEN, "请从电视显示的二维码打开表单。")
        }
        if (!submitting.compareAndSet(false, true)) return reply(Response.Status.CONFLICT, "电视正在处理，请稍候。")
        var accepted = false
        try {
            val fields = try {
                readForm(session)
            } catch (_: IOException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            } ?: return reply(Unprocessable, "表单格式无效，请重新提交。")
            if (fields["form"] != form) return reply(Unprocessable, "表单与本次扫码用途不符，请重新扫码。")

            return when (val result = runBlocking { onSubmit(fields) }) {
                is PhoneSetupResult.Accepted -> {
                    accepted = true
                    reply(Response.Status.OK, result.message, onAcceptedResponseSent)
                }
                is PhoneSetupResult.Rejected -> reply(Unprocessable, result.message)
                PhoneSetupResult.Busy -> reply(Response.Status.CONFLICT, "电视正在处理，请稍候。")
            }
        } catch (_: CancellationException) {
            return reply(Response.Status.NOT_FOUND, "扫码会话已失效，请重新扫码。")
        } finally {
            if (!accepted) submitting.set(false)
        }
    }

    private fun readForm(session: IHTTPSession): Map<String, String>? {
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
        return values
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
        addHeader("Referrer-Policy", "same-origin")
        addHeader("Content-Security-Policy", "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'")
    }

    private object Unprocessable : Response.IStatus {
        override fun getRequestStatus() = 422
        override fun getDescription() = "422 Unprocessable Entity"
    }
}
