package com.mccray.heyingtv.ui

import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.SurfaceView
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.MainThread
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import com.mccray.heyingtv.R
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun rememberPlaybackFrameCapture(): PlaybackFrameCapture {
    val context = LocalContext.current.applicationContext
    val capture = remember(context) { PlaybackFrameCapture(context) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) {
        capture.documentChosen(it)
    }
    DisposableEffect(capture, launcher) {
        capture.createDocument = { launcher.launch(it) }
        onDispose { capture.close() }
    }
    return capture
}

/** Owns a single video-only capture, including the legacy system document picker. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class PlaybackFrameCapture internal constructor(private val context: Context) {
    var busy by mutableStateOf(false)
        private set

    internal var createDocument: ((String) -> Unit)? = null
    private val closed = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private var awaitingDocument: Bitmap? = null

    @MainThread
    fun take(view: PlayerView?) {
        if (closed.get() || busy) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            toast(R.string.tv_capture_unsupported)
            return
        }
        val player = view?.player
        val surface = view?.videoSurfaceView as? SurfaceView
        if (player == null || player.playbackState != Player.STATE_READY ||
            player.videoSize.width <= 0 || player.videoSize.height <= 0 ||
            surface == null || !surface.isAttachedToWindow || surface.width <= 0 || surface.height <= 0 ||
            !surface.holder.surface.isValid || surface.holder.surfaceFrame.width() <= 0 ||
            surface.holder.surfaceFrame.height() <= 0
        ) {
            toast(R.string.tv_capture_not_ready)
            return
        }
        val protectedVideo = player.currentTracks.groups.any { group ->
            group.type == C.TRACK_TYPE_VIDEO && (0 until group.length).any { index ->
                group.isTrackSelected(index) && group.getTrackFormat(index).drmInitData != null
            }
        }
        if (protectedVideo) {
            toast(R.string.tv_capture_protected)
            return
        }
        // Bound allocation to at most 1920 x 1920 (about 14 MiB), preserving surface aspect.
        val width = surface.holder.surfaceFrame.width()
        val height = surface.holder.surfaceFrame.height()
        val scale = minOf(1.0, 1920.0 / max(width, height))
        val bitmap = try {
            Bitmap.createBitmap(
                max(1, (width * scale).roundToInt()),
                max(1, (height * scale).roundToInt()), Bitmap.Config.ARGB_8888,
            )
        } catch (_: OutOfMemoryError) {
            toast(R.string.tv_capture_memory_failure)
            return
        }
        busy = true
        try {
            // Only the decoder SurfaceView is copied, never the window, HUD or subtitle views.
            // PixelCopy owns the destination until this callback, even after close().
            PixelCopy.request(surface, bitmap, { result ->
                if (closed.get()) {
                    bitmap.recycle()
                } else if (result != PixelCopy.SUCCESS) {
                    bitmap.recycle()
                    busy = false
                    toast(when (result) {
                        PixelCopy.ERROR_SOURCE_INVALID -> R.string.tv_capture_source_failure
                        PixelCopy.ERROR_SOURCE_NO_DATA -> R.string.tv_capture_not_ready
                        else -> R.string.tv_capture_copy_failure
                    })
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    save(bitmap, null)
                } else {
                    awaitingDocument = bitmap
                    try {
                        val launch = createDocument ?: throw ActivityNotFoundException()
                        launch(fileName())
                    } catch (_: ActivityNotFoundException) {
                        abandonDocument(R.string.tv_capture_picker_missing)
                    } catch (_: SecurityException) {
                        abandonDocument(R.string.tv_capture_picker_missing)
                    } catch (_: IllegalStateException) {
                        abandonDocument(R.string.tv_capture_picker_failure)
                    }
                }
            }, handler)
        } catch (_: IllegalArgumentException) {
            bitmap.recycle()
            busy = false
            toast(R.string.tv_capture_source_failure)
        } catch (_: SecurityException) {
            bitmap.recycle()
            busy = false
            toast(R.string.tv_capture_protected)
        }
    }

    @MainThread
    internal fun documentChosen(uri: Uri?) {
        val bitmap = awaitingDocument
        awaitingDocument = null
        if (bitmap == null) {
            if (!closed.get() && uri != null) toast(R.string.tv_capture_frame_lost)
            return
        }
        if (uri == null || closed.get()) {
            bitmap.recycle()
            busy = false
            if (!closed.get()) toast(R.string.tv_capture_cancelled)
            return
        }
        save(bitmap, uri)
    }

    private fun abandonDocument(message: Int) {
        awaitingDocument?.recycle()
        awaitingDocument = null
        busy = false
        toast(message)
    }

    private fun save(bitmap: Bitmap, document: Uri?) {
        scope.launch {
            try {
                // A cancelled owner must not recycle a bitmap while a blocking encoder uses it.
                // IO runs to completion/cleanup; cancellation is checked before publishing.
                withContext(Dispatchers.IO + NonCancellable) {
                    if (document != null) {
                        saveDocument(bitmap, document)
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        saveGallery(bitmap)
                    } else {
                        throw IOException()
                    }
                }
                if (!closed.get()) toast(if (document == null) R.string.tv_capture_saved_gallery else R.string.tv_capture_saved_document)
            } catch (_: CancellationException) {
                // Disposal is silent. IO owns cleanup and this finally owns the bitmap.
            } catch (_: Exception) {
                if (!closed.get()) toast(R.string.tv_capture_save_failure)
            } finally {
                bitmap.recycle()
                busy = false
            }
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private fun saveGallery(bitmap: Bitmap) {
        checkOpen()
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName())
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/HeyingTV")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException()
        var published = false
        try {
            resolver.openOutputStream(uri, "w")?.use { stream ->
                checkOpen()
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) throw IOException()
            } ?: throw IOException()
            checkOpen()
            val update = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
            if (resolver.update(uri, update, null, null) != 1) throw IOException()
            published = true
        } finally {
            if (!published) {
                try { resolver.delete(uri, null, null) } catch (_: Exception) { /* Best effort if storage disappeared. */ }
            }
        }
    }

    private fun saveDocument(bitmap: Bitmap, uri: Uri) {
        var complete = false
        try {
            checkOpen()
            context.contentResolver.openOutputStream(uri, "w")?.use { stream ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) throw IOException()
            } ?: throw IOException()
            checkOpen()
            complete = true
        } finally {
            if (!complete) deleteDocument(uri)
        }
    }

    private fun deleteDocument(uri: Uri) {
        try { DocumentsContract.deleteDocument(context.contentResolver, uri) } catch (_: Exception) {
            // Some document providers cannot delete an incomplete document.
        }
    }

    private fun checkOpen() {
        if (closed.get()) throw CancellationException()
    }

    @MainThread
    internal fun close() {
        closed.set(true)
        createDocument = null
        awaitingDocument?.recycle()
        awaitingDocument = null
        scope.cancel()
        busy = false
        // An in-flight PixelCopy callback still owns and will recycle its bitmap.
    }

    private fun fileName() = "HeyingTV_${UUID.randomUUID()}.png"

    private fun toast(message: Int) {
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }
}
