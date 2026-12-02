package com.mccray.heyingtv

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import okhttp3.HttpUrl
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class EmbySession(val base: HttpUrl, val userId: String, val token: String)
internal class EmbySessionStorageException(message: String) : IOException(message)

/** 配置不进入系统备份；Password 只在登录请求中使用。仅在 IO 线程调用。 */
internal class EmbySessionStore(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "emby-session-v1"))

    fun read(): EmbySession? = storage("无法读取已保存的 Emby 登录状态。") {
        val encrypted = try { file.readFully() } catch (_: FileNotFoundException) { return@storage null }
        val key = keyStore().getKey(KeyAlias, null) as? SecretKey
        if (key == null || encrypted.size <= IvBytes + TagBits / 8) return@storage discard()
        try {
            val cipher = Cipher.getInstance(Transformation)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TagBits, encrypted, 0, IvBytes))
            val clear = cipher.doFinal(encrypted, IvBytes, encrypted.size - IvBytes)
            val json = try { JSONObject(clear.toString(Charsets.UTF_8)) } finally { clear.fill(0) }
            EmbySession(embyBases(json.getString("address")).first(), json.getString("userId"), json.getString("token"))
        } catch (_: AEADBadTagException) {
            discard()
        } catch (_: JSONException) {
            discard()
        } catch (_: EmbyException) {
            discard()
        }
    }

    fun save(session: EmbySession) = storage("已登录，但未能保存 Emby 登录状态。") {
        val cipher = Cipher.getInstance(Transformation)
        cipher.init(Cipher.ENCRYPT_MODE, encryptionKey())
        val clear = JSONObject().put("address", session.base.toString()).put("userId", session.userId)
            .put("token", session.token).toString().toByteArray(Charsets.UTF_8)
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

    fun clear() {
        file.delete()
        if (file.baseFile.exists()) throw EmbySessionStorageException("无法清除设备上的 Emby 登录状态。")
    }

    private fun discard(): EmbySession? { clear(); return null }

    private fun encryptionKey(): SecretKey = keyStore().getKey(KeyAlias, null) as? SecretKey
        ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, Provider).apply {
            init(KeyGenParameterSpec.Builder(KeyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()

    private fun keyStore() = KeyStore.getInstance(Provider).apply { load(null) }

    private inline fun <T> storage(message: String, action: () -> T): T = try {
        action()
    } catch (_: GeneralSecurityException) {
        throw EmbySessionStorageException(message)
    } catch (_: ProviderException) {
        throw EmbySessionStorageException(message)
    } catch (_: IOException) {
        throw EmbySessionStorageException(message)
    }

    private companion object {
        const val Provider = "AndroidKeyStore"
        const val KeyAlias = "heyingtv-emby-session"
        const val Transformation = "AES/GCM/NoPadding"
        const val IvBytes = 12
        const val TagBits = 128
    }
}
