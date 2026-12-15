package au.tenon.booth.cloud

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec

/** Encrypts the booth key at rest. On the tablet: an AES key in the Android Keystore that never leaves it. */
interface KeyCipher {
    fun seal(plain: String): String
    fun open(sealed: String): String
}

class KeystoreCipher(private val alias: String = "scooch-cloud") : KeyCipher {
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    override fun seal(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val out = c.doFinal(plain.toByteArray())
        return b64(c.iv) + ":" + b64(out)
    }

    override fun open(sealed: String): String {
        val (iv, data) = sealed.split(':').map { Base64.decode(it, Base64.NO_WRAP) }
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv)) }
        return String(c.doFinal(data))
    }

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
}

/** For tests only (Robolectric has no Android Keystore). */
class PlainCipher : KeyCipher {
    override fun seal(plain: String) = plain
    override fun open(sealed: String) = sealed
}

/** How the booth is connected to the server, as the operator menu shows it. */
data class CloudLink(
    val serverUrl: String,
    val boothId: String,
    val boothName: String,
    /** "<boothId>.<key>" for the Authorization header. */
    val auth: String,
)

/**
 * Enrolment and the last config from the server, kept on the tablet (app-private prefs + a file).
 * The key itself is encrypted with [cipher].
 */
class CloudStore(context: Context, private val cipher: KeyCipher = KeystoreCipher()) {
    private val prefs = context.getSharedPreferences("cloud", Context.MODE_PRIVATE)
    private val configFile = java.io.File(context.filesDir, "cloud-config.json")

    fun link(): CloudLink? {
        val url = prefs.getString("url", null) ?: return null
        val id = prefs.getString("boothId", null) ?: return null
        val sealed = prefs.getString("key", null) ?: return null
        val key = runCatching { cipher.open(sealed) }.getOrNull() ?: return null
        return CloudLink(url, id, prefs.getString("name", id)!!, "$id.$key")
    }

    fun saveLink(url: String, r: EnrolResponse) {
        prefs.edit().putString("url", url.trim().trimEnd('/')).putString("boothId", r.boothId).putString("name", r.name)
            .putString("key", cipher.seal(r.key)).putBoolean("revoked", false).apply()
        configFile.delete()
    }

    fun forget() {
        prefs.edit().clear().apply()
        configFile.delete()
    }

    var revoked: Boolean
        get() = prefs.getBoolean("revoked", false)
        set(v) { prefs.edit().putBoolean("revoked", v).apply() }

    var lastSync: Long
        get() = prefs.getLong("lastSync", 0)
        set(v) { prefs.edit().putLong("lastSync", v).apply() }

    var lastError: String?
        get() = prefs.getString("lastError", null)
        set(v) { prefs.edit().putString("lastError", v).apply() }

    fun config(): CloudConfig? = runCatching { cloudJson.decodeFromString(CloudConfig.serializer(), configFile.readText()) }.getOrNull()

    fun saveConfig(c: CloudConfig) {
        val tmp = java.io.File(configFile.path + ".tmp")
        tmp.writeText(cloudJson.encodeToString(CloudConfig.serializer(), c))
        tmp.renameTo(configFile)
        prefs.edit().putString("name", c.booth.name).apply()
    }
}

/** Checks a staff PIN against the server's "pbkdf2$iter$salt$hash" (see apps/api/src/pin.ts). */
object PinHash {
    fun check(pin: String, stored: String): Boolean {
        val parts = stored.split('$')
        if (parts.size != 4 || parts[0] != "pbkdf2") return false
        val iter = parts[1].toIntOrNull() ?: return false
        val salt = java.util.Base64.getDecoder().decode(parts[2])
        val want = java.util.Base64.getDecoder().decode(parts[3])
        val got = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(pin.toCharArray(), salt, iter, want.size * 8)).encoded
        return java.security.MessageDigest.isEqual(got, want)
    }
}
