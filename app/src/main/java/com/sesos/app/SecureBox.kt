package com.sesos.app

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-256-GCM with a non-exportable key kept in the Android Keystore (hardware-backed where the device has it).
 * Blob layout: magic, version, iv length, iv, ciphertext+tag. The caller's [aad] is authenticated but not stored.
 */
object SecureBox {
    /** [keyBroken] = the Keystore key itself is gone or unusable; false = only this blob is damaged. */
    class KeyLostException(val keyBroken: Boolean, cause: Throwable?) : Exception("secure storage unavailable", cause)

    private const val PROVIDER = "AndroidKeyStore"
    private const val ALIAS = "sesos.cookies.v1"
    private const val TRANSFORM = "AES/GCM/NoPadding"
    private const val MAGIC: Byte = 0x53
    private const val VERSION: Byte = 1
    private const val TAG_BITS = 128

    private fun keyStore(): KeyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }

    private fun existingKey(): SecretKey? = keyStore().getKey(ALIAS, null) as? SecretKey

    private fun generateKey(): SecretKey {
        fun gen(strongBox: Boolean): SecretKey {
            val b = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
            if (strongBox && Build.VERSION.SDK_INT >= 28) b.setIsStrongBoxBacked(true)
            val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
            kg.init(b.build())
            return kg.generateKey()
        }
        return if (Build.VERSION.SDK_INT >= 28) {
            try { gen(true) } catch (_: Exception) { gen(false) }
        } else gen(false)
    }

    fun deleteKey() {
        try { keyStore().deleteEntry(ALIAS) } catch (_: Exception) {}
    }

    private fun encryptOnce(plain: ByteArray, aad: ByteArray): ByteArray {
        val key = existingKey() ?: generateKey()
        val c = Cipher.getInstance(TRANSFORM)
        c.init(Cipher.ENCRYPT_MODE, key)
        c.updateAAD(aad)
        val ct = c.doFinal(plain)
        val iv = c.iv
        return byteArrayOf(MAGIC, VERSION, iv.size.toByte()) + iv + ct
    }

    fun encrypt(plain: ByteArray, aad: ByteArray): ByteArray {
        try {
            return encryptOnce(plain, aad)
        } catch (first: Exception) {
            // an invalidated or corrupt key cannot encrypt either: start over with a fresh one, once
            DLog.w("keystore encrypt failed, recreating the key: " + first.javaClass.simpleName)
            deleteKey()
            try {
                return encryptOnce(plain, aad)
            } catch (second: Exception) {
                throw KeyLostException(true, second)
            }
        }
    }

    fun decrypt(blob: ByteArray, aad: ByteArray): ByteArray {
        if (blob.size < 3 + 12 + 16 || blob[0] != MAGIC || blob[1] != VERSION) throw KeyLostException(false, null)
        val ivLen = blob[2].toInt() and 0xFF
        if (ivLen != 12 || blob.size < 3 + ivLen + 16) throw KeyLostException(false, null)
        val iv = blob.copyOfRange(3, 3 + ivLen)
        val ct = blob.copyOfRange(3 + ivLen, blob.size)
        val key: SecretKey
        try {
            key = existingKey() ?: throw KeyLostException(true, null)
        } catch (e: KeyLostException) {
            throw e
        } catch (e: Exception) {
            throw KeyLostException(true, e)
        }
        try {
            val c = Cipher.getInstance(TRANSFORM)
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            c.updateAAD(aad)
            return c.doFinal(ct)
        } catch (e: AEADBadTagException) {
            throw KeyLostException(false, e)
        } catch (e: Exception) {
            throw KeyLostException(true, e)
        }
    }
}
