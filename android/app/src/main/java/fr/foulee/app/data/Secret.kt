package fr.foulee.app.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** AES-GCM with a key that lives in the Android Keystore (never readable, not even by this app's own files). */
object Secret {
    private const val ALIAS = "foulee-tokens"
    private const val PREFIX = "enc:"

    /** Where the key comes from: the Keystore of the phone. The local tests, which have none, put a key of their own here. */
    internal var keySource: () -> SecretKey = ::keystoreKey

    private fun keystoreKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return generator.generateKey()
    }

    fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, keySource()) }
        return PREFIX + Base64.encodeToString(cipher.iv + cipher.doFinal(plain.toByteArray()), Base64.NO_WRAP)
    }

    fun isEncrypted(stored: String) = stored.startsWith(PREFIX)

    /**
     * Null when nothing is stored, and also when what is stored cannot be trusted: a value in clear (everything is encrypted once, see
     * [Settings]) or one the key can no longer open (Keystore emptied). The reason goes to [problem], never the value.
     */
    fun decrypt(stored: String?, problem: (String) -> Unit = {}): String? {
        if (stored == null) return null
        if (!isEncrypted(stored)) {
            problem("valeur en clair refusée")
            return null
        }
        return runCatching {
            val bytes = Base64.decode(stored.removePrefix(PREFIX), Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, keySource(), GCMParameterSpec(128, bytes, 0, 12)) }
            String(cipher.doFinal(bytes, 12, bytes.size - 12))
        }.onFailure { problem("illisible avec la clé du téléphone (${it.javaClass.simpleName})") }.getOrNull()
    }
}
