package cl.puerta.automatica

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Protege la clave AES-256 compartida con una clave maestra no exportable de Android Keystore.
 *
 * La clave compartida (la misma que usa el ESP32) se guarda cifrada con AES/GCM en
 * SharedPreferences. Así el material de clave no queda en texto plano en el dispositivo.
 *
 * Nota académica: la clave compartida de la demo sigue sembrándose desde una constante para
 * poder emparejar con el firmware. En producción debe provisionarse por dispositivo y no
 * incluirse en el APK.
 */
class SecureKeyStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Devuelve los 32 bytes de la clave AES-256 compartida, descifrándola desde Keystore. */
    fun getSharedKey(): ByteArray {
        val stored = prefs.getString(KEY_WRAPPED, null)
        if (stored != null) {
            try {
                return unwrap(stored)
            } catch (e: Exception) {
                Log.w(TAG, "No se pudo descifrar la clave protegida; se regenerará", e)
                prefs.edit().remove(KEY_WRAPPED).apply()
            }
        }

        val demoKey = BleDoorClient.hexToBytes(BleDoorClient.DEMO_AES_KEY_HEX)
        return try {
            prefs.edit().putString(KEY_WRAPPED, wrap(demoKey)).apply()
            demoKey
        } catch (e: Exception) {
            // Si el Keystore no está disponible, la demo sigue funcionando con la clave en memoria.
            Log.w(TAG, "Keystore no disponible; se usa la clave demo solo en memoria", e)
            demoKey
        }
    }

    private fun getOrCreateMasterKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (keyStore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private fun wrap(plain: ByteArray): String = try {
        wrapWith(getOrCreateMasterKey(), plain)
    } catch (e: Exception) {
        // La clave maestra pudo quedar inválida (por ejemplo, tras un cambio de bloqueo).
        deleteMasterKey()
        wrapWith(getOrCreateMasterKey(), plain)
    }

    private fun wrapWith(masterKey: SecretKey, plain: ByteArray): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, masterKey)
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plain)
        return Base64.encodeToString(iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(encrypted, Base64.NO_WRAP)
    }

    private fun unwrap(stored: String): ByteArray {
        val parts = stored.split(":")
        require(parts.size == 2) { "Formato de clave protegida inválido" }
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val encrypted = Base64.decode(parts[1], Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateMasterKey(), GCMParameterSpec(128, iv))
        return cipher.doFinal(encrypted)
    }

    private fun deleteMasterKey() {
        runCatching {
            KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }.deleteEntry(ALIAS)
        }
    }

    companion object {
        private const val TAG = "SecureKeyStore"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val ALIAS = "puerta_aes_master"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val PREFS_NAME = "puerta_secure"
        private const val KEY_WRAPPED = "wrapped_shared_key"
    }
}
