package com.masdien.musemulti

import android.content.Context

/**
 * Daftar akun yang aktif, disimpan di SharedPreferences.
 * Format: "slotId:nama;slotId:nama" — nama dibersihkan dari
 * pemisah supaya parsing tidak rusak.
 *
 * Seed pertama kali: 3 akun lama (Dhy / Elio / Myon). Akun baru
 * dari tombol "Tambah akun" memakai slot kosong pertama.
 */
object AccountStore {

    private const val PREFS = "muse_accounts"
    private const val KEY_LIST = "account_list"

    /** Daftar (slotId, nama tampilan), sesuai urutan penambahan. */
    fun load(context: Context): List<Pair<String, String>> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // Seed 3 akun lama HANYA kalau daftar belum pernah ditulis sama
        // sekali. Daftar kosong (semua akun dihapus) adalah kondisi yang
        // sah dan harus tetap kosong — dulu kodenya seed ulang setiap
        // kali raw-nya kosong, jadi akun yang sudah dihapus balik lagi.
        if (!prefs.contains(KEY_LIST)) {
            return listOf(
                "acc_dhy" to "Dhy",
                "acc_elio" to "Elio",
                "acc_myon" to "Myon",
            ).also { save(context, it) }
        }
        val raw = prefs.getString(KEY_LIST, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return raw.split(";").mapNotNull { part ->
            val i = part.indexOf(":")
            if (i <= 0) null else part.substring(0, i) to part.substring(i + 1)
        }.filter { (id, _) -> AccountRegistry.slotById(id) != null }
    }

    fun save(context: Context, accounts: List<Pair<String, String>>) {
        val raw = accounts.joinToString(";") { (id, name) -> "$id:${sanitize(name)}" }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_LIST, raw).apply()
    }

    /**
     * Ubah nama tampilan akun (rename manual via long-press kartu akun
     * di menu utama). Nama kosong ditolak — nama lama dipertahankan.
     * Nama ini murni label pilihan pengguna; aplikasi tidak menebak
     * nama dari sesi Muse.
     */
    fun renameAccount(context: Context, slotId: String, newName: String) {
        val clean = sanitize(newName)
        val current = load(context).map { (id, name) ->
            if (id == slotId) id to clean.ifBlank { name } else id to name
        }
        save(context, current)
    }

    /**
     * Hapus akun dari daftar. Slot-nya jadi kosong dan bisa dipakai
     * akun baru lagi.
     */
    fun removeAccount(context: Context, slotId: String) {
        val current = load(context).filter { it.first != slotId }
        save(context, current)
    }

    /**
     * Tambah akun baru di slot kosong pertama.
     * @return slotId yang dipakai, atau null kalau semua slot penuh.
     */
    fun addAccount(context: Context, name: String): String? {
        val current = load(context).toMutableList()
        val used = current.map { it.first }.toSet()
        val free = AccountRegistry.slots.firstOrNull { it.id !in used } ?: return null
        val displayName = sanitize(name).ifBlank { free.defaultName }
        current.add(free.id to displayName)
        save(context, current)
        return free.id
    }

    private fun sanitize(name: String): String =
        name.trim().replace(";", "").replace(":", "").replace("\n", " ").take(30)
}
