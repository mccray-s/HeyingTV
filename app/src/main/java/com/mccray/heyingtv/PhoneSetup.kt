package com.mccray.heyingtv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.Inet4Address

internal sealed interface PhoneSetupUiState {
    data object Closed : PhoneSetupUiState
    data object Starting : PhoneSetupUiState
    data class Ready(val qr: Bitmap) : PhoneSetupUiState
    data class Unavailable(val message: String) : PhoneSetupUiState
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
