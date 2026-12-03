package com.mccray.heyingtv.ui

import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.mccray.heyingtv.EmbyClient
import com.mccray.heyingtv.PlaybackRun
import com.mccray.heyingtv.SeekThumbnailIndex
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

@Composable
internal fun rememberPlaybackSeekThumbnail(
    client: EmbyClient,
    run: PlaybackRun,
    preview: PlaybackSeekPreview,
    enabled: Boolean,
): ImageBitmap? {
    val itemId = remember(run) { run.seekThumbnailItemId } ?: return null
    val sourceId = run.stream.sourceId
    val input = LocalTvInput.current
    val folder = LocalContext.current.cacheDir
    val currentPreview by rememberUpdatedState(preview)
    val previewEnabled by rememberUpdatedState(enabled)
    var index by remember(client, itemId, sourceId) { mutableStateOf<SeekThumbnailIndex?>(null) }

    LaunchedEffect(client, itemId, sourceId, folder) {
        // Request once per source, on the first touch preview, never on the playback critical path.
        snapshotFlow { previewEnabled && !input.remote && currentPreview.positionMs != null }.first { it }
        var file: File? = null
        try {
            val archive = withContext(Dispatchers.IO) {
                File.createTempFile("seek-preview-", ".bif", folder).also { file = it }
            }
            if (client.downloadSeekThumbnailArchive(itemId, archive)) {
                index = withContext(Dispatchers.IO) { SeekThumbnailIndex.read(archive) }
                if (index != null) awaitCancellation()
            }
        } catch (_: IOException) {
            // Missing, broken or inaccessible preview files do not affect playback.
        } finally {
            file?.let { archive -> withContext(Dispatchers.IO + NonCancellable) { archive.delete() } }
        }
    }

    val loaded = index ?: return null
    val frame by remember(loaded, preview, enabled, input) {
        derivedStateOf { if (enabled && !input.remote) preview.positionMs?.let(loaded::frameAt) else null }
    }
    val wanted = frame ?: return null
    // Drop an older decode as soon as the pointer reaches a different indexed frame or leaves the gesture.
    return key(loaded, wanted) {
        val image by produceState<ImageBitmap?>(null) {
            value = withContext(Dispatchers.IO) {
                try {
                    loaded.readFrame(wanted)?.decodePreview()
                } catch (_: IOException) {
                    null
                }
            }
        }
        image
    }
}

private fun ByteArray.decodePreview(): ImageBitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(this, 0, size, options)
    val largest = maxOf(options.outWidth, options.outHeight)
    if (options.outWidth <= 0 || options.outHeight <= 0) return null
    var sample = 1
    while (largest / sample > 640) sample *= 2
    options.inJustDecodeBounds = false
    options.inSampleSize = sample
    return BitmapFactory.decodeByteArray(this, 0, size, options)?.asImageBitmap()
}
