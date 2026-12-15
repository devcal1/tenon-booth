package au.tenon.owner

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.serialization.Serializable
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts the phone's key at rest with an AES key in the Android Keystore that never leaves it. */
interface KeyCipher { fun seal(plain: String): String; fun open(sealed: String): String }

class KeystoreCipher : KeyCipher {
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    override fun seal(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return b64(c.iv) + ":" + b64(c.doFinal(plain.toByteArray()))
    }

    override fun open(sealed: String): String {
        val (iv, data) = sealed.split(':').map { Base64.decode(it, Base64.NO_WRAP) }
        return String(Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv)) }.doFinal(data))
    }

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    private companion object { const val ALIAS = "scooch-owner" }
}

/** What the app last saw, shown in grey while the server can't be reached. No guest photos. */
@Serializable data class Snapshot(val status: ServerStatus, val booths: List<Booth>, val venues: List<Venue>)

data class Link(val url: String, val auth: String, val since: Long)

class Store(context: Context, private val cipher: KeyCipher = KeystoreCipher()) {
    private val prefs = context.getSharedPreferences("owner", Context.MODE_PRIVATE)
    private val file = File(context.filesDir, "last-seen.json")

    fun link(): Link? {
        val url = prefs.getString("url", null) ?: return null
        val auth = prefs.getString("auth", null)?.let { runCatching { cipher.open(it) }.getOrNull() } ?: return null
        return Link(url, auth, prefs.getLong("since", 0))
    }

    fun signedIn(url: String, s: SignedIn): Link {
        val since = System.currentTimeMillis()
        prefs.edit().putString("url", url).putString("auth", cipher.seal("${s.phoneId}.${s.key}")).putLong("since", since).apply()
        return Link(url, "${s.phoneId}.${s.key}", since)
    }

    /** Keeps the address, so signing in again only needs a code. */
    fun signedOut() {
        prefs.edit().remove("auth").remove("since").apply()
        file.delete()
    }

    val lastUrl: String get() = prefs.getString("url", "")!!
    var lock: Boolean
        get() = prefs.getBoolean("lock", true)
        set(v) { prefs.edit().putBoolean("lock", v).apply() }

    fun snapshot(): Snapshot? = runCatching { json.decodeFromString(Snapshot.serializer(), file.readText()) }.getOrNull()
    fun save(s: Snapshot) {
        val tmp = File(file.path + ".tmp")
        tmp.writeText(json.encodeToString(Snapshot.serializer(), s))
        tmp.renameTo(file)
    }
}
