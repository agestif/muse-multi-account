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
        val raw = prefs.getString(KEY_LIST, null)
        if (raw.isNullOrBlank()) {
            return listOf(
                "acc_dhy" to "Dhy",
                "acc_elio" to "Elio",
                "acc_myon" to "Myon",
            ).also { save(context, it) }
        }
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
