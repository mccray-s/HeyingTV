package com.mccray.heyingtv

import java.io.EOFException
import java.io.IOException
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.Timeout
import okio.buffer

/** A cache generation must be abandoned, not retried against its existing disk spans. */
internal class PlaybackRangeChanged : IOException("媒体来源已变化，无法继续使用预读数据")

/** An optional block cannot be filled exactly; existing verified playback remains valid. */
internal class PlaybackPrefetchRejected : IOException("媒体来源不支持此预读范围")

/** One progressive resource. Redirect targets and validators are deliberately memory-only. */
internal class PlaybackRangeTransport(private val origin: HttpUrl, client: OkHttpClient) {
    private data class Identity(val url: HttpUrl, val etag: String, val total: Long)
    private data class Span(val start: Long, val end: Long?)
    private data class Admission(val identity: Identity?, val span: Span?, val strict: Boolean, val background: Background?)
    private data class Target(val url: HttpUrl, val etag: String)

    private val lock = Any()
    private var identity: Identity? = null
    private var confirmed = false
    private var disabled = false
    private val transport = client.newBuilder().addNetworkInterceptor { chain ->
        val request = chain.request()
        val target = request.tag(Target::class.java)
        // Never put If-Range on the outer request: both OkHttp and our scoped client's
        // redirect loop may copy outer headers. This header exists for one exchange only.
        val builder = request.newBuilder().removeHeader("If-Range")
        if (target != null && request.url == target.url && request.header("Range") != null) {
            builder.header("If-Range", target.etag)
        }
        chain.proceed(builder.build())
    }.build()

    val length: Long? get() = synchronized(lock) { if (disabled) null else identity?.total }
    val usable: Boolean get() = synchronized(lock) { !disabled }
    val playback: Call.Factory = Call.Factory { request ->
        if (request.url != origin) client.newCall(request) else create(request, null)
    }

    fun background(maxBytes: Long): Background = Background(maxBytes.coerceAtLeast(0))

    fun invalidate() { synchronized(lock) { disabled = true } }

    internal inner class Background internal constructor(private val maximum: Long) : Call.Factory {
        private val calls = mutableSetOf<Call>()
        private var canceled = false
        private var consumed = 0L
        private var reserved = 0L

        override fun newCall(request: Request): Call = create(request, this)

        fun cancel() {
            val pending = synchronized(this) { canceled = true; calls.toList() }
            pending.forEach(Call::cancel)
        }

        internal fun admit(size: Long): Boolean = synchronized(this) {
            !canceled && size > 0 && size <= maximum - consumed - reserved
        }

        internal fun register(call: Call) {
            val stop = synchronized(this) { if (canceled) true else { calls.add(call); false } }
            if (stop) call.cancel()
        }

        internal fun release(call: Call) { synchronized(this) { calls.remove(call) } }

        internal fun reserve(count: Long): Long = synchronized(this) {
            if (canceled) throw unavailable()
            minOf(count, maximum - consumed - reserved).also {
                if (it <= 0) throw unavailable()
                reserved += it
            }
        }

        internal fun account(reservation: Long, read: Long) { synchronized(this) {
            reserved -= reservation
            if (read > 0) consumed += read
        } }
    }

    private fun create(request: Request, background: Background?): Call {
        val admission: Admission
        val outgoing: Request
        synchronized(lock) {
            val range = request.header("Range")?.let(::parseRange)
            val known = identity
            if (background != null) {
                val end = range?.end
                if (disabled || request.url != origin || request.method != "GET" ||
                    range == null || end == null || (known != null && range.start >= known.total) ||
                    !background.admit(end - range.start + 1)) return RejectedCall(request)
            }
            val strict = background != null || confirmed
            if (strict && (disabled || (known == null && background == null) || request.method != "GET" ||
                    (request.header("Range") != null && range == null))) return RejectedCall(request, true)
            admission = Admission(known, range, strict, background)
            outgoing = request.newBuilder().apply {
                if (known != null && strict) {
                    url(known.url)
                    tag(Target::class.java, Target(known.url, known.etag))
                }
                // Explicit identity prevents transparent gzip from hiding Content-Encoding.
                header("Accept-Encoding", "identity")
                removeHeader("If-Range")
                if (strict && range == null) header("Range", "bytes=0-")
            }.build()
        }
        return CheckedCall(request, transport.newCall(outgoing), admission)
    }

    private fun inspect(response: Response, admission: Admission): Response {
        // A stalled origin isn't evidence of a different representation. Preserve verified spans.
        if (response.code == 408 || response.code == 429 || response.code in 500..599) {
            if (admission.background == null) return response
            response.close()
            throw unavailable()
        }
        synchronized(lock) {
            val previous = admission.identity ?: identity
            val body = response.body
            val total: Long?
            val contentRange = response.header("Content-Range")
            val match = contentRange?.let { RANGE_RESPONSE.matchEntire(it) }
            val start = match?.groupValues?.get(1)?.toLongOrNull()
            val end = match?.groupValues?.get(2)?.toLongOrNull()
            val coding = response.header("Content-Encoding")
            val identityCoding = coding == null || coding.equals("identity", true)
            total = if (response.code == 200 && identityCoding) response.header("Content-Length")?.toLongOrNull()
                else match?.groupValues?.get(3)?.toLongOrNull()
            val rawEtag = response.header("ETag")
            // BridgeInterceptor restores the application request; If-Range is only on the wire request.
            val wireRequest = response.networkResponse?.request ?: response.request
            val conditional = previous != null && response.code == 206 &&
                wireRequest.url == previous.url && wireRequest.header("If-Range") == previous.etag
            val etag = rawEtag?.takeIf { STRONG_ETAG.matches(it) }
            val type = response.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()
            val media = (type == null && conditional) || (type != null &&
                (type.startsWith("video/") || type.startsWith("audio/") ||
                    type in setOf("application/octet-stream", "binary/octet-stream", "application/mp4", "application/x-matroska")))
            val cacheable = !response.cacheControl.noStore && !response.cacheControl.noCache &&
                response.headers.values("Cache-Control").none { value -> value.split(',').any {
                    it.trim().substringBefore('=').equals("no-cache", true) || it.trim().substringBefore('=').equals("no-store", true)
                } }
            val expected = admission.span ?: Span(0, null)
            // Only positive representation evidence can poison a foreground generation.
            // An unusable optional response (even after confirmation) is not such evidence.
            val shapedRange = response.code == 206 && total != null && total > 0 &&
                start != null && end != null && end >= start && end < total &&
                (response.header("Content-Length") == null || response.header("Content-Length")?.toLongOrNull() == end - start + 1) &&
                (body?.contentLength() == -1L || body?.contentLength() == end - start + 1)
            val credibleMedia = body != null && media && identityCoding && total != null && total > 0 &&
                (shapedRange || (response.code == 200 &&
                    (body.contentLength() == -1L || body.contentLength() == total)))
            val unsatisfiedTotal = if (response.code == 416 && previous != null &&
                response.request.url == previous.url && rawEtag == previous.etag && identityCoding)
                contentRange?.takeIf { it.startsWith("bytes */") }?.removePrefix("bytes */")
                    ?.toLongOrNull()?.takeIf { it > 0 } else null
            val changed = previous != null && ((credibleMedia &&
                (response.request.url != previous.url ||
                    (etag != null && etag != previous.etag) ||
                    total != previous.total)) ||
                (unsatisfiedTotal != null && unsatisfiedTotal != previous.total))
            if (changed || (admission.background != null && disabled)) {
                disabled = true
                response.close()
                throw PlaybackRangeChanged()
            }
            val eof = admission.strict && admission.background == null && previous != null &&
                response.code == 416 && expected.start == previous.total &&
                contentRange == "bytes */${previous.total}" && response.request.url == previous.url &&
                etag == previous.etag && cacheable && (coding == null || coding.equals("identity", true))
            if (eof && !disabled && identity == previous) return response
            val validRange = shapedRange && total != null && start == expected.start &&
                end == (if (admission.background != null) expected.end else
                    minOf(expected.end ?: (total - 1), total - 1))
            val eligible = !disabled && body != null && media && cacheable && etag != null &&
                (coding == null || coding.equals("identity", true)) && total != null && total > 0 &&
                (validRange || (!admission.strict && response.code == 200 && admission.span == null))
            val current = if (eligible) Identity(response.request.url, etag!!, total!!) else null
            if (current == null || (previous != null && current != previous) ||
                (identity != null && current != identity)) {
                if (admission.background != null) {
                    response.close()
                    throw PlaybackPrefetchRejected()
                }
                disabled = true
                if (admission.strict || confirmed) {
                    response.close()
                    throw PlaybackRangeChanged()
                }
                return response
            }
            identity = current
            if (validRange) confirmed = true
            return response
        }
    }

    private inner class CheckedCall(
        private val original: Request,
        private val delegate: Call,
        private val admission: Admission,
    ) : Call by delegate {
        init { admission.background?.register(this) }
        override fun request(): Request = original
        override fun clone(): Call = create(original, admission.background)
        override fun execute(): Response = try { checked(delegate.execute()) } catch (e: IOException) {
            admission.background?.release(this)
            throw safe(e)
        }
        override fun enqueue(responseCallback: Callback) {
            delegate.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    admission.background?.release(this@CheckedCall)
                    responseCallback.onFailure(this@CheckedCall, safe(e))
                }
                override fun onResponse(call: Call, response: Response) {
                    val checked = try { checked(response) } catch (e: IOException) {
                        admission.background?.release(this@CheckedCall)
                        responseCallback.onFailure(this@CheckedCall, safe(e))
                        return
                    }
                    responseCallback.onResponse(this@CheckedCall, checked)
                }
            })
        }
        private fun safe(error: IOException): IOException = when {
            error is PlaybackRangeChanged -> error
            error is PlaybackPrefetchRejected -> error
            admission.background != null -> unavailable()
            else -> error // Preserve scoped Emby authentication failures for the player.
        }
        private fun checked(response: Response): Response {
            val verified = inspect(response, admission)
            val body = verified.body ?: return verified.also { admission.background?.release(this) }
            return verified.newBuilder().body(object : ResponseBody() {
                override fun contentType() = body.contentType()
                override fun contentLength() = body.contentLength()
                private val expectedBytes = if (verified.code == 206) {
                    RANGE_RESPONSE.matchEntire(verified.header("Content-Range").orEmpty())?.let {
                        val start = it.groupValues[1].toLongOrNull()
                        val end = it.groupValues[2].toLongOrNull()
                        if (start == null || end == null || end < start || end == Long.MAX_VALUE) null else end - start + 1
                    }
                } else null
                private val guarded: BufferedSource = object : ForwardingSource(body.source()) {
                    private var remaining = expectedBytes
                    override fun read(sink: Buffer, byteCount: Long): Long {
                        if (byteCount == 0L) return 0
                        synchronized(lock) {
                            if ((admission.strict || confirmed) && disabled)
                                throw PlaybackRangeChanged()
                        }
                        if (remaining == 0L) return -1
                        val requested = minOf(byteCount, remaining ?: byteCount)
                        val reservation = admission.background?.reserve(requested)
                        var count = -1L
                        try {
                            count = super.read(sink, reservation ?: requested)
                            if (count < 0 && remaining != null && remaining != 0L) throw EOFException()
                            if (count > 0) remaining = remaining?.minus(count)
                            return count
                        } catch (e: IOException) { throw safe(e) }
                        finally { if (reservation != null) admission.background?.account(reservation, count) }
                    }
                    override fun close() {
                        try { super.close() } finally { admission.background?.release(this@CheckedCall) }
                    }
                }.buffer()
                override fun source(): BufferedSource = guarded
            }).build()
        }
    }

    private class RejectedCall(private val original: Request, private val changed: Boolean = false) : Call {
        private var executed = false
        @Volatile private var canceled = false
        override fun request(): Request = original
        @Synchronized override fun execute(): Response {
            check(!executed) { "Already Executed" }; executed = true
            throw if (changed) PlaybackRangeChanged() else unavailable()
        }
        override fun enqueue(responseCallback: Callback) {
            val failure = try { execute(); unavailable() } catch (e: IOException) { e }
            responseCallback.onFailure(this, failure)
        }
        override fun cancel() { canceled = true }
        override fun isExecuted(): Boolean = executed
        override fun isCanceled(): Boolean = canceled
        override fun timeout(): Timeout = Timeout.NONE
        override fun clone(): Call = RejectedCall(original, changed)
    }

    private companion object {
        val RANGE_REQUEST = Regex("bytes=([0-9]+)-([0-9]*)")
        val RANGE_RESPONSE = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)")
        val STRONG_ETAG = Regex("\"[\\x21\\x23-\\x7e\\x80-\\xff]*\"")
        fun unavailable() = IOException("媒体来源不支持安全预读")
        fun parseRange(value: String): Span? {
            val match = RANGE_REQUEST.matchEntire(value) ?: return null
            val start = match.groupValues[1].toLongOrNull() ?: return null
            val endText = match.groupValues[2]
            val end = if (endText.isEmpty()) null else endText.toLongOrNull() ?: return null
            if (end != null && (end < start || end - start == Long.MAX_VALUE)) return null
            return Span(start, end)
        }
    }
}
