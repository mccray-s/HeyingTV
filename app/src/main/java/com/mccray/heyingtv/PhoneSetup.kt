package com.mccray.heyingtv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.Inet4Address

internal sealed interface PhoneSetupUiState {
    data object Closed : PhoneSetupUiState
    data object Starting : PhoneSetupUiState
    data class Ready(val qr: Bitmap) : PhoneSetupUiState
    data class Unavailable(val message: String) : PhoneSetupUiState
}

/** 入口提供表单和提交行为；监听仅在这次扫码会话存活。 */
internal class PhoneSetupSession<T : Any>(
    private val context: Context,
    private val scope: CoroutineScope,
    private val form: PhoneSetupForm<T>,
) {
    var state by mutableStateOf<PhoneSetupUiState>(PhoneSetupUiState.Closed)
        private set
    private var job: Job? = null

    fun open(wasCommitted: () -> Boolean = { false }, onSubmit: suspend (T) -> PhoneSetupResult) {
        if (state == PhoneSetupUiState.Starting) return
        job?.cancel()
        state = PhoneSetupUiState.Starting
        job = scope.launch {
            val address = phoneSetupAddress(context)
            if (address == null) {
                state = PhoneSetupUiState.Unavailable("电视尚未连接可用的局域网，请检查 Wi-Fi 或网线。")
                return@launch
            }
            try {
                val page = withContext(Dispatchers.IO) {
                    context.assets.open("phone_setup.html").bufferedReader(Charsets.UTF_8).use { it.readText() }
                }
                val accepted = servePhoneSetup(address, page, form, 180_000L, onReady = { url ->
                    val qr = phoneSetupQr(url)
                    withContext(Dispatchers.Main.immediate) { state = PhoneSetupUiState.Ready(qr) }
                }, wasCommitted = wasCommitted, onSubmit = { entry ->
                    withContext(Dispatchers.Main.immediate) { onSubmit(entry) }
                })
                state = if (accepted) PhoneSetupUiState.Closed else PhoneSetupUiState.Unavailable("二维码已过期，请重新生成。")
            } catch (_: IOException) {
                currentCoroutineContext().ensureActive()
                state = PhoneSetupUiState.Unavailable("无法打开扫码设置，请重试。")
            }
        }
    }

    fun close() {
        job?.cancel()
        job = null
        state = PhoneSetupUiState.Closed
    }
}

internal fun phoneSetupAddress(context: Context): String? {
    val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return null
    val network = connectivity.activeNetwork ?: return null
    val capabilities = connectivity.getNetworkCapabilities(network) ?: return null
    if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
        !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return null
    return connectivity.getLinkProperties(network)?.linkAddresses?.firstNotNullOfOrNull { link ->
        val address = link.address
        if (address is Inet4Address && !address.isLoopbackAddress && !address.isLinkLocalAddress) address.hostAddress else null
    }
}

internal suspend fun phoneSetupQr(url: String): Bitmap = withContext(Dispatchers.Default) {
    val matrix = QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 400, 400)
    val pixels = IntArray(matrix.width * matrix.height) { i ->
        if (matrix[i % matrix.width, i / matrix.width]) Color.BLACK else Color.WHITE
    }
    Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
}
