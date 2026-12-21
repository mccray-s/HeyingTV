package com.mccray.heyingtv

import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GitHubReleasesTest {
    private val abi = "armeabi-v7a"
    private val version = "1.10.0"
    private val bytes = ByteArray(140000) { it.toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

    private fun asset(arch: String): JSONObject {
        val name = "HeyingTV-$version-$arch.apk"
        return JSONObject().put("name", name).put("state", "uploaded")
            .put("size", bytes.size).put("digest", "sha256:$sha")
            .put("browser_download_url", "https://github.com/mccray-s/HeyingTV/releases/download/v$version/$name")
    }

    private fun release(vararg files: JSONObject) = JSONObject().put("tag_name", "v$version")
        .put("draft", false).put("prerelease", false).put("assets", JSONArray(files.toList()))

    private fun update(json: JSONObject, installed: String = "1.9.9") =
        parseUpdate(json.toString(), installed, listOf(abi))

    @Test fun comparesNumericVersionAndDoesNotOfferDowngrade() {
        val json = release(asset(abi))
        assertEquals(version, update(json)?.version)
        assertNull(update(json, version))
        assertNull(update(json, "1.10.1"))
        assertNull(update(json, "2.0.0"))
    }

    @Test fun rejectsUnpublishedOrNonStableTags() {
        for ((key, value) in listOf("draft" to true, "prerelease" to true, "tag_name" to "v1.10.0-beta")) {
            assertThrows(IllegalArgumentException::class.java) { update(release(asset(abi)).put(key, value)) }
        }
    }

    @Test fun selectsExactSupportedAbiAndRejectsAmbiguousAssets() {
        val json = release(asset("arm64-v8a"), asset(abi))
        assertTrue(update(json)!!.url.endsWith("-$abi.apk"))
        assertTrue(parseUpdate(json.toString(), "1.0.1", listOf("arm64-v8a", abi))!!.url.endsWith("-arm64-v8a.apk"))
        for (bad in listOf(release(asset("arm64-v8a")), release(asset(abi), asset(abi)),
            release(asset(abi).put("state", "starter")), release(asset("$abi-debug")))) {
            assertThrows(IllegalArgumentException::class.java) { update(bad) }
        }
    }

    @Test fun rejectsInvalidSizeDigestAndForeignDownload() {
        for ((key, value) in listOf("size" to 0, "size" to Long.MAX_VALUE, "digest" to "sha256:00",
            "browser_download_url" to "https://github.com/other/project/releases/download/v1.10.0/app.apk")) {
            assertThrows(IllegalArgumentException::class.java) { update(release(asset(abi).put(key, value))) }
        }
    }

    @Test fun redirectsRequireHttpsAndExactHost() {
        assertTrue(allowedReleaseUrl("https://release-assets.githubusercontent.com/file".toHttpUrl()))
        for (url in listOf("http://github.com", "https://github.com:8443",
            "https://github.com.example.org", "https://github.com@example.org")) {
            assertFalse(allowedReleaseUrl(url.toHttpUrl()))
        }
    }

    @Test fun validatesStreamAndReportsProgress() {
        val apk = update(release(asset(abi)))!!
        val file = File.createTempFile("download", ".apk")
        try {
            val progress = mutableListOf<Int>()
            runBlocking { apk.writeVerified(bytes.inputStream(), file) { progress.add(it) } }
            assertArrayEquals(bytes, file.readBytes())
            assertEquals(100, progress.last())
            assertTrue(progress.zipWithNext().all { (a, b) -> a < b })
            for (bad in listOf(bytes.copyOf(bytes.size - 1), bytes + 1, bytes.reversedArray())) {
                assertThrows(IllegalArgumentException::class.java) {
                    runBlocking { apk.writeVerified(bad.inputStream(), file) {} }
                }
            }
        } finally {
            file.delete()
        }
    }

    @Test fun cacheKeepsOriginalExpiryAndManualChecksAlwaysFetch() = runBlocking {
        val cache = File.createTempFile("github", ".json")
        try {
            val json = release(asset(abi)).toString()
            cache.writeText(json)
            val checkedAt = cache.lastModified()
            val hour = 3_600_000L
            val cached = checkRelease(cache, "1.0.0", listOf(abi), true, checkedAt + 23 * hour) {
                error("Fresh cache should avoid network")
            }
            assertEquals(checkedAt, cached.checkedAt)
            assertEquals(version, cached.release?.version)
            assertFalse(isFreshCheck(cached.checkedAt, checkedAt + 24 * hour))
            assertFalse(isFreshCheck(cached.checkedAt, checkedAt - 1))
            var requests = 0
            checkRelease(cache, "1.0.0", listOf(abi), true, checkedAt + 24 * hour) { requests++; json }
            checkRelease(cache, "1.0.0", listOf(abi), false, cache.lastModified()) { requests++; json }
            cache.writeText("{")
            checkRelease(cache, "1.0.0", listOf(abi), true, cache.lastModified()) { requests++; json }
            assertEquals(3, requests)
        } finally {
            cache.delete()
        }
    }

    @Test fun cachedApkMustPassContentAndIdentityChecksAgain() = runBlocking {
        val apk = update(release(asset(abi)))!!
        val file = File.createTempFile("cached", ".apk")
        try {
            file.writeBytes(bytes)
            assertTrue(apk.canReuse(file) { candidate, expected -> candidate == file && expected == version })
            assertFalse(apk.canReuse(file) { _, _ -> false })
            file.writeBytes(bytes.reversedArray())
            assertFalse(apk.canReuse(file) { _, _ -> error("Bad digest") })
            file.writeBytes(byteArrayOf())
            assertFalse(apk.canReuse(file) { _, _ -> error("Wrong size") })
        } finally {
            file.delete()
        }
    }

    @Test fun cancelledDownloadStopsBeforeNextChunkAndCannotBeReused() = runBlocking {
        val apk = update(release(asset(abi)))!!
        val file = File.createTempFile("partial", ".apk")
        try {
            val job = launch {
                apk.writeVerified(bytes.inputStream(), file) { cancel() }
            }
            job.join()
            assertTrue(job.isCancelled)
            assertTrue(file.length() in 1 until apk.size)
            assertFalse(apk.canReuse(file) { _, _ -> true })
        } finally {
            file.delete()
        }
    }

    @Test fun requiresMatchingPackageNameVersionAllSignersAndIncreasingCode() {
        val installed = ApkIdentity("com.mccray.heyingtv", "1.0.0", 2, setOf("a", "b"))
        val next = installed.copy(version = version, code = 3)
        assertTrue(installed.accepts(next, version))
        for (bad in listOf(next.copy(name = "other"), next.copy(code = 2), next.copy(code = 1),
            next.copy(version = "1.2.3"), next.copy(signers = setOf("a")), next.copy(signers = emptySet()))) {
            assertFalse(installed.accepts(bad, version))
        }
        assertFalse(installed.copy(signers = emptySet()).accepts(next.copy(signers = emptySet()), version))
    }
}
