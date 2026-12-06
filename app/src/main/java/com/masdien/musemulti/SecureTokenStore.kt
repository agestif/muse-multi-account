package com.masdien.musemulti

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * SecureTokenStore: penyimpanan satu token rahasia per alias, terenkripsi
 * AES-256-GCM dengan kunci di Android Keystore.
 *
 * Pola ini menggantikan penyimpanan terenkripsi lama berbasis
 * SharedPreferences, yang semua API-nya deprecated sejak
 * Juli 2025 (security-crypto 1.1.0, semua API deprecated). Kunci AES-256
 * dibuat dan disimpan di Android Keystore (non-exportable, material kunci
 * tidak pernah masuk proses aplikasi); yang disimpan di disk hanya
 * ciphertext beserta IV acak 12 byte, di [Context.getNoBackupFilesDir]
 * sehingga tidak ikut Auto Backup maupun device-to-device transfer.
 *
 * Satu kunci Keystore per alias ("muse_master_" + alias), satu file
 * ciphertext per alias ("secure_" + alias + ".bin"). Kunci Keystore
 * TIDAK ikut backup, jadi ciphertext yang tersisa di perangkat baru
 * tidak bisa didekripsi. Itu sifat yang diinginkan: pemanggil harus
 * memperlakukan kegagalan dekripsi sebagai "belum ada token", bukan
 * crash, dan pengguna menempel ulang tokennya.
 *
 * Kunci di sini TIDAK diikat autentikasi pengguna
 * (tanpa setUserAuthenticationRequired). Alasannya: token daemon dibaca
 * RoomdSettings saat koneksi dibuat, termasuk dari jalur yang tidak
 * didahului prompt biometrik. Gerbang biometrik adalah [AppLock], yang
 * menjaga tampilan aplikasi, bukan tiap pembacaan token. Jangan
 * menambahkan setUserAuthenticationRequired ke kunci ini tanpa mengubah
 * semua pemanggil getToken menjadi jalur yang sudah autentikasi.
 *
 * Nilai token TIDAK PERNAH ditulis ke log, Toast, atau exception yang
 * diteruskan. Kegagalan hanya dicatat sebagai pesan generik.
 *
 * Dependensi: hanya API platform Android (Keystore, Cipher). Tidak ada
 * dependensi library baru.
 *
 * Atribusi pola: pola Keystore + AES/GCM ini adalah pola standar dari
 * dokumentasi resmi Android ("Android Keystore system",
 * developer.android.com/privacy-and-security/keystore), ditulis ulang
 * untuk file ini, bukan salinan kode proyek lain.
 */
object SecureTokenStore {

    private const val TAG = "SecureTokenStore"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val KEY_ALIAS_PREFIX = "muse_master_"
    private const val FILE_PREFIX = "secure_"
    private const val FILE_SUFFIX = ".bin"
    private const val IV_SIZE_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val KEY_SIZE_BITS = 256

    /** Alias hanya boleh berisi huruf, angka, garis bawah, dan strip. */
    private val ALIAS_PATTERN = Regex("^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$")

    /**
     * Simpan token untuk [alias]. Token kosong berarti hapus token yang
     * tersimpan. Mengembalikan true bila token tersimpan (atau terhapus
     * untuk token kosong), false bila alias tidak valid atau enkripsi
     * atau penulisan gagal. Token lama yang gagal disimpan dibiarkan
     * apa adanya, tidak ditimpa file rusak.
     */
    fun saveToken(context: Context, alias: String, token: String): Boolean {
        if (!isValidAlias(alias)) return false
        if (token.isEmpty()) {
            clearToken(context, alias)
            return true
        }
        return try {
            val key = getOrCreateKey(alias) ?: return false
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
            val bytes = ByteArray(iv.size + ciphertext.size)
            iv.copyInto(bytes)
            ciphertext.copyInto(bytes, iv.size)
            tokenFile(context, alias).outputStream().use { it.write(bytes) }
            true
        } catch (e: Exception) {
            Log.w(TAG, "gagal menyimpan token: " + e.javaClass.simpleName)
            false
        }
    }

    /**
     * Muat token untuk [alias], atau null bila belum ada, alias tidak
     * valid, file rusak, atau kunci Keystore tidak lagi bisa mendekripsi
     * (misalnya setelah restore di perangkat baru).
     */
    fun loadToken(context: Context, alias: String): String? {
        if (!isValidAlias(alias)) return null
        return try {
            val file = tokenFile(context, alias)
            if (!file.exists()) return null
            val bytes = file.readBytes()
            if (bytes.size <= IV_SIZE_BYTES) return null
            val iv = bytes.copyOfRange(0, IV_SIZE_BYTES)
            val ciphertext = bytes.copyOfRange(IV_SIZE_BYTES, bytes.size)
            val key = getKey(alias) ?: return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (e: Exception) {
            Log.w(TAG, "gagal memuat token: " + e.javaClass.simpleName)
            null
        }
    }

    /** Hapus token dan kunci Keystore-nya untuk [alias]. */
    fun clearToken(context: Context, alias: String) {
        if (!isValidAlias(alias)) return
        try {
            tokenFile(context, alias).delete()
        } catch (_: Exception) {
            // File sudah tidak ada atau tidak bisa dihapus, lanjut hapus kunci.
        }
        try {
            val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER)
            keyStore.load(null)
            keyStore.deleteEntry(KEY_ALIAS_PREFIX + alias)
        } catch (e: Exception) {
            Log.w(TAG, "gagal menghapus kunci: " + e.javaClass.simpleName)
        }
    }

    /** True bila token untuk [alias] ada dan bisa didekripsi. */
    fun hasToken(context: Context, alias: String): Boolean =
        loadToken(context, alias) != null

    private fun isValidAlias(alias: String): Boolean =
        ALIAS_PATTERN.matches(alias)

    private fun tokenFile(context: Context, alias: String): File =
        File(context.noBackupFilesDir, FILE_PREFIX + alias + FILE_SUFFIX)

    private fun keyStore(): KeyStore =
        KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }

    private fun getKey(alias: String): SecretKey? =
        try {
            keyStore().getKey(KEY_ALIAS_PREFIX + alias, null) as? SecretKey
        } catch (_: Exception) {
            null
        }

    private fun getOrCreateKey(alias: String): SecretKey? {
        getKey(alias)?.let { return it }
        try {
            createKey(alias, strongBoxBacked = true)
        } catch (_: Exception) {
            // Perangkat tanpa StrongBox (atau StrongBox gagal): coba
            // lagi tanpa StrongBox. Bila ini pun gagal, kembalikan null.
            try {
                createKey(alias, strongBoxBacked = false)
            } catch (_: Exception) {
                return null
            }
        }
        return getKey(alias)
    }

    private fun createKey(alias: String, strongBoxBacked: Boolean) {
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS_PREFIX + alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(KEY_SIZE_BITS)
            .setRandomizedEncryptionRequired(true)
            .setIsStrongBoxBacked(strongBoxBacked)
            .build()
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
            .apply {
                init(spec)
                generateKey()
            }
    }
}
