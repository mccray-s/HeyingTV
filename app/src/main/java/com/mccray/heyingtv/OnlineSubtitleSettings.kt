package com.mccray.heyingtv

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

internal class OnlineSubtitleSettings(context: Context, scope: CoroutineScope) {
    private val files = OnlineSubtitleProvider.entries.filterNot(::hasBuildCredential)
        .associateWith { SubtitleCredentialFile(context, it) }
    private val http by lazy { OkHttpClient() }
    var providers by mutableStateOf<OnlineSubtitleProviders?>(null)
        private set
    var unreadable by mutableStateOf(emptySet<OnlineSubtitleProvider>())
        private set

    init {
        scope.launch {
            val saved = if (files.isEmpty()) emptyMap() else withContext(Dispatchers.IO) {
                files.mapValues { (_, file) ->
                    try { file.read() } catch (_: IOException) { null }
                }
            }
            unreadable = saved.filterValues { it == null }.keys
            fun credential(provider: OnlineSubtitleProvider): String =
                buildCredential(provider).ifEmpty { saved[provider].orEmpty() }
            providers = OnlineSubtitleProviders(
                credential(OnlineSubtitleProvider.Assrt), credential(OnlineSubtitleProvider.OpenSubtitles), http,
            )
        }
    }

    fun hasBuildCredential(provider: OnlineSubtitleProvider): Boolean = buildCredential(provider).isNotEmpty()

    private fun buildCredential(provider: OnlineSubtitleProvider): String = when (provider) {
        OnlineSubtitleProvider.Assrt -> BuildConfig.ASSRT_SUBTITLE_TOKEN
        OnlineSubtitleProvider.OpenSubtitles -> BuildConfig.OPEN_SUBTITLES_API_KEY
    }

    // 一次提交同时更新磁盘和播放端快照；关闭窗口不会丢弃已提交的修改。
    suspend fun update(provider: OnlineSubtitleProvider, credential: String) = withContext(NonCancellable) {
        val file = files.getValue(provider)
        withContext(Dispatchers.IO) {
            if (credential.isEmpty()) file.remove() else file.save(credential)
        }
        val previous = checkNotNull(providers)
        fun value(source: OnlineSubtitleProvider) = if (source == provider) credential else previous.credentialFor(source)
        unreadable = unreadable - provider
        providers = OnlineSubtitleProviders(value(OnlineSubtitleProvider.Assrt), value(OnlineSubtitleProvider.OpenSubtitles), http)
    }
}

/** 与用户的其他字幕设置分开；每家独立加密，备份、换机均不携带凭据。仅在 IO 线程访问。 */
private class SubtitleCredentialFile(context: Context, provider: OnlineSubtitleProvider) {
    private val alias = when (provider) {
        OnlineSubtitleProvider.Assrt -> "heyingtv-subtitle-assrt"
        OnlineSubtitleProvider.OpenSubtitles -> "heyingtv-subtitle-opensubtitles"
    }
    private val file = AtomicFile(File(context.noBackupFilesDir, "$alias-v1"))

    fun read(): String = storage {
        val encrypted = try { file.readFully() } catch (_: FileNotFoundException) {
            if (file.baseFile.exists()) throw IOException()
            return@storage ""
        }
        if (encrypted.size <= IvBytes + TagBits / 8) throw IOException()
        val key = readKey() ?: throw IOException()
        val cipher = Cipher.getInstance(Transformation)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TagBits, encrypted, 0, IvBytes))
        val clear = cipher.doFinal(encrypted, IvBytes, encrypted.size - IvBytes)
        try { clear.toString(Charsets.UTF_8) } finally { clear.fill(0) }
    }

    fun save(value: String) = storage {
        val key = readKey() ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, Provider).apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
        val cipher = Cipher.getInstance(Transformation)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val clear = value.toByteArray(Charsets.UTF_8)
        val encrypted = try { cipher.doFinal(clear) } finally { clear.fill(0) }
        val output = file.startWrite()
        try {
            output.write(cipher.iv)
            output.write(encrypted)
            file.finishWrite(output)
        } catch (error: IOException) {
            file.failWrite(output)
            throw error
        }
    }

    fun remove() = storage {
        file.delete()
        if (file.baseFile.exists()) throw IOException()
    }

    private fun readKey() = KeyStore.getInstance(Provider).apply { load(null) }.getKey(alias, null) as? SecretKey

    private inline fun <T> storage(block: () -> T): T = try {
        block()
    } catch (_: GeneralSecurityException) {
        throw IOException("字幕凭据存储不可用")
    } catch (_: ProviderException) {
        throw IOException("字幕凭据存储不可用")
    } catch (_: IOException) {
        throw IOException("字幕凭据存储不可用")
    }

    private companion object {
        const val Provider = "AndroidKeyStore"
        const val Transformation = "AES/GCM/NoPadding"
        const val IvBytes = 12
        const val TagBits = 128
    }
}
