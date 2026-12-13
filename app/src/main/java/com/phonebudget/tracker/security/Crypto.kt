package com.phonebudget.tracker.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.request.Options
import okio.Buffer
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Hardware-backed (TEE) AES-256-GCM master key living in the Android Keystore. The key material
 * never leaves the secure hardware; it encrypts the database passphrase and every saved photo.
 */
object KeystoreKeyManager {
    private const val ALIAS = "budget_master_key_v1"
    private const val GCM_IV = 12
    private const val GCM_TAG_BITS = 128

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    /** Returns IV (12 bytes) + ciphertext + tag. */
    fun encrypt(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val iv = c.iv
        require(iv.size == GCM_IV)
        return iv + c.doFinal(plain)
    }

    fun decrypt(blob: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(GCM_TAG_BITS, blob, 0, GCM_IV))
        return c.doFinal(blob, GCM_IV, blob.size - GCM_IV)
    }
}

/** Random 32-byte SQLCipher passphrase, stored only in Keystore-encrypted form. */
object DatabaseKey {
    fun passphrase(context: Context): ByteArray {
        val f = File(context.filesDir, "db.key")
        if (f.exists()) return KeystoreKeyManager.decrypt(f.readBytes())
        val raw = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val tmp = File(context.filesDir, "db.key.tmp")
        tmp.writeBytes(KeystoreKeyManager.encrypt(raw))
        tmp.renameTo(f)
        return raw
    }
}

/** Photos are encrypted before touching disk and only ever decrypted in memory. */
class EncryptedImageStore(context: Context) {
    private val dir = File(context.filesDir, "vault").apply { mkdirs() }

    fun save(plain: ByteArray): String {
        val name = UUID.randomUUID().toString() + ".enc"
        val tmp = File(dir, "$name.tmp")
        tmp.writeBytes(KeystoreKeyManager.encrypt(plain))
        tmp.renameTo(File(dir, name))
        return name
    }

    fun read(name: String): ByteArray = KeystoreKeyManager.decrypt(File(dir, safe(name)).readBytes())

    fun exists(name: String?): Boolean = name != null && File(dir, safe(name)).exists()

    /** Overwrites then deletes the ciphertext file. */
    fun delete(name: String?) {
        if (name == null) return
        val f = File(dir, safe(name))
        if (!f.exists()) return
        runCatching { f.writeBytes(ByteArray(f.length().toInt().coerceAtMost(8 * 1024 * 1024))) }
        f.delete()
    }

    /** All stored photo names (used to clean up photos from reviews that never finished). */
    fun list(): List<String> = dir.listFiles()?.map { it.name }.orEmpty()

    private fun safe(name: String) = File(name).name
}

/** Coil model for an encrypted photo. */
data class EncryptedImage(val name: String)

class EncryptedImageFetcher(
    private val data: EncryptedImage,
    private val options: Options,
    private val store: EncryptedImageStore,
) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val bytes = store.read(data.name)
        return SourceResult(
            source = ImageSource(Buffer().write(bytes), options.context),
            mimeType = null,
            dataSource = DataSource.DISK,
        )
    }

    class Factory(private val store: EncryptedImageStore) : Fetcher.Factory<EncryptedImage> {
        override fun create(data: EncryptedImage, options: Options, imageLoader: ImageLoader): Fetcher =
            EncryptedImageFetcher(data, options, store)
    }
}

/** Passphrase-based encryption for backups: PBKDF2-HMAC-SHA256 (210k iterations) -> AES-256-GCM. */
object BackupCrypto {
    private val MAGIC = "PBT1".toByteArray()
    private const val ITERATIONS = 210_000

    private fun derive(pass: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(pass, salt, ITERATIONS, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(bytes, "AES")
    }

    fun encrypt(plain: ByteArray, pass: CharArray): ByteArray {
        val rnd = SecureRandom()
        val salt = ByteArray(16).also { rnd.nextBytes(it) }
        val iv = ByteArray(12).also { rnd.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, derive(pass, salt), GCMParameterSpec(128, iv))
        c.updateAAD(MAGIC)
        return MAGIC + salt + iv + c.doFinal(plain)
    }

    /** Throws [javax.crypto.AEADBadTagException] on a wrong passphrase or tampered file. */
    fun decrypt(blob: ByteArray, pass: CharArray): ByteArray {
        require(blob.size > 32 && blob.copyOfRange(0, 4).contentEquals(MAGIC)) { "Not a Budget Tracker backup file" }
        val salt = blob.copyOfRange(4, 20)
        val iv = blob.copyOfRange(20, 32)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, derive(pass, salt), GCMParameterSpec(128, iv))
        c.updateAAD(MAGIC)
        return c.doFinal(blob, 32, blob.size - 32)
    }
}
