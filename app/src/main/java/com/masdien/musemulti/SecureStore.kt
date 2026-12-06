package com.masdien.musemulti

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesFileSerializer
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.datastore.tink.AeadSerializer
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplate
import com.google.crypto.tink.aead.PredefinedAeadParameters
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.concurrent.ConcurrentHashMap

/**
 * SecureStore: penyimpanan kecil terenkripsi (DataStore + Tink) untuk
 * nilai non-password, misalnya state [AppLock].
 *
 * Pengganti modern penyimpanan terenkripsi lama berbasis
 * SharedPreferences, yang semua API-nya deprecated sejak
 * Juli 2025 (security-crypto 1.1.0). DataStore 1.3.0 stabil membawa
 * artefak androidx.datastore:datastore-tink dengan [AeadSerializer]:
 * isi DataStore dienkripsi AEAD AES-256-GCM lewat Tink, dan keyset
 * Tink-nya dibungkus kunci master "master_key" di Android Keystore
 * (pola resmi dari catatan rilis DataStore 1.3.0 dan dokumentasi
 * "Encrypt data" developer.android.com).
 *
 * JANGAN simpan password apa pun di sini. JANGAN simpan token sesi
 * atau cookie di sini (token daemon memakai [SecureTokenStore]).
 * Hanya data kecil yang memang dibutuhkan aplikasi, misalnya
 * timestamp unlock terakhir.
 *
 * Kunci Keystore TIDAK ikut backup, jadi isi DataStore yang terlanjur
 * tersalin ke perangkat baru tidak bisa didekripsi di sana. Itu sifat
 * yang diinginkan: getString mengembalikan null dan pemanggil
 * memperlakukannya sebagai "belum ada nilai", bukan crash.
 *
 * Dependensi baru (ditambahkan builder gradle, commit Fase 0 nomor 1,
 * diverifikasi ada di Maven Central): androidx.datastore:datastore-
 * preferences, androidx.datastore:datastore-tink, dan Tink Android
 * yang dibawanya.
 */
object SecureStore {

    private const val DATASTORE_NAME = "secure_store"
    private const val KEYSET_PREF_FILE = "keyset"
    private const val KEYSET_PREF_NAME = "keyset_prefs"
    private const val MASTER_KEY_URI = "android-keystore://master_key"

    private val dataStores = ConcurrentHashMap<String, DataStore<Preferences>>()

    /**
     * Simpan [value] untuk [key]. Key kosong diabaikan. Kegagalan
     * tulis tidak dilempar, supaya pemanggil tidak crash karena
     * penyimpanan aman tidak tersedia.
     */
    suspend fun putString(context: Context, key: String, value: String) {
        if (key.isBlank()) return
        try {
            dataStore(context).edit { prefs ->
                prefs[stringPreferencesKey(key)] = value
            }
        } catch (_: Exception) {
            // Disengaja diam: nilai ini bukan data kritis, dan
            // pemanggil membaca ulang lewat getString (null = belum ada).
        }
    }

    /** Muat nilai untuk [key], atau null bila belum ada atau gagal dibaca. */
    suspend fun getString(context: Context, key: String): String? {
        if (key.isBlank()) return null
        return try {
            dataStore(context).data
                .map { prefs -> prefs[stringPreferencesKey(key)] }
                .first()
        } catch (_: Exception) {
            null
        }
    }

    /** Hapus nilai untuk [key]. Key kosong diabaikan. */
    suspend fun remove(context: Context, key: String) {
        if (key.isBlank()) return
        try {
            dataStore(context).edit { prefs ->
                prefs.remove(stringPreferencesKey(key))
            }
        } catch (_: Exception) {
            // Sama seperti putString: diam, getString akan tetap null
            // bila hapus gagal dan nilai sudah tidak relevan.
        }
    }

    private fun dataStore(context: Context): DataStore<Preferences> {
        val appContext = context.applicationContext
        return dataStores.getOrPut(DATASTORE_NAME) {
            val keysetHandle = AndroidKeysetManager.Builder()
                .withSharedPref(appContext, KEYSET_PREF_FILE, KEYSET_PREF_NAME)
                .withKeyTemplate(
                    KeyTemplate.createFrom(PredefinedAeadParameters.AES256_GCM),
                )
                .withMasterKeyUri(MASTER_KEY_URI)
                .build()
                .keysetHandle
            val aead = keysetHandle.getPrimitive(Aead::class.java)
            DataStoreFactory.create(
                // PreferencesFileSerializer (bukan PreferencesSerializer):
                // AeadSerializer membungkus Serializer<T> berbasis stream,
                // sementara PreferencesSerializer di 1.3.0 adalah
                // OkioSerializer<Preferences> dan BUKAN Serializer<Preferences>.
                serializer = AeadSerializer(aead, PreferencesFileSerializer),
                produceFile = { appContext.preferencesDataStoreFile(DATASTORE_NAME) },
            )
        }
    }
}
