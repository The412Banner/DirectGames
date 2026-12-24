package com.directgames.stores

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.directgames.core.Paths
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * What a store gave us for signing in again. It lies encrypted on the phone, with a key that cannot
 * leave the phone's own key store. Never written to a log.
 */
class Vault(private val name: String, private val seal: Seal = Phone) {
    interface Seal { fun close(open: ByteArray): ByteArray; fun open(closed: ByteArray): ByteArray }

    private object Phone : Seal {
        private const val NAME = "stores"
        private fun key(): SecretKey {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (store.getKey(NAME, null) as? SecretKey)?.let { return it }
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
                init(KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            }.generateKey()
        }
        override fun close(open: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.ENCRYPT_MODE, key()); iv + doFinal(open) }
        override fun open(closed: ByteArray): ByteArray = Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, closed, 0, 12)); doFinal(closed, 12, closed.size - 12) }
    }

    private val file get() = File(Paths.files, "stores/$name.vault")
    private var known: JSONObject? = null

    /** The kept values; empty when there are none or they cannot be read (another phone, a restored copy). */
    @Synchronized fun read(): JSONObject = known ?: runCatching { JSONObject(String(seal.open(file.readBytes()))) }.getOrDefault(JSONObject()).also { known = it }

    @Synchronized fun write(change: JSONObject.() -> Unit) {
        val now = read().apply(change)
        file.parentFile!!.mkdirs()
        val next = File(file.path + ".new")
        next.writeBytes(seal.close(now.toString().toByteArray()))
        next.renameTo(file)
        known = now
    }

    @Synchronized fun clear() { file.delete(); known = JSONObject() }
}
