package com.mccray.heyingtv

import android.content.Context
import android.database.sqlite.SQLiteException
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** App-private, backup-excluded video spans. Construction and factory creation perform no disk I/O. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class PlaybackDiskCache private constructor(context: Context) {
    private val application = context.applicationContext
    private val lock = Any()
    private var cache: SimpleCache? = null
    private var capacity = MaximumBytes
    private var readers = 0
    private var provider: StandaloneDatabaseProvider? = null

    fun wrap(upstream: DataSource.Factory, stream: EmbyStream, maxBytes: Long): DataSource.Factory {
        val key = stream.diskCacheKey ?: return upstream
        if (maxBytes <= 0) return upstream
        val limit = maxBytes.coerceIn(MinimumBytes, MaximumBytes)
        val videoUri = Uri.parse(stream.url.toString())
        return DataSource.Factory { PlaybackSource(upstream, videoUri, key, limit) }
    }

    suspend fun usageBytes(): Long? = withContext(Dispatchers.IO) {
        synchronized(lock) {
            try {
                if (cache == null && !directory().exists()) return@synchronized 0L
                obtain(capacity).cacheSpace
            } catch (_: IOException) {
                null
            } catch (_: SQLiteException) {
                null
            } catch (_: SecurityException) {
                null
            } catch (_: IllegalStateException) {
                null
            }
        }
    }

    /** Active readers retain span files; ask the user to stop playback before clearing. */
    suspend fun clear(): Unit = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (readers != 0) throw IOException("请先停止播放，再清除视频缓存。")
            try {
                if (cache == null && !directory().exists()) return@synchronized
                val current = obtain(capacity)
                // Never recursively delete a directory or touch another Media3 cache's database rows.
                for (key in current.keys) current.removeResource(key)
                if (current.cacheSpace != 0L) throw IOException("未能完整清除视频缓存。")
            } catch (error: SQLiteException) {
                throw IOException("无法清除视频缓存。", error)
            } catch (error: SecurityException) {
                throw IOException("无法清除视频缓存。", error)
            } catch (error: IllegalStateException) {
                throw IOException("无法清除视频缓存。", error)
            }
        }
    }

    private fun directory() = File(application.noBackupFilesDir, "playback-video-cache-v1")

    // Called only by loader threads or Dispatchers.IO, under lock. A new capacity takes effect
    // at the next idle playback boundary, never by releasing a cache with live readers.
    private fun obtain(limit: Long): SimpleCache {
        if (cache != null && readers == 0 && capacity != limit) {
            cache?.release()
            cache = null
        }
        cache?.let { return it }
        val database = provider ?: StandaloneDatabaseProvider(application).also { provider = it }
        val created = SimpleCache(directory(), LeastRecentlyUsedCacheEvictor(limit), database)
        try {
            created.checkInitialization()
        } catch (error: IOException) {
            created.release()
            throw error
        }
        capacity = limit
        cache = created
        return created
    }

    private inner class PlaybackSource(
        private val upstream: DataSource.Factory,
        private val videoUri: Uri,
        private val key: String,
        private val limit: Long,
    ) : DataSource {
        private val listeners = ArrayList<TransferListener>()
        private var source: DataSource? = null
        private var leased = false
        private var request: DataSpec? = null
        private var delivered = 0L

        override fun addTransferListener(transferListener: TransferListener) {
            listeners.add(transferListener)
            source?.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            request = dataSpec
            delivered = 0
            // The factory may also be used for subtitle sidecars. Never assign them the video key.
            if (dataSpec.uri != videoUri || dataSpec.httpMethod != DataSpec.HTTP_METHOD_GET ||
                dataSpec.httpBody != null) return openUpstream(dataSpec)
            val current = synchronized(lock) {
                try {
                    obtain(limit).also { readers++; leased = true }
                } catch (_: IOException) {
                    null
                } catch (_: SQLiteException) {
                    null
                } catch (_: SecurityException) {
                    null
                } catch (_: IllegalStateException) {
                    null
                }
            } ?: return openUpstream(dataSpec)
            val guardedUpstream = DataSource.Factory { NoRedirectCacheSource(upstream.createDataSource()) }
            source = CacheDataSource.Factory().setCache(current)
                .setCacheKeyFactory { key }
                .setUpstreamDataSourceFactory(guardedUpstream)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                .createDataSource().also { attach(it) }
            return try {
                checkNotNull(source).open(dataSpec.buildUpon()
                    .setFlags(dataSpec.flags or DataSpec.FLAG_ALLOW_CACHE_FRAGMENTATION).build())
            } catch (error: IOException) {
                if (!isCacheFailure(error)) throw error
                abandonCache()
                openUpstream(dataSpec)
            }
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val count = try {
                checkNotNull(source).read(buffer, offset, length)
            } catch (error: IOException) {
                if (!leased || !isCacheFailure(error)) throw error
                val original = checkNotNull(request)
                abandonCache()
                if (original.length != C.LENGTH_UNSET.toLong() && delivered == original.length) {
                    return C.RESULT_END_OF_INPUT
                }
                openUpstream(original.subrange(delivered))
                checkNotNull(source).read(buffer, offset, length)
            }
            if (count > 0) delivered += count
            return count
        }

        override fun getUri(): Uri? = source?.uri
        override fun getResponseHeaders(): Map<String, List<String>> = source?.responseHeaders.orEmpty()

        override fun close() {
            try {
                source?.close()
            } catch (error: IOException) {
                if (!leased || !isCacheFailure(error)) throw error
            } finally {
                source = null
                releaseLease()
                request = null
            }
        }

        private fun attach(dataSource: DataSource) {
            for (listener in listeners) dataSource.addTransferListener(listener)
        }

        private fun openUpstream(dataSpec: DataSpec): Long {
            val next = upstream.createDataSource()
            source = next
            attach(next)
            return next.open(dataSpec)
        }

        private fun abandonCache() {
            try {
                source?.close()
            } catch (error: IOException) {
                if (!isCacheFailure(error)) throw error
            } finally {
                source = null
                releaseLease()
            }
        }

        private fun releaseLease() {
            if (leased) synchronized(lock) {
                readers--
                leased = false
            }
        }
    }

    private class RedirectNotCacheable : IOException()

    /** TeeDataSource opens the sink only after this check, so redirected bytes never reach disk. */
    private class NoRedirectCacheSource(private val upstream: DataSource) : DataSource by upstream {
        override fun open(dataSpec: DataSpec): Long {
            val length = upstream.open(dataSpec)
            if (upstream.uri != dataSpec.uri) throw RedirectNotCacheable()
            return length
        }
    }

    private fun isCacheFailure(error: IOException): Boolean {
        var cause: Throwable? = error
        while (cause != null) {
            if (cause is Cache.CacheException || cause is FileDataSource.FileDataSourceException ||
                cause is RedirectNotCacheable) return true
            cause = cause.cause
        }
        return false
    }

    companion object {
        private var shared: PlaybackDiskCache? = null

        @Synchronized
        fun get(context: Context): PlaybackDiskCache =
            shared ?: PlaybackDiskCache(context).also { shared = it }

        private const val MinimumBytes = 512L * 1024 * 1024
        private const val MaximumBytes = 4L * 1024 * 1024 * 1024
    }
}
