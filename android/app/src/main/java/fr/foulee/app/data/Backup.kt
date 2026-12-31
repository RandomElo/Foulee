package fr.foulee.app.data

import android.content.Context
import android.content.SharedPreferences
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject

/** The message is shown as it is: it never holds a value of the file nor the passphrase. */
class BackupError(message: String) : Exception(message)

/**
 * Settings, references, Strava server and Garmin account in one file, encrypted with a passphrase (PBKDF2 then AES-GCM). The Keystore key does not
 * leave the phone: secrets are opened on the way out and sealed again with the key of the phone that restores them.
 * File: magic, iterations, salt, IV, encrypted JSON; the clear header is authenticated too.
 */
object Backup {
    const val MIN_PASSPHRASE = 8
    private val MAGIC = "FOULEE01".toByteArray()
    private const val ITERATIONS = 600_000
    private const val MAX_ITERATIONS = 2_000_000
    private const val SALT = 16
    private const val IV = 12
    private val HEADER = MAGIC.size + 4 + SALT + IV
    private const val MAX_SIZE = 256 * 1024
    private const val DAMAGED = "Phrase incorrecte ou fichier abîmé."
    private const val FOREIGN = "Ce fichier n'est pas une sauvegarde Foulée."

    private enum class Type { TEXT, SECRET, INT, LONG, FLOAT, BOOL }

    private val GENERAL = mapOf(
        "style" to Type.TEXT,
        "mode" to Type.TEXT,
        "ref_vma" to Type.FLOAT,
        "ref_5k" to Type.FLOAT,
        "ref_10k" to Type.FLOAT,
        "ref_half" to Type.FLOAT,
        "ref_hrmax" to Type.INT,
        "ref_hrrest" to Type.INT,
        "autoCheck" to Type.BOOL,
        "easyTexts" to Type.BOOL,
        "textsSince" to Type.TEXT
    )

    /** Restored together: a key must never end up facing the address of another server. */
    private val STRAVA = mapOf("stravaUrl" to Type.TEXT, "stravaKey" to Type.SECRET)

    private val ACCOUNT = mapOf(
        "oauth1Token" to Type.SECRET,
        "oauth1Secret" to Type.SECRET,
        "accessToken" to Type.SECRET,
        "accessExpiresAt" to Type.LONG,
        "displayName" to Type.TEXT,
        "firstName" to Type.TEXT,
        "photoUrl" to Type.TEXT,
        "garminConsumerKey" to Type.SECRET,
        "garminConsumerSecret" to Type.SECRET
    )

    private fun main(context: Context) = context.getSharedPreferences("foulee", Context.MODE_PRIVATE)
    private fun map(context: Context) = context.getSharedPreferences("foulee-carte", Context.MODE_PRIVATE)

    /** The whole file, ready to be written. */
    fun export(context: Context, passphrase: CharArray): ByteArray {
        val prefs = main(context)
        val json = JSONObject()
        for ((name, type) in GENERAL + STRAVA + ACCOUNT) {
            val value: Any? = if (!prefs.contains(name)) {
                null
            } else {
                when (type) {
                    Type.TEXT -> prefs.getString(name, null)
                    Type.SECRET -> Secret.decrypt(prefs.getString(name, null))
                    Type.INT -> prefs.getInt(name, 0)
                    Type.LONG -> prefs.getLong(name, 0)
                    Type.FLOAT -> prefs.getFloat(name, 0f).toDouble()
                    Type.BOOL -> prefs.getBoolean(name, false)
                }
            }
            if (value != null) json.put(name, value)
        }
        if (map(context).contains("routes")) json.put("routes", map(context).getBoolean("routes", false))
        return seal(json.toString().toByteArray(), passphrase)
    }

    internal fun seal(plain: ByteArray, passphrase: CharArray): ByteArray {
        val random = SecureRandom()
        val salt = ByteArray(SALT).also(random::nextBytes)
        val iv = ByteArray(IV).also(random::nextBytes)
        val header = ByteBuffer.allocate(HEADER).put(MAGIC).putInt(ITERATIONS).put(salt).put(iv).array()
        return header + cipher(Cipher.ENCRYPT_MODE, passphrase, salt, ITERATIONS, iv, header).doFinal(plain)
    }

    private fun cipher(mode: Int, passphrase: CharArray, salt: ByteArray, iterations: Int, iv: ByteArray, header: ByteArray): Cipher {
        val spec = PBEKeySpec(passphrase, salt, iterations, 256)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            updateAAD(header)
            key.fill(0)
        }
    }

    /** At most [MAX_SIZE] bytes: whatever else was picked by mistake is not loaded in memory. */
    fun read(input: InputStream): ByteArray {
        val buffer = ByteArray(MAX_SIZE + 1)
        var size = 0
        while (size < buffer.size) {
            val n = input.read(buffer, size, buffer.size - size)
            if (n < 0) return buffer.copyOf(size)
            size += n
        }
        throw BackupError(FOREIGN)
    }

    private fun open(file: ByteArray, passphrase: CharArray): JSONObject {
        if (file.size <= HEADER || file.size > MAX_SIZE || !file.copyOf(MAGIC.size).contentEquals(MAGIC)) throw BackupError(FOREIGN)
        val buffer = ByteBuffer.wrap(file, MAGIC.size, HEADER - MAGIC.size)
        val iterations = buffer.int
        if (iterations !in 1..MAX_ITERATIONS) throw BackupError(DAMAGED)
        val salt = ByteArray(SALT).also { buffer.get(it) }
        val iv = ByteArray(IV).also { buffer.get(it) }
        return try {
            val plain = cipher(Cipher.DECRYPT_MODE, passphrase, salt, iterations, iv, file.copyOf(HEADER)).doFinal(file, HEADER, file.size - HEADER)
            JSONObject(String(plain))
        } catch (e: GeneralSecurityException) {
            throw BackupError(DAMAGED)
        } catch (e: org.json.JSONException) {
            throw BackupError(DAMAGED)
        }
    }

    /**
     * Everything is read and checked before the first write. The Garmin account of the file is left aside when another one is signed in (its
     * activities are in the local base): false then.
     */
    fun restore(context: Context, file: ByteArray, passphrase: CharArray): Boolean {
        val json = open(file, passphrase)
        val prefs = main(context)
        val hasAccount = json.has("oauth1Token") && json.has("oauth1Secret")
        val signedIn = prefs.contains("oauth1Token")
        val sameAccount = !signedIn || json.optString("displayName") == prefs.getString("displayName", "")
        val edit = prefs.edit()
        try {
            put(edit, json, GENERAL)
            if (STRAVA.keys.any(json::has)) {
                val before = prefs.getString("stravaUrl", null)
                STRAVA.keys.forEach { edit.remove(it) }
                put(edit, json, STRAVA)
                // Another server has other ids and dates: start again from the beginning
                if (before != json.optString("stravaUrl").ifEmpty { null }) edit.remove("stravaCursor2").remove("stravaStatus")
            }
            if (hasAccount && sameAccount) {
                ACCOUNT.keys.forEach { edit.remove(it) }
                put(edit, json, ACCOUNT)
                edit.putBoolean("secretsEncrypted", true)
            }
            val routes = if (json.has("routes")) json.getBoolean("routes") else null
            edit.commit()
            if (routes != null) map(context).edit().putBoolean("routes", routes).commit()
        } catch (e: org.json.JSONException) {
            throw BackupError(DAMAGED)
        }
        return !hasAccount || sameAccount
    }

    private fun put(edit: SharedPreferences.Editor, json: JSONObject, keys: Map<String, Type>) {
        for ((name, type) in keys) {
            if (!json.has(name)) continue
            when (type) {
                Type.TEXT -> edit.putString(name, json.getString(name))
                Type.SECRET -> edit.putString(name, Secret.encrypt(json.getString(name)))
                Type.INT -> edit.putInt(name, json.getInt(name))
                Type.LONG -> edit.putLong(name, json.getLong(name))
                Type.FLOAT -> edit.putFloat(name, json.getDouble(name).toFloat())
                Type.BOOL -> edit.putBoolean(name, json.getBoolean(name))
            }
        }
    }
}
